package ai.neargo.shop.trade.service.impl;

import ai.neargo.shop.common.codec.Digests;
import ai.neargo.shop.common.config.ModuleDataSources;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;

import ai.neargo.shop.numbering.BizNumber;
import ai.neargo.shop.numbering.SequenceNumbers;
import ai.neargo.shop.spi.trade.StoredValueTenderPort;
import ai.neargo.shop.spi.user.StoreOwnershipWritePort;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.CashStepPolicy;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.time.BusinessCalendar;
import ai.neargo.shop.common.time.DayRange;
import ai.neargo.shop.spi.pay.MarketPort;
import ai.neargo.shop.spi.pay.MarketPort.MarketBrief;
import ai.neargo.shop.spi.user.MerchantQueryPort;
import ai.neargo.shop.spi.user.UserQueryPort;
import ai.neargo.shop.spi.user.UserQueryPort.UserBrief;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.mapper.OfflinePaymentMapper;
import ai.neargo.shop.trade.mapper.TradeMappers.SubOrderMapper;
import ai.neargo.shop.trade.payment.OfflineReceipt;
import ai.neargo.shop.trade.payment.OfflineReceiptCodes;
import ai.neargo.shop.trade.payment.OfflineReceiptEvent;
import ai.neargo.shop.trade.payment.OrderPaymentCodes;
import ai.neargo.shop.trade.service.CollectionAttempts;
import ai.neargo.shop.trade.service.OfflineRecordService;
import ai.neargo.shop.trade.service.StoreOrderSettlementService;
import ai.neargo.shop.trade.support.StoreCalendars;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 外部记账的唯一实现：币种与步长、实收时间窗口、幂等、锁行比版本、留痕都在这里各判一次。
 *
 * <p>时间口径：{@code received_at}、事件 {@code occurred_at} 存 UTC；{@code created_at} 沿仓库审计填充的 JVM 本地时间，
 * 读出时按本地时区换回时刻。所有「按天」的判断（列表日期、31 天窗口）都按门店市场时区。
 */
@Service
public class OfflineRecordServiceImpl implements OfflineRecordService {
    @Autowired private ObjectMapper json;

    private StoreOwnershipWritePort ownershipWrites;
    @Autowired
    public void setOwnershipWrites(StoreOwnershipWritePort ownershipWrites) {
        this.ownershipWrites = ownershipWrites;
    }

    /**
     * 门店零售单的付清判断（TDD-统一订单与开票资料 AC7）。只对 {@code admission_kind='STORE_SALE'} 的子单生效，
     * 其他订单号照决策 D3「只记、不改订单」，但零售线上单还在等线上付款时拒收（用户 2026-12-25 定），
     * 后付点菜单还没结帐时也拒收（X79）。
     */
    private StoreOrderSettlementService storeSettlements;
    @Autowired
    public void setStoreSettlements(StoreOrderSettlementService storeSettlements) {
        this.storeSettlements = storeSettlements;
    }

    /** 收款码 / 付款链接的收款尝试（ADR-071）；单测装配可为空 */
    private ObjectProvider<CollectionAttempts> collectionAttempts;
    @Autowired(required = false)
    public void setCollectionAttempts(ObjectProvider<CollectionAttempts> collectionAttempts) {
        this.collectionAttempts = collectionAttempts;
    }

    /** 等线上付款的零售单拒收；收部分款之前关掉顾客打开着的线上付款。单测装配可为空 */
    private OnlineCheckoutGate onlineCheckout;
    @Autowired(required = false)
    public void setOnlineCheckout(OnlineCheckoutGate onlineCheckout) {
        this.onlineCheckout = onlineCheckout;
    }

    /** 补记与更正 / 作废的窗口（已拍板 D4、D7）：门店市场时区「今天 − 31 天」00:00 起。 */
    private static final int WINDOW_DAYS = 31;

    /** 与 /biz/payment/orders 同一条：to − from ≤ 93。 */
    static final int MAX_RANGE_DAYS = 93;
    /** 业务单号：插件单据号的字符集，与路径变量同一规则 */
    public static final String BIZ_NO = "[A-Za-z0-9_.:-]{1,64}";

    /** 实收时间允许比服务器快一点（手机时钟偏差），不允许记未来的钱。 */
    private static final Duration FUTURE_SKEW = Duration.ofMinutes(2);

    private static final DateTimeFormatter ISO = DateTimeFormatter.ISO_OFFSET_DATE_TIME;

    /** 注册默认昵称（UsrAccount.DEFAULT_NICKNAME；trade 不依赖 user 实体，这里抄一份） */
    private static final String DEFAULT_NICKNAME = "微信用户";

    private final OfflinePaymentMapper offlinePayments;
    private final SubOrderMapper subOrders;
    private final MerchantQueryPort merchants;
    private final MarketPort markets;
    private final UserQueryPort users;
    private final TransactionTemplate writes;

    /** 只依赖线下收款（{@code ord_payment}）、子单归属查询与市场主数据；不碰支付域任何端口。 */
    private SequenceNumbers numbers;

    @Autowired
    public void setSequenceNumbers(SequenceNumbers numbers) {
        this.numbers = numbers;
    }

    public OfflineRecordServiceImpl(
            OfflinePaymentMapper offlinePayments,
            SubOrderMapper subOrders,
            MerchantQueryPort merchants,
            MarketPort markets,
            UserQueryPort users,
            @Qualifier(ModuleDataSources.TRADE_TX_MANAGER) PlatformTransactionManager manager) {
        this.offlinePayments = offlinePayments;
        this.subOrders = subOrders;
        this.merchants = merchants;
        this.markets = markets;
        this.users = users;
        writes = new TransactionTemplate(manager);
        writes.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    @Override
    public OfflineRecordView record(Scope scope, RecordCmd cmd) {
        MarketBrief market = market(scope);
        if (!market.currency().equals(cmd.currency())) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        requireStep(cmd.amountMinor(), market.currency(), market);
        if (cmd.splitShareNo() != null && cmd.orderNo() == null) throw BizException.of(ErrorCode.BAD_REQUEST);
        String keyHash = Digests.sha256Hex(cmd.idempotencyKey());
        String requestHash = requestHash(scope, cmd);
        OfflineReceipt prior = findKey(scope, keyHash);
        if (prior != null) {
            return replay(prior, requestHash, market);
        }
        Instant now = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        // 实收时间按秒存：响应按秒回显，App 原样带回更正时不会因毫秒差被当成「改了」
        Instant receivedAt = (cmd.receivedAt() == null ? now : cmd.receivedAt()).truncatedTo(ChronoUnit.SECONDS);
        requireReceivedAt(receivedAt, now, market);
        String parentOrder = cmd.orderNo() == null ? null : requireOwnOrder(scope, cmd.orderNo());
        if (cmd.orderNo() != null && onlineCheckout != null) {
            onlineCheckout.requireNotAwaitingOnline(cmd.orderNo());
            onlineCheckout.requireNotPaidOnline(cmd.orderNo());
        }
        if (cmd.orderNo() != null) revokeOpenCollection(scope, cmd.orderNo(), cmd.splitShareNo());
        if (cmd.orderNo() != null && onlineCheckout != null) {
            onlineCheckout.closeBeforePartial(cmd.orderNo(), cmd.amountMinor());
        }
        OfflineReceipt row;
        try {
            row = writes.execute(tx -> {
                OfflineReceipt inserted = insert(scope, cmd, keyHash, requestHash, receivedAt, now, parentOrder);
                if (cmd.orderNo() != null) {
                    storeSettlements.afterOfflineRecorded(inserted, cmd.splitShareNo(), receivedAt);
                }
                return inserted;
            });
        } catch (DuplicateKeyException race) {
            // 同一键并发双写：唯一键兜住，输的那一路读回赢家那条再按摘要判同体 / 异体
            OfflineReceipt winner = findKey(scope, keyHash);
            if (winner == null) {
                throw race;
            }
            return replay(winner, requestHash, market);
        }
        return views(List.of(row), market).getFirst();
    }

    @Override
    public Optional<KeyedRecord> byKey(Scope scope, String idempotencyKey) {
        return Optional.ofNullable(findKey(scope, Digests.sha256Hex(idempotencyKey)))
                .map(row -> new KeyedRecord(views(List.of(row), market(scope)).getFirst(), row.getSplitShareNo()));
    }

    @Override
    public RecordPage list(Scope scope, ListQuery query) {
        MarketBrief market = market(scope);
        QueryWrapper<OfflineReceipt> where = inRange(scope, range(query.from(), query.to(), market));
        if (query.methods() != null && !query.methods().isEmpty()) {
            where.in("method", query.methods().stream().map(OfflineReceiptCodes::storedMethod).toList());
        }
        if (query.statuses() != null && !query.statuses().isEmpty()) {
            where.in("status", query.statuses().stream().map(OfflineReceiptCodes::storedStatus).toList());
        }
        if (query.orderNo() != null) {
            where.eq("store_order_no", query.orderNo());
        }
        if (query.q() != null) {
            String pattern = escapeLike(query.q());
            where.and(w -> w.eq("record_no", query.q())
                    .or().like("store_order_no", pattern).or().like("note", pattern));
        }
        if (query.cursor() != null) {
            long[] after = decodeCursor(query.cursor());
            LocalDateTime at = LocalDateTime.ofInstant(Instant.ofEpochMilli(after[0]), ZoneOffset.UTC);
            where.and(w -> w.lt("received_at", at)
                    .or(x -> x.eq("received_at", at).lt("id", after[1])));
        }
        where.orderByDesc("received_at").orderByDesc("id")
                .last("LIMIT " + (query.size() + 1));
        List<OfflineReceipt> rows = offlinePayments.list(where);
        String next = null;
        if (rows.size() > query.size()) {
            rows = rows.subList(0, query.size());
            OfflineReceipt last = rows.getLast();
            next = encodeCursor(last.getReceivedAt().toInstant(ZoneOffset.UTC).toEpochMilli(), last.getId());
        }
        return new RecordPage(views(rows, market), next);
    }

    @Override
    public List<OfflineRecordView> ofBizNo(Scope scope, String bizNo) {
        if (bizNo == null || !bizNo.matches(BIZ_NO)) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        MarketBrief market = market(scope);
        List<OfflineReceipt> rows = offlinePayments.list(Wrappers.<OfflineReceipt>query()
                .eq("tenant_no", "MAIN")
                .eq("entity_no", scope.entityNo())
                .eq("store_no", scope.storeNo())
                .eq("biz_no", bizNo)
                .orderByAsc("received_at").orderByAsc("id")
                .last("LIMIT 200"));
        return rows.isEmpty() ? List.of() : views(rows, market);
    }

    @Override
    public OwnCash ownCash(Scope scope, long openedAtMs) {
        Instant end = Instant.now();
        if (openedAtMs <= 0 || openedAtMs > end.toEpochMilli()) throw BizException.of(ErrorCode.BAD_REQUEST);
        MarketBrief market = market(scope);
        var cash = offlinePayments.ownCash("MAIN", scope.entityNo(), scope.storeNo(), scope.actorNo(),
                market.currency(), LocalDateTime.ofInstant(Instant.ofEpochMilli(openedAtMs), ZoneOffset.UTC),
                LocalDateTime.ofInstant(end, ZoneOffset.UTC));
        return new OwnCash(cash.totalCount(), cash.totalAmount(), market.currencyScale());
    }

    @Override
    public Summary summary(Scope scope, LocalDate from, LocalDate to) {
        MarketBrief market = market(scope);
        DayRange days = range(from, to, market);
        var where = inRange(scope, days).eq("status", OrderPaymentCodes.Status.CONFIRMED);
        long count = offlinePayments.count(where);
        long amount = offlinePayments.sumRecorded("MAIN", scope.entityNo(), scope.storeNo(), days.startUtc(),
                days.endUtc());
        long recharged = offlinePayments.sumRecharged("MAIN", scope.entityNo(), scope.storeNo(), days.startUtc(),
                days.endUtc());
        return new Summary(days.first().toString(), days.last().toString(), market.currency(), count, amount, recharged);
    }

    @Override
    public OfflineRecordView correct(Scope scope, String recordNo, CorrectCmd cmd) {
        MarketBrief market = market(scope);
        Instant now = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        Instant newReceivedAt = cmd.receivedAt() == null ? null : cmd.receivedAt().truncatedTo(ChronoUnit.SECONDS);
        if (newReceivedAt != null) {
            requireReceivedAt(newReceivedAt, now, market);
        }
        OfflineReceipt row = writes.execute(tx -> {
            OfflineReceipt current = lockForChange(scope, recordNo, cmd.expectedVersion(), now, market);
            requireMutableOrder(scope, current);
            // 不许借更正换币种；步长按原记录币种判
            if (!current.getCurrency().equals(cmd.currency())) {
                throw BizException.of(ErrorCode.BAD_REQUEST);
            }
            requireStep(cmd.amountMinor(), current.getCurrency(), market);
            LocalDateTime toAt = newReceivedAt == null
                    ? current.getReceivedAt() : LocalDateTime.ofInstant(newReceivedAt, ZoneOffset.UTC);
            if (current.getAmountMinor() == cmd.amountMinor() && current.getMethod().equals(cmd.method())
                    && current.getReceivedAt().equals(toAt)) {
                throw BizException.of(ErrorCode.BAD_REQUEST);
            }
            OfflineReceiptEvent event = event(recordNo, OfflineReceiptEvent.CORRECT, scope.actorNo(), now);
            event.setFromAmountMinor(current.getAmountMinor());
            event.setToAmountMinor(cmd.amountMinor());
            event.setFromMethod(current.getMethod());
            event.setToMethod(cmd.method());
            if (!current.getReceivedAt().equals(toAt)) {
                event.setFromReceivedAt(current.getReceivedAt());
                event.setToReceivedAt(toAt);
            }
            event.setReason(cmd.reason());
            current.setAmountMinor(cmd.amountMinor());
            current.setMethod(cmd.method());
            current.setReceivedAt(toAt);
            current.setCorrected(true);
            return afterChange(update(current, event));
        });
        return views(List.of(row), market).getFirst();
    }

    @Override
    public OfflineRecordView voidRecord(Scope scope, String recordNo, VoidCmd cmd) {
        MarketBrief market = market(scope);
        Instant now = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        OfflineReceipt row = writes.execute(tx -> {
            OfflineReceipt current = lockForChange(scope, recordNo, cmd.expectedVersion(), now, market);
            requireMutableOrder(scope, current);
            OfflineReceiptEvent event = event(recordNo, OfflineReceiptEvent.VOID, scope.actorNo(), now);
            event.setReason(cmd.reason());
            current.setStatus(OfflineReceipt.VOIDED);
            return afterChange(update(current, event));
        });
        return views(List.of(row), market).getFirst();
    }

    @Override
    public OfflineRecordView refundCash(Scope scope, String recordNo, RefundCmd cmd) {
        MarketBrief market = market(scope);
        Instant now = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        OfflineReceipt row = writes.execute(tx -> {
            OfflineReceipt current = lock(scope, recordNo);
            if (current == null) throw BizException.of(ErrorCode.NOT_FOUND);
            if (!"CASH".equals(current.getMethod()) || current.getAmountMinor() != cmd.amountMinor()) {
                throw BizException.of(ErrorCode.STORE_ORDER_STATE_INVALID);
            }
            if (OfflineReceipt.REFUNDED.equals(current.getStatus())) return current;
            if (!OfflineReceipt.RECORDED.equals(current.getStatus())
                    || current.getVersion() != cmd.expectedVersion()) {
                throw BizException.of(ErrorCode.CONFLICT);
            }
            storeSettlements.refundCash(current, scope.actorNo());
            OfflineReceiptEvent event = event(recordNo, OfflineReceiptEvent.REFUND, scope.actorNo(), now);
            event.setReason(cmd.reason());
            event.setFromAmountMinor(current.getAmountMinor());
            event.setFromMethod(current.getMethod());
            current.setStatus(OfflineReceipt.REFUNDED);
            return update(current, event);
        });
        return views(List.of(row), market).getFirst();
    }

    // ------------------------------------------------------------------ 写

    private OfflineReceipt insert(
            Scope scope, RecordCmd cmd, String keyHash, String requestHash, Instant receivedAt, Instant now,
            String parentOrder) {
        ownershipWrites.lockAndCheck("MAIN", scope.entityNo(), scope.storeNo());
        OfflineReceipt row = new OfflineReceipt();
        row.setTenantNo("MAIN");
        row.setRecordNo(numbers.next(BizNumber.OFFLINE_RECORD));
        row.setEntityNo(scope.entityNo());
        row.setStoreNo(scope.storeNo());
        row.setAmountMinor(cmd.amountMinor());
        row.setCurrency(cmd.currency());
        row.setMethod(cmd.method());
        row.setOrderNo(cmd.orderNo());
        row.setBizNo(cmd.bizNo());
        row.setNote(cmd.note());
        row.setReceivedAt(LocalDateTime.ofInstant(receivedAt, ZoneOffset.UTC));
        row.setStatus(OfflineReceipt.RECORDED);
        row.setCorrected(false);
        row.setRecordedBy(scope.actorNo());
        row.setRequestHash(requestHash);
        row.setVersion(1L);
        // 审计列沿仓库口径（JVM 本地时间）；显式给值，让 recordedAt 与 CREATE 事件是同一刻
        row.setCreatedAt(LocalDateTime.ofInstant(now, ZoneId.systemDefault()));
        OfflineReceiptEvent event = event(row.getRecordNo(), OfflineReceiptEvent.CREATE, scope.actorNo(), now);
        event.setToAmountMinor(cmd.amountMinor());
        event.setToMethod(cmd.method());
        appendHistory(row, event);
        offlinePayments.insert(row, parentOrder, canonicalKey(scope, keyHash));
        return row;
    }

    /** 乐观锁加一与事件同一事务；行已锁住，0 行只可能是并发改过，按版本不符回 10409。 */
    private OfflineReceipt update(OfflineReceipt current, OfflineReceiptEvent event) {
        appendHistory(current, event);
        if (offlinePayments.update(current) != 1) throw BizException.of(ErrorCode.CONFLICT);
        current.setVersion(current.getVersion() + 1);
        if (OfflineReceiptEvent.REFUND.equals(event.getAction())
                && offlinePayments.insertReversal(current, numbers.next(BizNumber.OFFLINE_RECORD),
                        event.getOccurredAt(), event.getActorNo()) != 1) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
        return current;
    }

    /** 挂在已付清的门店零售单上的记录不许作废 / 更正（退款是另一条路，P3）；其他订单号不判。 */
    private void requireMutableOrder(Scope scope, OfflineReceipt current) {
        if (current.getOrderNo() != null) {
            storeSettlements.requireMutable(scope.entityNo(), scope.storeNo(), current.getOrderNo());
        }
    }

    /** 作废 / 更正后，挂的若是门店零售单就重算付清（更正成更大的金额可能就此付清）。 */
    private OfflineReceipt afterChange(OfflineReceipt changed) {
        if (changed.getOrderNo() != null) {
            storeSettlements.afterOfflineChanged(changed);
        }
        return changed;
    }

    /** 本店、未作废、版本对得上、记账未超窗口（已拍板 D7-C，越界是状态不允许，回 10409）。 */
    private OfflineReceipt lockForChange(
            Scope scope, String recordNo, long expectedVersion, Instant now, MarketBrief market) {
        OfflineReceipt row = lock(scope, recordNo);
        if (row == null) {
            throw BizException.of(ErrorCode.NOT_FOUND);
        }
        if (!OfflineReceipt.RECORDED.equals(row.getStatus()) || row.getVersion() != expectedVersion) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
        if (!changeable(row.getCreatedAt(), now, StoreCalendars.of(market))) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
        return row;
    }

    private static OfflineReceiptEvent event(String recordNo, String action, String actorNo, Instant now) {
        OfflineReceiptEvent event = new OfflineReceiptEvent();
        event.setTenantNo("MAIN");
        event.setRecordNo(recordNo);
        event.setAction(action);
        event.setActorNo(actorNo);
        event.setOccurredAt(LocalDateTime.ofInstant(now, ZoneOffset.UTC));
        event.setCreatedAt(LocalDateTime.ofInstant(now, ZoneId.systemDefault()));
        return event;
    }

    // ------------------------------------------------------------------ 判

    /** 门店所属主体的市场：币种、小数位、时区都从这里取，不写死。 */
    private MarketBrief market(Scope scope) {
        return markets.find(merchants.marketOf(scope.entityNo()))
                .orElseThrow(() -> BizException.of(ErrorCode.BAD_REQUEST));
    }

    private static void requireStep(long amountMinor, String currency, MarketBrief market) {
        if (!CashStepPolicy.onStep(amountMinor, currency, market.currencyScale())) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
    }

    private static void requireReceivedAt(Instant receivedAt, Instant now, MarketBrief market) {
        if (receivedAt.isAfter(now.plus(FUTURE_SKEW)) || receivedAt.isBefore(windowStart(now, StoreCalendars.of(market)))) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
    }

    /** 记下的时间还在可更正、可作废的期限里。订单详情的「能不能作废」也用它 */
    static boolean changeable(LocalDateTime createdAt, Instant now, BusinessCalendar calendar) {
        return !createdAt.atZone(ZoneId.systemDefault()).toInstant().isBefore(windowStart(now, calendar));
    }

    private static Instant windowStart(Instant now, BusinessCalendar calendar) {
        return calendar.startOf(calendar.dateOf(now).minusDays(WINDOW_DAYS));
    }

    /**
     * 收现金前先撤回本单待付的收款码 / 付款链接（与刷卡发起前同一规则，ADR-071 Q2），否则现金和扫码会各收一次。
     * 要调支付服务，放在事务外；撤不掉说明顾客可能正在付款，不收。撤回之后又出的码由订单锁内的占用检查拦住。
     */
    private void revokeOpenCollection(Scope scope, String storeOrderNo, String shareNo) {
        var attempts = collectionAttempts == null ? null : collectionAttempts.getIfAvailable();
        if (attempts != null && !attempts.revokeFor(scope.storeNo(), storeOrderNo, shareNo, scope.actorNo())) {
            throw BizException.of(ErrorCode.STORE_ORDER_COLLECTION_IN_PROGRESS);
        }
    }

    /**
     * 订单视角的 orderNo 就是子单号；这里校验归属本店、不是还没结帐的点菜单，不改它的状态（已拍板 D3）——
     * 唯一例外是门店零售单，由 {@link StoreOrderSettlementService} 在写入事务里判付清。
     */
    private String requireOwnOrder(Scope scope, String orderNo) {
        var row = DataScopeContext.executeWithoutScope(() -> subOrders.selectOne(
                Wrappers.<OrdSubOrder>lambdaQuery()
                        .select(OrdSubOrder::getStoreOrderNo, OrdSubOrder::getPayGroupNo,
                                OrdSubOrder::getOrderKind, OrdSubOrder::getPayState)
                        .eq(OrdSubOrder::getStoreOrderNo, orderNo)
                        .eq(OrdSubOrder::getEntityNo, scope.entityNo())
                        .eq(OrdSubOrder::getStoreNo, scope.storeNo())));
        if (row == null) {
            throw BizException.of(ErrorCode.NOT_FOUND);
        }
        if (StoreOrderGate.awaitingBill(row)) {
            throw BizException.of(ErrorCode.STORE_ORDER_COLLECT_ON_BILL);
        }
        // 订单改造 K3：单店零售单没有合并支付单，收款记录的 pay_group_no 留空
        return row.getPayGroupNo();
    }

    private OfflineRecordView replay(OfflineReceipt row, String requestHash, MarketBrief market) {
        if (!Objects.equals(row.getRequestHash(), requestHash)) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
        return views(List.of(row), market).getFirst();
    }

    /** 首次请求的摘要：同一键换了操作人或任一字段都算不同体。实收时间按请求原样（不传就是不传）。 */
    private static String requestHash(Scope scope, RecordCmd cmd) {
        return Digests.sha256Hex(String.join("\u0001",
                scope.actorNo(),
                Long.toString(cmd.amountMinor()),
                cmd.currency(),
                cmd.method(),
                Objects.toString(cmd.orderNo(), ""),
                Objects.toString(cmd.note(), ""),
                cmd.receivedAt() == null ? "" : Long.toString(cmd.receivedAt().toEpochMilli()))
                // 只在带了业务单号时追加：不带的请求与加字段前算出的摘要一致，旧幂等键照常重放
                + (cmd.bizNo() == null ? "" : "\u0001biz:" + cmd.bizNo())
                + (cmd.splitShareNo() == null ? "" : "\u0001share:" + cmd.splitShareNo()));
    }

    private static DayRange range(LocalDate from, LocalDate to, MarketBrief market) {
        DayRange days = StoreCalendars.of(market).range(from, to);
        if (days.last().isBefore(days.first()) || days.first().plusDays(MAX_RANGE_DAYS).isBefore(days.last())) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        return days;
    }

    private static QueryWrapper<OfflineReceipt> inRange(Scope scope, DayRange days) {
        return Wrappers.<OfflineReceipt>query()
                .eq("tenant_no", "MAIN")
                .eq("entity_no", scope.entityNo())
                .eq("store_no", scope.storeNo())
                .ge("received_at", days.startUtc())
                .lt("received_at", days.endUtc());
    }

    /** 关键字按字面匹配：% 与 _ 不当通配。 */
    private static String escapeLike(String q) {
        return q.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    private static String encodeCursor(long epochMillis, long id) {
        return Base64.getUrlEncoder().withoutPadding()
                .encodeToString((epochMillis + ":" + id).getBytes(StandardCharsets.UTF_8));
    }

    private static long[] decodeCursor(String cursor) {
        try {
            String[] parts = new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8).split(":");
            if (parts.length != 2) {
                throw BizException.of(ErrorCode.BAD_REQUEST);
            }
            return new long[] {Long.parseLong(parts[0]), Long.parseLong(parts[1])};
        } catch (IllegalArgumentException malformed) {
            // 游标是本服务发出的不透明串；解不开就是调用方拼错了，不是服务端故障
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
    }

    // ------------------------------------------------------------------ 读

    private static String canonicalKey(Scope scope, String hash) {
        return Digests.sha256Hex("MAIN|" + scope.entityNo() + "|" + scope.storeNo() + "|" + hash);
    }

    private OfflineReceipt findKey(Scope scope, String keyHash) {
        return offlinePayments.findKey("MAIN", scope.entityNo(), scope.storeNo(), canonicalKey(scope, keyHash));
    }

    private OfflineReceipt lock(Scope scope, String no) {
        OfflineReceipt row = offlinePayments.lock("MAIN", scope.entityNo(), scope.storeNo(), no);
        // 储值充值收的钱：在这里改了，余额不会跟着变
        if (row != null && StoredValueTenderPort.RECHARGE_BIZ_TYPE.equals(row.getBizType())) {
            throw BizException.of(ErrorCode.SV_RECORD_LOCKED);
        }
        return row;
    }

    private List<OfflineReceiptEvent> history(OfflineReceipt row) {
        if (row.getOfflineHistory() == null) return List.of();
        return json.readValue(row.getOfflineHistory(), new TypeReference<List<OfflineReceiptEvent>>() {});
    }

    private void appendHistory(OfflineReceipt row, OfflineReceiptEvent event) {
        var entries = new ArrayList<>(history(row));
        entries.add(event);
        row.setOfflineHistory(json.writeValueAsString(entries));
    }

    private List<OfflineRecordView> views(List<OfflineReceipt> rows, MarketBrief market) {
        if (rows.isEmpty()) {
            return List.of();
        }
        ZoneId zone = ZoneId.of(market.timeZone());
        Map<String, List<OfflineReceiptEvent>> trail =
                rows.stream().collect(Collectors.toMap(OfflineReceipt::getRecordNo, this::history));
        /*
         * 记录人名称：店员在本店主体下的显示名优先；没填过就退回账号昵称，
         * 但注册默认的「微信用户」不算名字（认不出是谁）→ null，App 自己退回显示。
         */
        java.util.Set<String> actors = new java.util.HashSet<>();
        rows.forEach(r -> actors.add(r.getRecordedBy()));
        trail.values().forEach(es -> es.forEach(e -> actors.add(e.getActorNo())));
        actors.remove(null);
        Map<String, String> staffNames = merchants.staffDisplayNames(rows.get(0).getEntityNo(), actors);
        Map<String, String> names = new HashMap<>();
        Function<String, String> nameOf = no -> no == null ? null : names.computeIfAbsent(no,
                k -> staffNames.containsKey(k) ? staffNames.get(k) : users.find(k).map(UserBrief::nickname)
                        .filter(n -> !n.isBlank() && !DEFAULT_NICKNAME.equals(n)).orElse(null));
        List<OfflineRecordView> out = new ArrayList<>(rows.size());
        for (OfflineReceipt row : rows) {
            List<HistoryView> history = trail.getOrDefault(row.getRecordNo(), List.of()).stream()
                    .map(e -> new HistoryView(
                            iso(e.getOccurredAt(), zone),
                            e.getActorNo(),
                            nameOf.apply(e.getActorNo()),
                            e.getAction(),
                            e.getReason(),
                            e.getFromAmountMinor(),
                            e.getToAmountMinor(),
                            e.getFromMethod(),
                            e.getToMethod(),
                            iso(e.getFromReceivedAt(), zone),
                            iso(e.getToReceivedAt(), zone)))
                    .toList();
            out.add(new OfflineRecordView(
                    row.getRecordNo(),
                    row.getAmountMinor(),
                    row.getCurrency(),
                    row.getMethod(),
                    row.getOrderNo(),
                    row.getBizNo(),
                    row.getBizType(),
                    row.getNote(),
                    iso(row.getReceivedAt(), zone),
                    row.getRecordedBy(),
                    nameOf.apply(row.getRecordedBy()),
                    row.getCreatedAt().atZone(ZoneId.systemDefault()).withZoneSameInstant(zone)
                            .toOffsetDateTime().truncatedTo(ChronoUnit.SECONDS).format(ISO),
                    row.getStatus(),
                    Boolean.TRUE.equals(row.getCorrected()),
                    row.getVersion(),
                    history));
        }
        return out;
    }

    /** UTC 存储 → 门店市场偏移的 ISO 8601。 */
    private static String iso(LocalDateTime utc, ZoneId zone) {
        return utc == null ? null
                : utc.atOffset(ZoneOffset.UTC).atZoneSameInstant(zone).toOffsetDateTime()
                        .truncatedTo(ChronoUnit.SECONDS).format(ISO);
    }
}
