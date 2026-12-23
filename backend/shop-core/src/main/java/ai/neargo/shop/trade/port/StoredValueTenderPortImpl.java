package ai.neargo.shop.trade.port;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.idem.IdempotencyScope;
import ai.neargo.shop.spi.pay.PaidCollectionPort.PaidCollection;
import ai.neargo.shop.spi.pay.PaymentMethods;
import ai.neargo.shop.spi.trade.StoredValueTenderPort;
import ai.neargo.shop.spi.user.StoreOwnershipWritePort;
import ai.neargo.shop.store.entity.OrdTerminalPayment;
import ai.neargo.shop.store.mapper.PaymentMappers.TerminalPaymentMapper;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.mapper.StoreOrderRefundMapper;
import ai.neargo.shop.trade.mapper.StoredValueTenderMapper;
import ai.neargo.shop.trade.mapper.TradeMappers.SubOrderMapper;
import ai.neargo.shop.trade.order.machine.collection.CollectionAttemptStatus;
import ai.neargo.shop.trade.order.service.create.CheckoutDigests;
import ai.neargo.shop.trade.service.CollectionAttempts;
import ai.neargo.shop.trade.service.CollectionEntry;
import ai.neargo.shop.trade.service.StoreOrderRefundService;
import ai.neargo.shop.trade.service.StoreOrderSettlementService;
import ai.neargo.shop.trade.service.StoreOrderSplitService;
import ai.neargo.shop.trade.service.impl.StoreOrderGate;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/** {@link StoredValueTenderPort} 的交易侧实现。 */
@Component
public class StoredValueTenderPortImpl implements StoredValueTenderPort {

    private static final String TENANT = "MAIN";
    /** 撤回原因：顾客点了不付、收下时订单已经变了 */
    private static final String REJECTED = "REJECTED";
    private static final String ORDER_CHANGED = "ORDER_CHANGED";

    private final StoredValueTenderMapper rows;
    private final StoreOwnershipWritePort ownership;
    private final TerminalPaymentMapper attempts;
    private final SubOrderMapper orders;
    private final StoreOrderSettlementService settlements;
    private final CollectionAttempts collections;
    private final StoreOrderSplitService splits;
    private final StoreOrderRefundMapper refundPlans;
    private final StoreOrderRefundService refunds;
    private final TransactionTemplate writes;

    public StoredValueTenderPortImpl(StoredValueTenderMapper rows, StoreOwnershipWritePort ownership,
            TerminalPaymentMapper attempts, SubOrderMapper orders, StoreOrderSettlementService settlements,
            CollectionAttempts collections, StoreOrderSplitService splits, StoreOrderRefundMapper refundPlans,
            StoreOrderRefundService refunds,
            @Qualifier(ModuleDataSources.TRADE_TX_MANAGER) PlatformTransactionManager manager) {
        this.rows = rows;
        this.ownership = ownership;
        this.attempts = attempts;
        this.orders = orders;
        this.settlements = settlements;
        this.collections = collections;
        this.splits = splits;
        this.refundPlans = refundPlans;
        this.refunds = refunds;
        this.writes = new TransactionTemplate(manager);
        this.writes.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    @Override
    public String recordRecharge(RechargeReceipt r) {
        String recorded = rows.rechargeRecordNo(r.entityNo(), r.storeNo(), r.rechargeNo());
        if (recorded != null) return recorded;
        String recordNo = BizKey.next(BizKey.OFFLINE_RECORD);
        String hash = CheckoutDigests.hash(String.join("|", r.rechargeNo(), Long.toString(r.amountMinor()),
                r.currency(), r.method()));
        try {
            writes.executeWithoutResult(tx -> {
                ownership.lockAndCheck(TENANT, r.entityNo(), r.storeNo());
                rows.insertRecharge(r.entityNo(), r.storeNo(), r.rechargeNo(), recordNo, r.amountMinor(), r.currency(),
                        r.method(), r.note(), utc(r.receivedAt()), r.operatorNo(), hash, LocalDateTime.now());
            });
            return recordNo;
        } catch (DuplicateKeyException race) {
            // 恢复任务与店员的请求撞上：唯一键只留一行，读回那一行
            String winner = rows.rechargeRecordNo(r.entityNo(), r.storeNo(), r.rechargeNo());
            if (winner == null) throw race;
            return winner;
        }
    }

    @Override
    public void reverseRecharge(String entityNo, String storeNo, String rechargeNo, String operatorNo, Instant at) {
        writes.executeWithoutResult(tx -> {
            // 改到了才记负数行；改不到说明已经冲正过，或根本没记过收款
            if (rows.markRechargeReversed(entityNo, storeNo, rechargeNo) == 0) return;
            if (rows.insertRechargeReversal(entityNo, storeNo, rechargeNo, BizKey.next(BizKey.OFFLINE_RECORD), utc(at),
                    operatorNo) != 1) throw BizException.of(ErrorCode.CONFLICT);
        });
    }

    // ---- 用余额付门店订单 ----

    @Override
    public Optional<Attempt> replay(String storeNo, String requestId, String payloadHash) {
        return unscoped(() -> {
            OrdTerminalPayment row = attempts.selectOne(new QueryWrapper<OrdTerminalPayment>().eq("tenant_no", TENANT)
                    .eq("store_no", storeNo).eq("idem_key", requestId));
            if (row != null && !payloadHash.equals(row.getRequestSha256())) throw BizException.of(ErrorCode.CONFLICT);
            return Optional.ofNullable(row).map(this::view);
        });
    }

    @Override
    public Attempt open(OpenCmd cmd) {
        if (!collections.revokeFor(cmd.storeNo(), cmd.storeOrderNo(), null, cmd.operatorNo())) {
            throw BizException.of(ErrorCode.STORE_ORDER_COLLECTION_IN_PROGRESS);
        }
        try {
            return unscoped(() -> writes.execute(tx -> view(reserve(cmd))));
        } catch (DuplicateKeyException race) {
            // 同一请求号重发，或另一台收银机刚占了这张单
            return replay(cmd.storeNo(), cmd.requestId(), cmd.payloadHash())
                    .orElseThrow(() -> BizException.of(ErrorCode.STORE_ORDER_COLLECTION_IN_PROGRESS));
        }
    }

    private OrdTerminalPayment reserve(OpenCmd cmd) {
        OrdSubOrder order = lockOrder(cmd.storeOrderNo());
        if (order == null || !cmd.entityNo().equals(order.getEntityNo())
                || !cmd.storeNo().equals(order.getStoreNo())) throw BizException.of(ErrorCode.NOT_FOUND);
        if (!OrdSubOrder.WAIT_PAY.equals(order.getStatus())) {
            throw BizException.of(ErrorCode.STORE_ORDER_STATE_INVALID);
        }
        // 以后要能退回余额，所以只收走门店统一退款的单
        boolean refundable = orders.selectCount(new QueryWrapper<OrdSubOrder>().eq("id", order.getId())
                .apply(StoreOrderGate.REFUNDABLE)) > 0;
        if (!StoreOrderGate.counter(order) || !refundable || splits.current(new StoreOrderSplitService.Scope(
                cmd.entityNo(), cmd.storeNo(), cmd.operatorNo()), cmd.storeOrderNo()) != null) {
            throw BizException.of(ErrorCode.SV_ORDER_UNAVAILABLE);
        }
        if (!cmd.currency().equals(order.getCurrency())) {
            throw BizException.of(ErrorCode.STORE_ORDER_CURRENCY_MISMATCH);
        }
        if (cmd.amountMinor() > due(order)) throw BizException.of(ErrorCode.STORE_ORDER_AMOUNT_EXCEEDS_DUE);
        if (attempts.selectCount(new QueryWrapper<OrdTerminalPayment>().eq("tenant_no", TENANT)
                .eq("store_order_no", cmd.storeOrderNo()).in("status", CollectionAttemptStatus.ACTIVE)) > 0) {
            throw BizException.of(ErrorCode.STORE_ORDER_TERMINAL_PAYMENT_IN_PROGRESS);
        }
        var row = new OrdTerminalPayment();
        row.setTenantNo(TENANT);
        row.setAttemptNo(BizKey.next(BizKey.STORED_VALUE_PAYMENT));
        row.setEntityNo(order.getEntityNo());
        row.setStoreNo(order.getStoreNo());
        row.setPayGroupNo(order.getPayGroupNo());
        row.setStoreOrderNo(order.getStoreOrderNo());
        row.setEntry(CollectionEntry.STORED_VALUE);
        row.setAmountMinor(cmd.amountMinor());
        row.setCurrency(order.getCurrency());
        row.setStatus(CollectionAttemptStatus.PENDING);
        row.setIdemKey(cmd.requestId());
        row.setRequestSha256(cmd.payloadHash());
        row.setExpireAt(LocalDateTime.now().plusMinutes(cmd.confirmMinutes()));
        row.setOperatorNo(cmd.operatorNo());
        attempts.insert(row);
        return row;
    }

    @Override
    public Optional<Attempt> find(String paymentNo) {
        return unscoped(() -> Optional.ofNullable(attempt(paymentNo, false)).map(this::view));
    }

    @Override
    public boolean accept(String paymentNo) {
        OrdTerminalPayment found = unscoped(() -> attempt(paymentNo, false));
        if (found == null) return false;
        return Boolean.TRUE.equals(unscoped(() -> writes.execute(tx -> {
            OrdSubOrder order = lockOrder(found.getStoreOrderNo());
            OrdTerminalPayment row = attempt(paymentNo, true);
            if (CollectionAttemptStatus.SUCCEEDED.equals(row.getStatus())) return true;
            if (!CollectionAttemptStatus.PENDING.equals(row.getStatus())) return false;
            LocalDateTime now = LocalDateTime.now();
            if (!row.getExpireAt().isAfter(now)) {
                move(row, CollectionAttemptStatus.EXPIRED, null);
                return false;
            }
            // 等确认时扫码的钱晚到、订单被取消：不收，也不留着这一笔再试
            if (order == null || !OrdSubOrder.WAIT_PAY.equals(order.getStatus())
                    || row.getAmountMinor() > due(order)) {
                move(row, CollectionAttemptStatus.CANCELLED, ORDER_CHANGED);
                return false;
            }
            boolean attached = settlements.attachCollection(new PaidCollection(paymentNo, row.getStoreNo(),
                    row.getStoreOrderNo(), row.getCurrency(), row.getAmountMinor(), PaymentMethods.STORED_VALUE,
                    PaymentMethods.STORED_VALUE, null, System.currentTimeMillis()));
            if (!attached) throw BizException.of(ErrorCode.CONFLICT);
            attempts.update(null, CollectionAttemptStatus.settle(TENANT, paymentNo,
                    Set.of(CollectionAttemptStatus.PENDING), CollectionAttemptStatus.SUCCEEDED, now)
                    .set("pay_order_no", paymentNo).set("paid_minor", row.getAmountMinor())
                    .set("pay_channel", PaymentMethods.STORED_VALUE)
                    .set("payment_method", PaymentMethods.STORED_VALUE).set("paid_at", now));
            return true;
        })));
    }

    @Override
    public Attempt close(String paymentNo, boolean rejected) {
        OrdTerminalPayment row = unscoped(() -> attempt(paymentNo, false));
        if (row == null) throw BizException.of(ErrorCode.NOT_FOUND);
        if (CollectionAttemptStatus.PENDING.equals(row.getStatus())) {
            boolean expired = !row.getExpireAt().isAfter(LocalDateTime.now());
            unscoped(() -> move(row, expired ? CollectionAttemptStatus.EXPIRED : CollectionAttemptStatus.CANCELLED,
                    rejected && !expired ? REJECTED : null));
        }
        return find(paymentNo).orElseThrow();
    }

    @Override
    public Attempt returnUnpaid(String paymentNo, String operatorNo, String reason) {
        OrdTerminalPayment found = unscoped(() -> attempt(paymentNo, false));
        if (found == null) throw BizException.of(ErrorCode.NOT_FOUND);
        String refundNo = StoreOrderRefundMapper.PREFIX + IdempotencyScope.requestHash("SV_RETURN", paymentNo)
                .substring(0, 29).toUpperCase(Locale.ROOT);
        unscoped(() -> writes.execute(tx -> {
            OrdSubOrder order = lockOrder(found.getStoreOrderNo());
            OrdTerminalPayment row = attempt(paymentNo, true);
            if (RETURNED.equals(row.getFailCode())) return null;
            if (!CollectionAttemptStatus.SUCCEEDED.equals(row.getStatus())
                    || !OrdSubOrder.WAIT_PAY.equals(order.getStatus())) {
                throw BizException.of(ErrorCode.STORE_ORDER_STATE_INVALID);
            }
            String recordNo = rows.paymentRecordNo(paymentNo);
            if (recordNo == null || rows.markPaymentReversed(recordNo) != 1 || rows.insertPaymentReversal(recordNo,
                    BizKey.next(BizKey.OFFLINE_RECORD), "SV_RETURN:" + paymentNo, LocalDateTime.now(), operatorNo,
                    reason) != 1) {
                throw BizException.of(ErrorCode.CONFLICT);
            }
            // 先到下面马上执行；中断了一分钟后由退款对账任务接着做
            refundPlans.insertLeg(refundNo, row.getStoreOrderNo(), PaymentMethods.STORED_VALUE, recordNo,
                    row.getCurrency(), row.getAmountMinor(), paymentNo, IdempotencyScope.requestHash(paymentNo),
                    operatorNo, System.currentTimeMillis() + 60_000);
            attempts.update(null, new UpdateWrapper<OrdTerminalPayment>().eq("id", row.getId())
                    .set("fail_code", RETURNED).set("updated_at", LocalDateTime.now()).setSql("version=version+1"));
            return null;
        }));
        refunds.get(new StoreOrderRefundService.Scope(found.getEntityNo(), found.getStoreNo(), operatorNo, false,
                false, true), found.getStoreOrderNo(), refundNo);
        return find(paymentNo).orElseThrow();
    }

    @Override
    public List<String> expire(int limit) {
        List<OrdTerminalPayment> due = unscoped(() -> attempts.selectList(new QueryWrapper<OrdTerminalPayment>()
                .eq("entry", CollectionEntry.STORED_VALUE).eq("status", CollectionAttemptStatus.PENDING)
                .le("expire_at", LocalDateTime.now()).orderByAsc("id").last("LIMIT " + limit)));
        return due.stream().filter(row -> unscoped(() -> move(row, CollectionAttemptStatus.EXPIRED, null)))
                .map(OrdTerminalPayment::getAttemptNo).toList();
    }

    /** 与别的收款同一个次序：合并支付单 → 门店订单 → 收款尝试 */
    private OrdSubOrder lockOrder(String storeOrderNo) {
        settlements.lockPayGroup(storeOrderNo);
        return orders.selectOne(new QueryWrapper<OrdSubOrder>().eq("tenant_no", TENANT)
                .eq("store_order_no", storeOrderNo).last("LIMIT 1 FOR UPDATE"));
    }

    private long due(OrdSubOrder order) {
        return order.getPayAmount() - settlements.paidMinor(order.getEntityNo(), order.getStoreNo(),
                order.getStoreOrderNo(), order.getCurrency());
    }

    private OrdTerminalPayment attempt(String paymentNo, boolean lock) {
        return attempts.selectOne(new QueryWrapper<OrdTerminalPayment>().eq("tenant_no", TENANT)
                .eq("attempt_no", paymentNo).eq("entry", CollectionEntry.STORED_VALUE).last(lock, "FOR UPDATE"));
    }

    private boolean move(OrdTerminalPayment row, String to, String reason) {
        return attempts.update(null, CollectionAttemptStatus.move(TENANT, row.getAttemptNo(),
                Set.of(CollectionAttemptStatus.PENDING), to, LocalDateTime.now())
                .set(reason != null, "fail_code", reason)) == 1;
    }

    private Attempt view(OrdTerminalPayment row) {
        boolean expired = !row.getExpireAt().isAfter(LocalDateTime.now());
        String status = switch (row.getStatus()) {
            case CollectionAttemptStatus.SUCCEEDED -> RETURNED.equals(row.getFailCode()) ? RETURNED : ACCEPTED;
            case CollectionAttemptStatus.CANCELLED -> CANCELLED;
            case CollectionAttemptStatus.PENDING -> expired ? EXPIRED : WAITING;
            default -> EXPIRED;
        };
        OrdSubOrder order = orders.selectOne(new QueryWrapper<OrdSubOrder>().eq("tenant_no", TENANT)
                .eq("store_order_no", row.getStoreOrderNo()).last("LIMIT 1"));
        return new Attempt(row.getAttemptNo(), row.getEntityNo(), row.getStoreNo(), row.getStoreOrderNo(), status,
                REJECTED.equals(row.getFailCode()), row.getAmountMinor(), row.getCurrency(),
                order == null ? 0 : order.getPayAmount(),
                row.getExpireAt().atZone(ZoneId.systemDefault()).toInstant());
    }

    private static <T> T unscoped(Supplier<T> action) {
        return DataScopeContext.executeWithoutScope(action::get);
    }

    private static LocalDateTime utc(Instant at) {
        return LocalDateTime.ofInstant(at, ZoneOffset.UTC);
    }
}
