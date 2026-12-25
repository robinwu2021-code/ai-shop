package ai.neargo.shop.food.service.support;

import ai.neargo.shop.food.mapper.FoodMappers.LineGiftMapper;
import ai.neargo.shop.food.entity.FnbLineGift;
import ai.neargo.shop.food.dto.BusinessCloseContracts.Gifts;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.pricing.PricingSnapshotHash;
import ai.neargo.shop.food.dto.BusinessCloseContracts.Issue;
import ai.neargo.shop.food.dto.BusinessCloseContracts.Money;
import ai.neargo.shop.food.dto.BusinessCloseContracts.OrderReceivable;
import ai.neargo.shop.food.dto.BusinessCloseContracts.PreviewReq;
import ai.neargo.shop.food.dto.BusinessCloseContracts.ReportVO;
import ai.neargo.shop.food.dto.OrderExceptionContracts;
import ai.neargo.shop.food.entity.FnbBusinessDay;
import ai.neargo.shop.food.entity.FnbCheck;
import ai.neargo.shop.food.entity.FnbCloseException;
import ai.neargo.shop.food.entity.FnbCloseRun;
import ai.neargo.shop.food.entity.FnbCoreOrderBinding;
import ai.neargo.shop.food.entity.FnbKitchenEvent;
import ai.neargo.shop.food.entity.FnbKitchenTask;
import ai.neargo.shop.food.entity.FnbKitchenTicket;
import ai.neargo.shop.food.entity.FnbOperationReceipt;
import ai.neargo.shop.food.entity.FnbOrderBatch;
import ai.neargo.shop.food.entity.FnbOrderException;
import ai.neargo.shop.food.entity.FnbOrderLine;
import ai.neargo.shop.food.entity.FnbReturn;
import ai.neargo.shop.food.entity.FnbSettlement;
import ai.neargo.shop.food.entity.FnbSettlementItem;
import ai.neargo.shop.food.entity.FnbTable;
import ai.neargo.shop.food.entity.FnbTableOccupancy;
import ai.neargo.shop.food.mapper.FoodBusinessOperationsMapper;
import ai.neargo.shop.food.mapper.FoodIndustryOperationsMapper;
import ai.neargo.shop.food.mapper.FoodMappers;
import ai.neargo.shop.food.policy.FoodCommandFingerprint;
import ai.neargo.shop.spi.trade.IndustryBatchCollectionPort;
import ai.neargo.shop.spi.trade.IndustryBatchCollectionPort.Status;
import ai.neargo.shop.spi.trade.IndustryOrderPort;
import ai.neargo.shop.spi.trade.IndustryStoreOrderPort;
import ai.neargo.shop.spi.trade.IndustryStoreOrderPort.View;
import ai.neargo.shop.spi.trade.PricingSourceFactsPort.Scope;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;

import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * 一个营业日现在的样子：收了多少、还有哪些没处理完（TDD-餐饮日结收尾）。只读。
 *
 * <p>点餐在行业库，结帐与退菜在交易库，收了多少、退了多少在零售：三处分开读，不能在事务里调。
 * 读的先后之间可能有变，所以签核前要重新读一次，与预览时的 {@link ReportVO#sourceHash()} 比。
 */
public final class BusinessDayFacts {
    private static final String MAIN = "MAIN";
    /** 没成的单，不算钱也不用处理。 */
    private static final Set<String> LOST = Set.of("CANCELLED", "FAILED");
    /** 落定的单；其余（准备中、送单中、结果未知）都还没落定。 */
    private static final Set<String> PLACED = Set.of("BOUND", "ACCEPTED");
    /** 退菜到这里就不会再变；其中批准的、关掉的还要看钱退成没有。 */
    private static final Set<String> RETURN_DONE = Set.of("APPROVED", "REJECTED", "CANCELLED", "CLOSED", "REFUNDED");
    private static final Set<String> REFUND_OPEN = Set.of("PENDING", "UNKNOWN", "FAILED");
    private static final int CHUNK = 500;

    private final FoodMappers.BusinessDayMapper days;
    private final FoodMappers.CloseRunMapper runs;
    private final FoodMappers.CloseExceptionMapper carries;
    private final FoodMappers.OrderBatchMapper batches;
    private final FoodMappers.OrderLineMapper lines;
    private final FoodMappers.CoreOrderBindingMapper bindings;
    private final FoodMappers.CheckMapper checks;
    private final FoodMappers.OperationReceiptMapper receipts;
    private final FoodMappers.TableOccupancyMapper occupancies;
    private final FoodMappers.TableMapper tables;
    private final FoodMappers.OrderExceptionMapper exceptions;
    private final FoodMappers.KitchenTicketMapper tickets;
    private final FoodMappers.KitchenTaskMapper tasks;
    private final FoodMappers.KitchenEventMapper events;
    private final FoodMappers.ReturnMapper returns;
    private final FoodMappers.SettlementMapper settlements;
    private final FoodMappers.SettlementItemMapper settlementItems;
    private final FoodBusinessOperationsMapper operations;
    private final FoodIndustryOperationsMapper industryOperations;
    private final UnbilledBatchReceivable unbilled;
    private final IndustryBatchCollectionPort collections;
    private final DiningPostpayCheckout postpay;
    private final Supplier<IndustryStoreOrderPort> storeOrders;
    private final Supplier<IndustryOrderPort> coreOrders;
    private final ObjectMapper json;
    private ReturnRefundRecords refundRecords;

    public BusinessDayFacts(FoodMappers.BusinessDayMapper days, FoodMappers.CloseRunMapper runs,
            FoodMappers.CloseExceptionMapper carries, FoodMappers.OrderBatchMapper batches,
            FoodMappers.OrderLineMapper lines, FoodMappers.CoreOrderBindingMapper bindings,
            FoodMappers.CheckMapper checks, FoodMappers.OperationReceiptMapper receipts,
            FoodMappers.TableOccupancyMapper occupancies, FoodMappers.TableMapper tables,
            FoodMappers.OrderExceptionMapper exceptions, FoodMappers.KitchenTicketMapper tickets,
            FoodMappers.KitchenTaskMapper tasks, FoodMappers.KitchenEventMapper events,
            FoodMappers.ReturnMapper returns, FoodMappers.SettlementMapper settlements,
            FoodMappers.SettlementItemMapper settlementItems, FoodBusinessOperationsMapper operations,
            FoodIndustryOperationsMapper industryOperations, UnbilledBatchReceivable unbilled,
            IndustryBatchCollectionPort collections, DiningPostpayCheckout postpay,
            Supplier<IndustryStoreOrderPort> storeOrders, Supplier<IndustryOrderPort> coreOrders, ObjectMapper json) {
        this.days = days;
        this.runs = runs;
        this.carries = carries;
        this.batches = batches;
        this.lines = lines;
        this.bindings = bindings;
        this.checks = checks;
        this.receipts = receipts;
        this.occupancies = occupancies;
        this.tables = tables;
        this.exceptions = exceptions;
        this.tickets = tickets;
        this.tasks = tasks;
        this.events = events;
        this.returns = returns;
        this.settlements = settlements;
        this.settlementItems = settlementItems;
        this.operations = operations;
        this.industryOperations = industryOperations;
        this.unbilled = unbilled;
        this.collections = collections;
        this.postpay = postpay;
        this.storeOrders = storeOrders;
        this.coreOrders = coreOrders;
        this.json = json;
    }

    private LineGiftMapper gifts;
    private LinePortions portions;

    /** 装上才列得出赠掉多少 */
    public BusinessDayFacts withGifts(LineGiftMapper gifts, LinePortions portions) {
        this.gifts = gifts;
        this.portions = portions;
        return this;
    }

    /** 装上才看得到关帐之后退的钱 */
    public BusinessDayFacts withRefunds(ReturnRefundRecords refundRecords) {
        this.refundRecords = refundRecords;
        return this;
    }

    /** 结转已经两个人确认过：提的人和批的人不同，责任人、去向、原因都写了。 */
    public static boolean approvedCarry(FnbCloseException row) {
        return "SYNC".equals(row.getKind())
                && "CARRIED".equals(row.getStatus())
                && row.getProposedBy() != null
                && row.getApprovedBy() != null
                && !row.getProposedBy().equals(row.getApprovedBy())
                && row.getOwnerNo() != null
                && row.getNextDayNo() != null
                && row.getDispositionReason() != null
                && row.getApprovedAt() != null;
    }

    /** 一次读取的中间结果。 */
    private static final class Reading {
        final String entity;
        final String store;
        final LocalDate date;
        final String currency;
        final Map<String, Issue> issues = new LinkedHashMap<>();
        final Map<String, Issue> uncollected = new LinkedHashMap<>();
        final Map<String, Issue> lateCollected = new LinkedHashMap<>();
        final List<Issue> lateRefunded = new ArrayList<>();
        final Set<String> currencies = new TreeSet<>();
        long collected;
        long refunded;
        long owed;
        long writtenOff;
        long late;
        long lateRefunds;

        Reading(String entity, String store, LocalDate date, String currency) {
            this.entity = entity;
            this.store = store;
            this.date = date;
            this.currency = currency;
        }

        void issue(String kind, String ref, String reason, String handleAt, LocalDate day, String batch, String check,
                String table, Long amount) {
            issues.putIfAbsent(kind + ":" + ref,
                    new Issue(kind, ref, reason, handleAt, day, batch, check, table, null, amount));
        }

        /** 金额说不出时每个币种都列；说得出就只列在自己的币种。早先几天留下的只列出来，不算进这天的合计。 */
        void unpaid(String ref, String reason, String handleAt, LocalDate day, String batch, String check,
                String table, Long amount, String unit) {
            if (unit != null && date.equals(day)) currencies.add(unit);
            if (unit != null && !unit.equals(currency)) return;
            uncollected.putIfAbsent(ref, new Issue("AR", ref, reason, handleAt, day, batch, check, table, null, amount));
            if (amount != null && date.equals(day)) owed = Math.addExact(owed, amount);
        }

        void money(String unit, long in, long out) {
            currencies.add(unit);
            if (!currency.equals(unit)) return;
            collected = Math.addExact(collected, in);
            refunded = Math.addExact(refunded, out);
        }
    }

    /**
     * @param day    已经开了的营业日；还没开就为空，那时看不出结转和其他要跟进的事项
     * @param bounds 这天的起止（UTC）；门店没有营业策略时为空，那时看不出关帐后退的款
     */
    public ReportVO read(String entity, String store, String actor, PreviewReq req, FnbBusinessDay day,
            List<LocalDateTime> bounds) {
        var r = new Reading(entity, store, req.businessDate(), req.currency());
        var dayBatches = batches.selectList(Wrappers.<FnbOrderBatch>lambdaQuery()
                .eq(FnbOrderBatch::getTenantNo, MAIN)
                .eq(FnbOrderBatch::getEntityNo, entity)
                .eq(FnbOrderBatch::getStoreNo, store)
                .eq(FnbOrderBatch::getBusinessDate, r.date)
                .orderByAsc(FnbOrderBatch::getBatchNo));
        var placed = dayBatches.stream().filter(b -> PLACED.contains(b.getStatus())).toList();
        var bound = bound(r, placed);
        var core = coreOrders(entity, store, actor, bound.values());

        var atTable = placed.stream().filter(BusinessDayFacts::paidAtTable).toList();
        ownOrders(r, placed.stream().filter(b -> !paidAtTable(b) && !PickupReceipts.matches(b)).toList(), bound, core);
        var pickups = pickups(r, placed, core);
        for (var state : pickups.values())
            if (pickup(r, state) instanceof View view) r.money(view.currency(), paid(view), view.refundedMinor());
        tableBills(r, atTable.stream().map(FnbOrderBatch::getBatchNo).toList());
        openChecks(r, actor);
        writtenOff(r, pickups);
        var dayReturns = returns(r, dayBatches);
        orderExceptions(r);
        pending(dayBatches).forEach(b -> r.issue("SYNC", b.getBatchNo(), "ORDER_PENDING", "ORDER", r.date,
                b.getBatchNo(), b.getCheckNo(), b.getTableNo(), null));
        earlierUnpaid(r, actor, dayBatches, bounds);
        if (bounds != null && refundRecords != null)
            lateRefunds(r, bounds.getFirst().toInstant(ZoneOffset.UTC), bounds.getLast().toInstant(ZoneOffset.UTC));
        if (day != null) {
            followUps(entity, store, day).forEach((ref, reason) ->
                    r.issue("SYNC", ref, reason, reason, r.date, null, null, null, null));
            incoming(r, actor, day);
        }
        return report(r, dayBatches, dayReturns, bound, core);
    }

    private TreeMap<String, FnbCoreOrderBinding> bound(Reading r, Collection<FnbOrderBatch> rows) {
        return in(rows.stream().map(FnbOrderBatch::getBatchNo).toList(), part -> bindings.selectList(
                        Wrappers.<FnbCoreOrderBinding>lambdaQuery()
                                .eq(FnbCoreOrderBinding::getTenantNo, MAIN)
                                .eq(FnbCoreOrderBinding::getEntityNo, r.entity)
                                .in(FnbCoreOrderBinding::getBatchNo, part)
                                .eq(FnbCoreOrderBinding::getStatus, "BOUND"))).stream()
                .collect(Collectors.toMap(FnbCoreOrderBinding::getBatchNo, Function.identity(), (a, b) -> {
                    throw BizException.of(ErrorCode.CONFLICT);
                }, TreeMap::new));
    }

    private static boolean paidAtTable(FnbOrderBatch batch) {
        return "POSTPAY".equals(batch.getPayMode()) && batch.getCheckNo() != null;
    }

    private static List<FnbOrderBatch> pending(List<FnbOrderBatch> rows) {
        return rows.stream().filter(b -> !PLACED.contains(b.getStatus()) && !LOST.contains(b.getStatus())).toList();
    }

    /** 自己有一张收款单的批次：先付堂食、外带、外送，和还没受理的后付外带。 */
    private void ownOrders(Reading r, List<FnbOrderBatch> rows, Map<String, FnbCoreOrderBinding> bound,
            Map<String, IndustryOrderPort.Result> core) {
        var views = views(r, rows.stream().map(b -> bound.get(b.getBatchNo())).filter(Objects::nonNull)
                .map(FnbCoreOrderBinding::getStoreOrderNo).toList());
        for (var batch : rows) {
            var binding = bound.get(batch.getBatchNo());
            var view = binding == null ? null : views.get(binding.getStoreOrderNo());
            if (view != null) r.money(view.currency(), paid(view), view.refundedMinor());
            if (view != null && !View.AWAITING_PAYMENT.equals(view.status())) continue;
            var source = core.get(batch.getBatchNo());
            // 外卖平台代收的单，门店订单里没有收款，看原单付清没有
            if (view == null && source != null && "PAID".equals(source.status())) continue;
            if ("POSTPAY".equals(batch.getPayMode())) {
                notAccepted(r, batch);
            } else if (view != null) {
                r.issue("AR", batch.getBatchNo(), "PREPAY_UNPAID", "ORDER", r.date, batch.getBatchNo(),
                        batch.getCheckNo(), batch.getTableNo(), view.totalMinor() - view.paidMinor());
            } else {
                r.issue("PAY_UNKNOWN", batch.getBatchNo(), "PAYMENT_UNCONFIRMED", "ORDER", r.date, batch.getBatchNo(),
                        batch.getCheckNo(), batch.getTableNo(), null);
            }
        }
    }

    /**
     * 一批已受理的后付外带的收款现状。
     *
     * @param due  对不上零售订单时为空
     * @param paid 收了钱的那张门店订单：按批次结帐的是结帐单那张，不是批次原来的；没收到为空
     */
    private record PickupState(FnbOrderBatch batch, DiningPostpayCheckout.PickupDue due, View paid) { }

    /** 有没有收、欠多少都由结帐那边判断，这里只去读收了钱的那张单。 */
    private Map<String, PickupState> pickups(Reading r, Collection<FnbOrderBatch> rows,
            Map<String, IndustryOrderPort.Result> core) {
        var mine = rows.stream().filter(PickupReceipts::matches).toList();
        var dues = postpay.pickupDues(r.entity, r.store,
                mine.stream().filter(b -> core.containsKey(b.getBatchNo())).toList(), core);
        var views = views(r, dues.values().stream().filter(DiningPostpayCheckout.PickupDue::collected)
                .flatMap(d -> Stream.of(d.storeOrderNo(), d.subOrderNo())).filter(Objects::nonNull).toList());
        var result = new LinkedHashMap<String, PickupState>();
        for (var batch : mine) {
            var due = dues.get(batch.getBatchNo());
            // 两张单只会收在其中一张上，取收了钱的那张，不相加
            var paid = due == null || !due.collected() ? null : Stream.of(due.storeOrderNo(), due.subOrderNo())
                    .filter(Objects::nonNull).map(views::get).filter(Objects::nonNull)
                    .filter(v -> Set.of(View.PAID, View.REFUNDED).contains(v.status())).findFirst().orElse(null);
            result.put(batch.getBatchNo(), new PickupState(batch, due, paid));
        }
        return result;
    }

    /** 收了钱的回那张单；没收的列未收，说不清的拦住，作废、取消的不列。 */
    private View pickup(Reading r, PickupState state) {
        if (state.paid() != null) return state.paid();
        var due = state.due();
        var batch = state.batch();
        String no = batch.getBatchNo();
        if (due == null || due.collected()) {
            r.issue("PAY_UNKNOWN", no, "PAYMENT_UNCONFIRMED", "ORDER", batch.getBusinessDate(), no, null, null, null);
        } else if (due.unpaid() && due.settlementNo() != null && due.storeOrderNo() != null) {
            // 客人可能正在付；还没建成门店订单的付不了，照未收算
            r.issue("PAY_UNKNOWN", no, "PICKUP_SETTLING", "ORDER", batch.getBusinessDate(), no, null, null,
                    due.dueMinor());
        } else if (due.unpaid()) {
            r.unpaid(no, "PICKUP_UNPAID", "ORDER", batch.getBusinessDate(), no, null, null, due.dueMinor(),
                    due.currency());
        }
        return null;
    }

    /** 还没受理的后付外带：还不能结帐，应收从菜单行算 */
    private void notAccepted(Reading r, FnbOrderBatch batch) {
        var due = due(batch);
        r.unpaid(batch.getBatchNo(), "PICKUP_UNPAID", "ORDER", batch.getBusinessDate(), batch.getBatchNo(), null, null,
                due == null ? null : due.effectiveMinor(), due == null ? null : due.currency());
    }

    /** 零售的「已收」只含当面收的，顾客线上付的不在里面；已付清、已全退的单至少收足过应付。 */
    private static long paid(View view) {
        return Set.of(View.PAID, View.REFUNDED).contains(view.status())
                ? Math.max(view.paidMinor(), view.totalMinor()) : view.paidMinor();
    }

    private UnbilledBatchReceivable.Batch due(FnbOrderBatch batch) {
        try {
            return unbilled.read(batch);
        } catch (BizException unreadable) {
            return null;
        }
    }

    /** 整桌结帐的批次：一批可以拆到几桌，一张结帐单也可以收几天的批次，按各批应收分摊。 */
    private void tableBills(Reading r, List<String> batchNos) {
        var settled = new TreeSet<String>();
        var bills = new TreeSet<String>();
        var orphans = new TreeSet<String>();
        for (int from = 0; from < batchNos.size(); from += IndustryBatchCollectionPort.MAX_BATCHES) {
            var part = batchNos.subList(from, Math.min(batchNos.size(), from + IndustryBatchCollectionPort.MAX_BATCHES));
            for (var batch : collections.collections(r.entity, r.store, part))
                for (var share : batch.shares()) {
                    if (share.status() == Status.OPEN) orphans.add(share.checkNo());
                    if (share.storeOrderNo() == null) continue;
                    bills.add(share.storeOrderNo());
                    if (share.status() == Status.SETTLED) settled.add(share.storeOrderNo());
                }
        }
        // 帐单已经关了，却查不到谁收的
        for (var check : checks(r, orphans))
            if (!CheckSettlementState.live(check.getStatus()))
                r.issue("PAY_UNKNOWN", check.getCheckNo(), "PAYMENT_UNCONFIRMED", "TABLE", check.getBusinessDate(), null,
                        check.getCheckNo(), null, null);
        var views = views(r, bills);
        var mine = new HashSet<>(batchNos);
        var scopes = tableItems(r, bills);
        for (String bill : bills) {
            var view = views.get(bill);
            var items = scopes.getOrDefault(bill, List.of());
            if (settled.contains(bill) && (view == null || View.AWAITING_PAYMENT.equals(view.status())
                    || View.CANCELLED.equals(view.status())))
                r.issue("PAY_UNKNOWN", bill, "PAYMENT_UNCONFIRMED", "ORDER", r.date, null,
                        items.isEmpty() ? null : items.getFirst().getCheckNo(), null, null);
            if (view == null) continue;
            r.money(view.currency(), share(paid(view), items, mine), share(view.refundedMinor(), items, mine));
        }
    }

    /** 这几批在一张结帐单里分到的那份：先乘后除、累计取整，各天加起来正好等于整张。 */
    static long share(long total, List<FnbSettlementItem> items, Set<String> mine) {
        long listed = items.stream().mapToLong(FnbSettlementItem::getDueAmount).reduce(0, Math::addExact);
        if (listed == 0) return 0;
        long seen = 0, given = 0, result = 0;
        for (var item : items) {
            seen = Math.addExact(seen, item.getDueAmount());
            long upTo = BigDecimal.valueOf(total).multiply(BigDecimal.valueOf(seen))
                    .divide(BigDecimal.valueOf(listed), 0, RoundingMode.DOWN).longValueExact();
            if (mine.contains(batchOf(item)))
                result += upTo - given;
            given = upTo;
        }
        return result;
    }

    /** 这天和更早还开着的帐单：没放台的要拦，放了台的列为未收。 */
    private void openChecks(Reading r, String actor) {
        for (var check : checks.selectList(Wrappers.<FnbCheck>lambdaQuery()
                .eq(FnbCheck::getTenantNo, MAIN)
                .eq(FnbCheck::getEntityNo, r.entity)
                .eq(FnbCheck::getStoreNo, r.store)
                .le(FnbCheck::getBusinessDate, r.date)
                .in(FnbCheck::getStatus, CheckSettlementState.OPEN, CheckSettlementState.SETTLING)
                .orderByAsc(FnbCheck::getId))) {
            String no = check.getCheckNo();
            if (CheckSettlementState.SETTLING.equals(check.getStatus())) {
                r.issue("PAY_UNKNOWN", no, "TABLE_SETTLING", "TABLE", check.getBusinessDate(), null, no, null, null);
            } else if (!"RELEASED".equals(check.getServiceState())) {
                r.issue("AR", no, "TABLE_OPEN", "TABLE", check.getBusinessDate(), null, no, null, null);
            } else {
                DiningPostpayCheckout.Outstanding owed = null;
                try {
                    owed = postpay.outstanding(r.entity, r.store, actor, no);
                } catch (BizException unclear) {
                    // 退菜没批完、批次没落定都会另外列出来；这里只是说不出还欠多少
                }
                // 附加费算不出来，也是说不出还欠多少
                if (owed != null && owed.feesUnknown()) owed = null;
                if (owed != null && owed.owedMinor() == 0) continue;
                r.unpaid(no, "RELEASED_UNPAID", "TABLE", check.getBusinessDate(), null, no, null,
                        owed == null ? null : owed.owedMinor(), owed == null ? null : owed.currency());
            }
        }
    }

    /**
     * 上次日结列为未收的，现在怎样了：外带还没收的再列一次（没放台、放了台的桌在 {@link #openChecks} 已经列了）；
     * 收回来的单独列在收到钱的那天，不并进实收。关帐时还没落定、留到后面才成单的，也走这里。
     */
    private void earlierUnpaid(Reading r, String actor, List<FnbOrderBatch> dayBatches, List<LocalDateTime> bounds) {
        var last = days.selectOne(Wrappers.<FnbBusinessDay>lambdaQuery()
                .eq(FnbBusinessDay::getEntityNo, r.entity)
                .eq(FnbBusinessDay::getStoreNo, r.store)
                .lt(FnbBusinessDay::getBusinessDate, r.date)
                .like(FnbBusinessDay::getCurrentCloseRefs, '"' + r.currency + '"')
                .orderByDesc(FnbBusinessDay::getBusinessDate)
                .last("LIMIT 1"));
        if (last == null) return;
        var run = signedRun(r, json.readTree(last.getCurrentCloseRefs()).path(r.currency).asString());
        if (run == null) return;
        var carried = carriedOrders(r);
        var due = new TreeMap<String, Issue>();
        carried.forEach((ref, order) -> due.put(ref, order.issue()));
        uncollectedAtClose(r, run).forEach(i -> due.put(i.sourceRef(), i));
        var listed = due.values();
        var tableNos = listed.stream().filter(i -> "RELEASED_UNPAID".equals(i.reason())).map(Issue::sourceRef).toList();
        var settled = in(tableNos, part -> settlements.selectList(Wrappers.<FnbSettlement>lambdaQuery()
                        .eq(FnbSettlement::getTenantNo, MAIN)
                        .eq(FnbSettlement::getEntityNo, r.entity)
                        .in(FnbSettlement::getQuoteRef,
                                part.stream().map(DiningPostpayCheckout.QUOTE_PREFIX::concat).toList())
                        .eq(FnbSettlement::getStatus, "SETTLED")
                        .isNotNull(FnbSettlement::getCoreCashierRef)));
        var bills = settled.stream()
                .collect(Collectors.toMap(s -> s.getQuoteRef().substring(DiningPostpayCheckout.QUOTE_PREFIX.length()),
                        FnbSettlement::getCoreCashierRef, (a, b) -> b));
        var pickups = batches(r, listed.stream().filter(i -> Set.of("PICKUP_UNPAID", "PREPAY_UNPAID").contains(i.reason()))
                .map(Issue::sourceRef).toList());
        var placed = bound(r, pickups.values());
        var states = pickups(r, pickups.values(), coreOrders(r.entity, r.store, actor, placed.values()));
        // 先付的钱收在自己那张门店订单上
        var own = placed.values().stream().filter(b -> prepaid(pickups.get(b.getBatchNo())))
                .collect(Collectors.toMap(FnbCoreOrderBinding::getBatchNo, FnbCoreOrderBinding::getStoreOrderNo));
        var views = views(r, Stream.concat(bills.values().stream(), own.values().stream()).toList());
        var items = tableItems(r, bills.values());
        var today = dayBatches.stream().map(FnbOrderBatch::getBatchNo).collect(Collectors.toSet());
        var paidAt = paidAt(r, tableNos, settled, pickups.keySet());
        // 先付的付清才受理，受理时刻就当收到钱的时刻
        pickups.values().stream().filter(b -> prepaid(b) && b.getAcceptedAt() != null)
                .forEach(b -> paidAt.put(b.getBatchNo(), b.getAcceptedAt()));
        var open = openEnds(r, listed, bounds);
        for (var issue : listed) {
            String order = bills.get(issue.sourceRef());
            var state = states.get(issue.sourceRef());
            var view = state != null ? pickup(r, state)
                    : views.get(order != null ? order : own.getOrDefault(issue.sourceRef(), ""));
            var batch = pickups.get(issue.sourceRef());
            // 先付还没付的，由结转那条继续列
            if (state == null && batch != null && !prepaid(batch) && PLACED.contains(batch.getStatus()))
                notAccepted(r, batch);
            if (view != null && Set.of(View.PAID, View.REFUNDED).contains(view.status())) {
                if (!r.currency.equals(view.currency())) continue;
                var at = paidAt.get(issue.sourceRef());
                if (at != null && bounds != null && !at.isBefore(bounds.getLast())) {
                    // 这天结束时还没收到；留在这天的快照里，收到的那天才找得到它
                    r.unpaid(issue.sourceRef(), issue.reason(), issue.handleAt(), issue.businessDate(),
                            issue.batchNo(), issue.checkNo(), issue.tableNo(),
                            issue.amountMinor() != null ? issue.amountMinor() : Long.valueOf(view.totalMinor()),
                            r.currency);
                    continue;
                }
                // 说不出时间的结转单算在留到的那天，不算在它之前的日子
                var target = at == null ? carried.get(issue.sourceRef()) : null;
                if (target != null && !target.signed() && r.date.isBefore(target.to())) continue;
                // 收到钱的那天还没关，或者之后有更早的一天没关：由那天列
                if (open.stream().anyMatch(d -> d.date().isAfter(issue.businessDate())
                        && (target == null || !d.date().isBefore(target.to()))
                        && (at == null || at.isBefore(d.endsAt())))) continue;
                // 这桌坐过切日时，这天的那几批已经算在这天的实收里
                long amount = paid(view) - (order == null ? 0 : share(paid(view), items.getOrDefault(order, List.of()), today));
                r.late = Math.addExact(r.late, amount);
                r.lateCollected.put(issue.sourceRef(), new Issue("AR", issue.sourceRef(), "LATE_COLLECTED",
                        issue.handleAt(), issue.businessDate(), issue.batchNo(), issue.checkNo(), issue.tableNo(),
                        issue.tableName(), amount));
            }
        }
    }

    /**
     * 餐饮什么时候知道收清的（UTC）：桌看帐单关闭，外带看已收清的记录，再不行看结帐单最后一次改（大约）。
     * 直接付在原零售订单上的外带没有时刻，不在里面。
     */
    private Map<String, LocalDateTime> paidAt(Reading r, List<String> tableNos, List<FnbSettlement> tableBills,
            Set<String> pickupNos) {
        var result = new HashMap<String, LocalDateTime>();
        var pickupBills = in(pickupNos, part -> settlements.selectList(Wrappers.<FnbSettlement>lambdaQuery()
                .eq(FnbSettlement::getTenantNo, MAIN)
                .eq(FnbSettlement::getEntityNo, r.entity)
                .in(FnbSettlement::getQuoteRef, part.stream().map(DiningPostpayCheckout.BATCH_PREFIX::concat).toList())
                .eq(FnbSettlement::getStatus, "SETTLED")));
        for (var bill : Stream.concat(tableBills.stream(), pickupBills.stream()).toList())
            if (bill.getUpdatedAt() != null)
                // 这一列是本机时区
                result.put(bill.getQuoteRef().substring(bill.getQuoteRef().indexOf(':') + 1), LocalDateTime.ofInstant(
                        bill.getUpdatedAt().atZone(ZoneId.systemDefault()).toInstant(), ZoneOffset.UTC));
        for (var check : checks(r, tableNos))
            if ("CLOSED".equals(check.getStatus()) && check.getClosedAt() != null)
                result.put(check.getCheckNo(), check.getClosedAt());
        for (var row : in(pickupNos, part -> receipts.selectList(Wrappers.<FnbOperationReceipt>lambdaQuery()
                .eq(FnbOperationReceipt::getTenantNo, MAIN)
                .eq(FnbOperationReceipt::getEntityNo, r.entity)
                .eq(FnbOperationReceipt::getStoreNo, r.store)
                .eq(FnbOperationReceipt::getObjectType, PickupReceipts.BATCH)
                .in(FnbOperationReceipt::getObjectNo, part)
                .eq(FnbOperationReceipt::getAction, PickupReceipts.COLLECTED))))
            result.put(row.getObjectNo(), row.getCreatedAt());
        return result;
    }

    private record OpenDay(LocalDate date, LocalDateTime endsAt) { }

    /** 最早那张未收之后、这天之前，这个币种还没关帐的日子和它结束的时刻（UTC）；没开过的也算没关。 */
    private List<OpenDay> openEnds(Reading r, Collection<Issue> listed, List<LocalDateTime> bounds) {
        var first = listed.stream().map(Issue::businessDate).min(Comparator.naturalOrder()).orElse(r.date);
        if (!first.plusDays(1).isBefore(r.date)) return List.of();
        var opened = days.selectList(Wrappers.<FnbBusinessDay>lambdaQuery()
                        .eq(FnbBusinessDay::getEntityNo, r.entity)
                        .eq(FnbBusinessDay::getStoreNo, r.store)
                        .gt(FnbBusinessDay::getBusinessDate, first)
                        .lt(FnbBusinessDay::getBusinessDate, r.date)).stream()
                .collect(Collectors.toMap(FnbBusinessDay::getBusinessDate, Function.identity()));
        var signed = signedAt(r, List.copyOf(opened.keySet()));
        var result = new ArrayList<OpenDay>();
        for (var date = first.plusDays(1); date.isBefore(r.date); date = date.plusDays(1)) {
            var day = opened.get(date);
            if (day != null && ("CLOSED".equals(day.getStatus()) || signed.containsKey(date + r.currency))) continue;
            // 没开过的那天没有起止，按这天的开始往前推
            var end = day != null ? day.getEndsAt() : bounds == null ? LocalDateTime.MAX
                    : bounds.getFirst().minusDays(ChronoUnit.DAYS.between(date, r.date) - 1);
            result.add(new OpenDay(date, end));
        }
        return result;
    }

    /** 这天退出去的一笔；{@code batchNo}、{@code checkNo} 至少有一个 */
    private record Refund(String ref, String handleAt, String storeOrderNo, String batchNo, String checkNo, long amount,
            Instant at) { }

    /**
     * 这天退的、但那张单的营业日在退之前就关了帐的：原来那天不改，算在今天。
     * 还没关的那几天，退款已经在它们自己的合计里，不能再算一次。
     */
    private void lateRefunds(Reading r, Instant from, Instant to) {
        var refunds = new ArrayList<Refund>();
        var own = refundRecords.refundedBetween(r.entity, r.store, from, to);
        var batchOf = in(own.stream().map(ReturnRefundRecords.Refunded::returnNo).toList(), part -> returns.selectList(
                Wrappers.<FnbReturn>lambdaQuery()
                        .eq(FnbReturn::getEntityNo, r.entity)
                        .in(FnbReturn::getReturnNo, part))).stream()
                .collect(Collectors.toMap(FnbReturn::getReturnNo, FnbReturn::getBatchNo));
        for (var one : own)
            refunds.add(new Refund(one.returnNo(), "RETURN", one.storeOrderNo(), batchOf.get(one.returnNo()), null,
                    one.amountMinor(), one.at()));
        // 不经退菜、在订单中心直接退的；还没分清是不是退菜自己那笔的先不算
        for (var row : exceptions.selectList(Wrappers.<FnbOrderException>lambdaQuery()
                .eq(FnbOrderException::getTenantNo, MAIN)
                .eq(FnbOrderException::getEntityNo, r.entity)
                .eq(FnbOrderException::getStoreNo, r.store)
                .eq(FnbOrderException::getKind, OrderExceptionContracts.REFUNDED_ELSEWHERE)
                .ne(FnbOrderException::getStatus, "CHECKING")
                .ge(FnbOrderException::getCreatedAt, LocalDateTime.ofInstant(from, ZoneOffset.UTC))
                .lt(FnbOrderException::getCreatedAt, LocalDateTime.ofInstant(to, ZoneOffset.UTC))
                .orderByAsc(FnbOrderException::getId))) {
            var detail = json.readValue(row.getDetailJson(), OrderExceptionRecords.Detail.class);
            refunds.add(new Refund(row.getExceptionNo(), "ORDER_EXCEPTION", detail.storeOrderNo(), row.getBatchNo(),
                    row.getCheckNo(), detail.refundMinor(), row.getCreatedAt().toInstant(ZoneOffset.UTC)));
        }
        if (refunds.isEmpty()) return;
        var orders = refunds.stream().map(Refund::storeOrderNo).toList();
        var views = views(r, orders.stream().filter(Objects::nonNull).toList());
        // 整桌结帐的一张单可能收了几天的批次，只有关了帐的那几天的份才算到今天
        var items = tableItems(r, orders);
        var involved = Stream.concat(refunds.stream().map(Refund::batchNo),
                items.values().stream().flatMap(List::stream).map(BusinessDayFacts::batchOf)).toList();
        var owners = batches(r, involved);
        var signedAt = signedAt(r, owners.values().stream().map(FnbOrderBatch::getBusinessDate).toList());
        for (var refund : refunds) {
            var view = views.get(refund.storeOrderNo());
            if (view == null) continue;
            var parts = items.getOrDefault(refund.storeOrderNo(), List.of());
            var candidates = parts.isEmpty() ? Stream.ofNullable(refund.batchNo())
                    : parts.stream().map(BusinessDayFacts::batchOf);
            var closed = candidates.map(owners::get).filter(Objects::nonNull)
                    .filter(b -> closedBefore(signedAt.get(b.getBusinessDate() + view.currency()), refund.at()))
                    .toList();
            if (closed.isEmpty()) continue;
            long amount = parts.isEmpty() ? refund.amount() : share(refund.amount(), parts,
                    closed.stream().map(FnbOrderBatch::getBatchNo).collect(Collectors.toSet()));
            if (amount == 0) continue;
            r.money(view.currency(), 0, amount);
            if (!r.currency.equals(view.currency())) continue;
            r.lateRefunds = Math.addExact(r.lateRefunds, amount);
            var shown = closed.stream().filter(b -> b.getBatchNo().equals(refund.batchNo())).findFirst()
                    .orElse(closed.getFirst());
            r.lateRefunded.add(new Issue("REFUND", refund.ref(), "LATE_REFUNDED", refund.handleAt(),
                    shown.getBusinessDate(), refund.batchNo(),
                    refund.checkNo() != null ? refund.checkNo() : shown.getCheckNo(), shown.getTableNo(), null, amount));
        }
    }

    private static boolean closedBefore(LocalDateTime signed, Instant at) {
        return signed != null && signed.toInstant(ZoneOffset.UTC).isBefore(at);
    }

    /** 这几天各币种什么时候签的：日期加币种 → 签核时间（UTC）。没签的不在里面。 */
    private Map<String, LocalDateTime> signedAt(Reading r, List<LocalDate> dates) {
        var result = new HashMap<String, LocalDateTime>();
        var earlier = dates.stream().filter(d -> d != null && !d.equals(r.date)).distinct().toList();
        if (earlier.isEmpty()) return result;
        var dayOf = days.selectList(Wrappers.<FnbBusinessDay>lambdaQuery()
                        .eq(FnbBusinessDay::getEntityNo, r.entity)
                        .eq(FnbBusinessDay::getStoreNo, r.store)
                        .in(FnbBusinessDay::getBusinessDate, earlier)).stream()
                .collect(Collectors.toMap(FnbBusinessDay::getDayNo, FnbBusinessDay::getBusinessDate));
        for (var run : in(dayOf.keySet(), part -> runs.selectList(Wrappers.<FnbCloseRun>lambdaQuery()
                .eq(FnbCloseRun::getEntityNo, r.entity)
                .eq(FnbCloseRun::getStatus, "SIGNED")
                .in(FnbCloseRun::getDayNo, part))))
            result.put(dayOf.get(run.getDayNo()) + run.getCurrency(), run.getSignedAt());
        return result;
    }

    /** 整桌结帐的门店订单各收了哪几批；不是整桌结帐的单不在里面。 */
    private Map<String, List<FnbSettlementItem>> tableItems(Reading r, Collection<String> storeOrderNos) {
        return in(storeOrderNos, part -> settlementItems.selectList(Wrappers.<FnbSettlementItem>lambdaQuery()
                        .eq(FnbSettlementItem::getTenantNo, MAIN)
                        .eq(FnbSettlementItem::getEntityNo, r.entity)
                        .in(FnbSettlementItem::getStoreOrderNo, part)
                        .likeRight(FnbSettlementItem::getScopeKey, DiningPostpayCheckout.QUOTE_PREFIX)
                        .orderByAsc(FnbSettlementItem::getId))).stream()
                .collect(Collectors.groupingBy(FnbSettlementItem::getStoreOrderNo));
    }

    private static String batchOf(FnbSettlementItem item) {
        return item.getScopeKey().substring(item.getScopeKey().lastIndexOf(':') + 1);
    }

    /**
     * 最近签的那天列的未收。日子不一定按顺序签：比它晚签的那几天，早于这天的也要看（不然漏掉），
     * 已经由它们列过补收的不再列（不然重复）。
     */
    private Collection<Issue> uncollectedAtClose(Reading r, FnbCloseRun last) {
        var since = runs.selectList(Wrappers.<FnbCloseRun>lambdaQuery()
                .eq(FnbCloseRun::getEntityNo, r.entity)
                .eq(FnbCloseRun::getCurrency, r.currency)
                .eq(FnbCloseRun::getStatus, "SIGNED")
                .ge(FnbCloseRun::getSignedAt, last.getSignedAt()));
        var dates = in(since.stream().map(FnbCloseRun::getDayNo).toList(),
                part -> days.selectList(Wrappers.<FnbBusinessDay>lambdaQuery()
                        .eq(FnbBusinessDay::getEntityNo, r.entity)
                        .eq(FnbBusinessDay::getStoreNo, r.store)
                        .in(FnbBusinessDay::getDayNo, part))).stream()
                .collect(Collectors.toMap(FnbBusinessDay::getDayNo, FnbBusinessDay::getBusinessDate));
        var listed = new TreeMap<String, Issue>();
        var counted = new TreeSet<String>();
        for (var run : since) {
            var date = dates.get(run.getDayNo());
            if (date == null) continue;
            var report = json.readValue(run.getSourceWatermark(), ReportVO.class);
            if (date.isBefore(r.date)) report.uncollected().forEach(i -> listed.put(i.sourceRef(), i));
            if (!run.getCloseNo().equals(last.getCloseNo()))
                report.lateCollected().forEach(i -> counted.add(i.sourceRef()));
        }
        listed.keySet().removeAll(counted);
        return listed.values();
    }

    /**
     * 关帐时没落定、留到后面才成单的一批。
     *
     * @param to     最后留到哪个营业日
     * @param signed 那天签了没有
     */
    private record CarriedOrder(Issue issue, LocalDate to, boolean signed) { }

    /**
     * 早先几天结转出来、现在已经成单的批次。原来那天签的时候既不算实收也没列未收，要由后面的日子补上。
     * 留到的那天签过以后，还没收的已经列在它的未收里，不用再找；别的日子补收过的也不再列。整桌的看帐单，不在里面。
     */
    private Map<String, CarriedOrder> carriedOrders(Reading r) {
        var rows = carries.selectList(Wrappers.<FnbCloseException>lambdaQuery()
                        .eq(FnbCloseException::getEntityNo, r.entity)
                        .eq(FnbCloseException::getKind, "SYNC")
                        .eq(FnbCloseException::getStatus, "CARRIED")
                        .orderByAsc(FnbCloseException::getExceptionNo)).stream()
                .filter(BusinessDayFacts::approvedCarry).toList();
        var targets = in(rows.stream().map(FnbCloseException::getNextDayNo).toList(),
                part -> days.selectList(Wrappers.<FnbBusinessDay>lambdaQuery()
                        .eq(FnbBusinessDay::getEntityNo, r.entity)
                        .eq(FnbBusinessDay::getStoreNo, r.store)
                        .in(FnbBusinessDay::getDayNo, part))).stream()
                .collect(Collectors.toMap(FnbBusinessDay::getDayNo, Function.identity()));
        var origins = new TreeMap<String, Origin>();
        var latest = new HashMap<String, FnbBusinessDay>();
        for (var row : rows) {
            var to = targets.get(row.getNextDayNo());
            if (to == null || signed(to, r.currency) && r.date.isAfter(to.getBusinessDate())) continue;
            var origin = origin(r, row);
            if (origin == null) continue;
            origins.put(origin.ref(), origin);
            latest.merge(origin.ref(), to, (a, b) -> a.getBusinessDate().isAfter(b.getBusinessDate()) ? a : b);
        }
        var result = new TreeMap<String, CarriedOrder>();
        for (var batch : batches(r, origins.keySet()).values()) {
            String no = batch.getBatchNo();
            if (!PLACED.contains(batch.getStatus()) || paidAtTable(batch) || !batch.getBusinessDate().isBefore(r.date)
                    || countedLate(r, no, origins.get(no).run())) continue;
            var to = latest.get(no);
            result.put(no, new CarriedOrder(new Issue("AR", no, prepaid(batch) ? "PREPAY_UNPAID" : "PICKUP_UNPAID",
                    "ORDER", batch.getBusinessDate(), no, batch.getCheckNo(), batch.getTableNo(), null, null),
                    to.getBusinessDate(), signed(to, r.currency)));
        }
        return result;
    }

    private boolean signed(FnbBusinessDay day, String currency) {
        return day.getCurrentCloseRefs() != null && json.readTree(day.getCurrentCloseRefs()).has(currency);
    }

    private static boolean prepaid(FnbOrderBatch batch) {
        return batch != null && "PREPAY".equals(batch.getPayMode());
    }

    /** 别的日子签的时候已经把这一批列进补收 */
    private boolean countedLate(Reading r, String batchNo, FnbCloseRun from) {
        return runs.selectList(Wrappers.<FnbCloseRun>lambdaQuery()
                        .eq(FnbCloseRun::getEntityNo, r.entity)
                        .eq(FnbCloseRun::getCurrency, r.currency)
                        .eq(FnbCloseRun::getStatus, "SIGNED")
                        .ge(FnbCloseRun::getSignedAt, from.getSignedAt())
                        .like(FnbCloseRun::getSourceWatermark, '"' + batchNo + '"')).stream()
                .map(run -> json.readValue(run.getSourceWatermark(), ReportVO.class))
                .filter(report -> !r.date.equals(report.businessDate()))
                .anyMatch(report -> report.lateCollected().stream().anyMatch(i -> batchNo.equals(i.sourceRef())));
    }

    private record Unpaid(long unpaidMinor, String currency) { }

    /** 这天的帐单、后付外带作废时没收的钱，记在作废那次的操作记录里。 */
    private void writtenOff(Reading r, Map<String, PickupState> pickups) {
        writtenOff(r, "CHECK", "CANCEL", checks.selectList(Wrappers.<FnbCheck>lambdaQuery()
                .eq(FnbCheck::getTenantNo, MAIN)
                .eq(FnbCheck::getEntityNo, r.entity)
                .eq(FnbCheck::getStoreNo, r.store)
                .eq(FnbCheck::getBusinessDate, r.date)
                .eq(FnbCheck::getStatus, "VOIDED")).stream().map(FnbCheck::getCheckNo).toList());
        writtenOff(r, "ORDER_BATCH", PickupReceipts.CANCEL, pickups.values().stream()
                .filter(p -> p.due() != null && p.due().writtenOff() && !p.due().collected())
                .map(p -> p.batch().getBatchNo()).toList());
    }

    private void writtenOff(Reading r, String objectType, String cancel, List<String> numbers) {
        for (var action : in(numbers, part -> receipts.selectList(Wrappers.<FnbOperationReceipt>lambdaQuery()
                .eq(FnbOperationReceipt::getTenantNo, MAIN)
                .eq(FnbOperationReceipt::getEntityNo, r.entity)
                .eq(FnbOperationReceipt::getObjectType, objectType)
                .in(FnbOperationReceipt::getObjectNo, part)
                .eq(FnbOperationReceipt::getAction, cancel)
                .isNotNull(FnbOperationReceipt::getResultJson)))) {
            var unpaid = json.readValue(action.getResultJson(), Unpaid.class);
            if (unpaid.unpaidMinor() == 0) continue;
            r.currencies.add(unpaid.currency());
            if (r.currency.equals(unpaid.currency())) r.writtenOff = Math.addExact(r.writtenOff, unpaid.unpaidMinor());
        }
    }

    /** 没定案、钱没退成的退菜，早先几天的也拦。返回这天的批次所有的退菜。 */
    private List<FnbReturn> returns(Reading r, List<FnbOrderBatch> dayBatches) {
        var open = returns.selectList(Wrappers.<FnbReturn>lambdaQuery()
                .eq(FnbReturn::getTenantNo, MAIN)
                .eq(FnbReturn::getEntityNo, r.entity)
                .eq(FnbReturn::getStoreNo, r.store)
                .and(q -> q.notIn(FnbReturn::getStatus, RETURN_DONE)
                        .or(x -> x.in(FnbReturn::getStatus, "APPROVED", "CLOSED")
                                .in(FnbReturn::getFinancialStatus, REFUND_OPEN)))
                .orderByAsc(FnbReturn::getId));
        var owners = batches(r, open.stream().map(FnbReturn::getBatchNo).toList());
        for (var row : open) {
            var batch = owners.get(row.getBatchNo());
            if (batch == null || batch.getBusinessDate().isAfter(r.date)) continue;
            boolean asking = FnbReturn.BUSINESS_REQUESTED.equals(row.getStatus());
            r.issue("REFUND", row.getReturnNo(), asking ? "RETURN_PENDING" : "REFUND_UNFINISHED", "RETURN",
                    batch.getBusinessDate(), batch.getBatchNo(), batch.getCheckNo(), batch.getTableNo(), null);
        }
        return in(dayBatches.stream().map(FnbOrderBatch::getBatchNo).toList(), part -> returns.selectList(
                Wrappers.<FnbReturn>lambdaQuery()
                        .eq(FnbReturn::getTenantNo, MAIN)
                        .eq(FnbReturn::getEntityNo, r.entity)
                        .in(FnbReturn::getBatchNo, part)
                        .orderByAsc(FnbReturn::getId)));
    }

    /** 待处理与还在核对的点单异常，早先几天的也拦。 */
    private void orderExceptions(Reading r) {
        var open = exceptions.selectList(Wrappers.<FnbOrderException>lambdaQuery()
                .eq(FnbOrderException::getTenantNo, MAIN)
                .eq(FnbOrderException::getEntityNo, r.entity)
                .eq(FnbOrderException::getStoreNo, r.store)
                .in(FnbOrderException::getStatus, "CHECKING", "OPEN")
                .orderByAsc(FnbOrderException::getId));
        var ofBatch = batches(r, open.stream().map(FnbOrderException::getBatchNo).toList());
        var ofCheck = checks(r, open.stream().map(FnbOrderException::getCheckNo).toList()).stream()
                .collect(Collectors.toMap(FnbCheck::getCheckNo, FnbCheck::getBusinessDate));
        for (var row : open) {
            var batch = ofBatch.get(row.getBatchNo());
            var date = batch != null ? batch.getBusinessDate() : ofCheck.get(row.getCheckNo());
            if (date != null && date.isAfter(r.date)) continue;
            r.issue("ORDER_EXCEPTION", row.getExceptionNo(), "CHECKING".equals(row.getStatus()) ? "REFUND_CHECKING"
                    : row.getKind(), "ORDER_EXCEPTION", date, row.getBatchNo(), row.getCheckNo(), row.getTableNo(), null);
        }
    }

    /** 这天开始的营运事项、宴席预订、交接里还没办完的：编号 → 哪一种。 */
    private Map<String, String> followUps(String entity, String store, FnbBusinessDay day) {
        var result = new TreeMap<String, String>();
        for (var row : operations.closeOperationCases(entity, store, day.getStartsAt(), day.getEndsAt()))
            if (!"RESOLVED".equals(row.text("status"))) result.put(row.text("case_no"), "OPERATION_CASE");
        for (var row : operations.closeServiceForms(entity, store, day.getStartsAt(), day.getEndsAt()))
            if (Set.of("ACTIVE", "CANCELLING", "BOOKED").contains(row.text("status")))
                result.put(row.text("form_no"), "SERVICE_FORM");
        for (var row : industryOperations.closePendingHandovers(entity, store, day.getStartsAt(), day.getEndsAt()))
            if ("PROPOSED".equals(row.text("status"))) result.put(row.text("handover_no"), "HANDOVER");
        return result;
    }

    /** 前几天结转过来的：原来那件事办完了就不再列。 */
    private void incoming(Reading r, String actor, FnbBusinessDay day) {
        for (var row : carries.selectList(Wrappers.<FnbCloseException>lambdaQuery()
                .eq(FnbCloseException::getEntityNo, r.entity)
                .eq(FnbCloseException::getNextDayNo, day.getDayNo())
                .eq(FnbCloseException::getStatus, "CARRIED")
                .orderByAsc(FnbCloseException::getExceptionNo))) {
            if (!approvedCarry(row)) continue;
            var origin = origin(r, row);
            if (origin != null && unresolved(r, actor, origin.ref(), origin.run().getDayNo()))
                r.issue("SYNC", row.getExceptionNo(), "CARRIED", "ORDER", r.date, null, null, null, null);
        }
    }

    /** 最早那一件的编号，和它那天签的日结 */
    private record Origin(String ref, FnbCloseRun run) { }

    /** 结转过不止一次的，一路找回最早那一件；这条或最早那天的日结没签就是空。 */
    private Origin origin(Reading r, FnbCloseException row) {
        if (signedRun(r, row.getCloseNo()) == null) return null;
        var origin = row;
        for (var earlier = carry(r, origin.getSourceRef()); earlier != null; earlier = carry(r, origin.getSourceRef()))
            origin = earlier;
        var from = signedRun(r, origin.getCloseNo());
        return from == null ? null : new Origin(origin.getSourceRef(), from);
    }

    private FnbCloseRun signedRun(Reading r, String closeNo) {
        return runs.selectOne(Wrappers.<FnbCloseRun>lambdaQuery()
                .eq(FnbCloseRun::getEntityNo, r.entity)
                .eq(FnbCloseRun::getCloseNo, closeNo)
                .eq(FnbCloseRun::getCurrency, r.currency)
                .eq(FnbCloseRun::getStatus, "SIGNED"));
    }

    private FnbCloseException carry(Reading r, String exceptionNo) {
        return carries.selectOne(Wrappers.<FnbCloseException>lambdaQuery()
                .eq(FnbCloseException::getEntityNo, r.entity)
                .eq(FnbCloseException::getExceptionNo, exceptionNo));
    }

    private boolean unresolved(Reading r, String actor, String ref, String dayNo) {
        var batch = batches(r, List.of(ref)).get(ref);
        if (batch != null && (!pending(List.of(batch)).isEmpty() || awaitingPrepay(r, actor, batch))) return true;
        var day = days.selectOne(Wrappers.<FnbBusinessDay>lambdaQuery()
                .eq(FnbBusinessDay::getEntityNo, r.entity)
                .eq(FnbBusinessDay::getStoreNo, r.store)
                .eq(FnbBusinessDay::getDayNo, dayNo));
        return day != null && followUps(r.entity, r.store, day).containsKey(ref);
    }

    /** 先付的建成单了，还没付或说不出付了没有 */
    private boolean awaitingPrepay(Reading r, String actor, FnbOrderBatch batch) {
        if (!prepaid(batch) || !"BOUND".equals(batch.getStatus())) return false;
        var bound = bound(r, List.of(batch));
        var view = views(r, bound.values().stream().map(FnbCoreOrderBinding::getStoreOrderNo).toList()).values()
                .stream().findFirst().orElse(null);
        if (view != null) return View.AWAITING_PAYMENT.equals(view.status());
        var source = coreOrders(r.entity, r.store, actor, bound.values()).get(batch.getBatchNo());
        return source == null || !"PAID".equals(source.status());
    }

    private ReportVO report(Reading r, List<FnbOrderBatch> dayBatches, List<FnbReturn> dayReturns,
            Map<String, FnbCoreOrderBinding> bound, Map<String, IndustryOrderPort.Result> core) {
        var units = new HashMap<String, String>();
        var quantities = new TreeMap<String, BigDecimal>();
        var placed = dayBatches.stream().filter(b -> PLACED.contains(b.getStatus())).map(FnbOrderBatch::getBatchNo)
                .collect(Collectors.toSet());
        var batchNos = dayBatches.stream().map(FnbOrderBatch::getBatchNo).toList();
        for (var line : in(batchNos, part -> lines.selectList(Wrappers.<FnbOrderLine>lambdaQuery()
                .eq(FnbOrderLine::getEntityNo, r.entity).in(FnbOrderLine::getBatchNo, part)))) {
            String unit = Objects.requireNonNullElse(line.getUnit(), "UNKNOWN");
            units.put(line.getFoodLineNo(), unit);
            if (placed.contains(line.getBatchNo())) quantities.merge(unit, line.getQty(), BigDecimal::add);
        }
        var attempts = attempts(r, bound.values(), dayBatches);
        var receivables = new ArrayList<OrderReceivable>();
        long effective = 0, adjusted = 0;
        for (var source : core.entrySet()) {
            var row = receivable(source.getKey(), source.getValue());
            receivables.add(row);
            r.currencies.add(row.currency());
            if (!r.currency.equals(row.currency())) continue;
            effective = Math.addExact(effective, row.effectiveMinor());
            adjusted = Math.addExact(adjusted, row.adjustmentMinor());
        }
        var issues = named(r, r.issues.values());
        var uncollected = named(r, r.uncollected.values());
        boolean moneyKnown = uncollected.isEmpty()
                && issues.stream().noneMatch(i -> Set.of("AR", "PAY_UNKNOWN").contains(i.kind()));
        boolean refundsKnown = issues.stream().noneMatch(i -> "REFUND".equals(i.kind()));
        var report = new ReportVO(r.date, r.currency, dayBatches.size(), quantities, served(r, batchNos, units),
                "ORIGINAL_ORDER_BUSINESS_DATE", attempts.size(),
                attempts.stream().map(FnbSettlement::getDueAmount).filter(Objects::nonNull).reduce(0L, Math::addExact),
                dayReturns.size(), "QUANTITY_ONLY",
                dayBatches.isEmpty() && moneyKnown ? "EMPTY" : moneyKnown ? "COMPLETE" : "UNKNOWN",
                dayReturns.isEmpty() && r.lateRefunded.isEmpty() && refundsKnown ? "EMPTY"
                        : refundsKnown ? "COMPLETE" : "UNKNOWN",
                issues, "", receivables.isEmpty() ? null : receivables, receivables.isEmpty() ? null : effective,
                receivables.isEmpty() ? null : adjusted,
                new Money(r.collected, r.refunded, Math.subtractExact(r.collected, r.refunded), r.owed, r.writtenOff,
                        r.late, r.lateRefunds),
                uncollected, List.copyOf(r.lateCollected.values()), named(r, r.lateRefunded),
                List.copyOf(r.currencies), gifts(r), null);
        return withHash(report, FoodCommandFingerprint.hash(
                json.writeValueAsString(report),
                json.writeValueAsString(dayBatches.stream().map(b -> b.getBatchNo() + ":" + b.getStatus()).toList()),
                json.writeValueAsString(dayReturns.stream().map(x -> x.getReturnNo() + ":" + x.getStatus() + ":"
                        + x.getFinancialStatus()).toList())));
    }

    /** 这天赠掉的，按份现在还剩的算；没赠过回空 */
    private Gifts gifts(Reading r) {
        if (gifts == null) return null;
        var given = gifts.selectList(Wrappers.<FnbLineGift>lambdaQuery()
                .eq(FnbLineGift::getEntityNo, r.entity).eq(FnbLineGift::getStoreNo, r.store)
                .eq(FnbLineGift::getBusinessDate, r.date).eq(FnbLineGift::getStatus, FnbLineGift.ACTIVE)
                .eq(FnbLineGift::getCurrency, r.currency));
        var kept = in(given.stream().map(FnbLineGift::getBatchNo).distinct().toList(),
                part -> portions.load(r.entity, part).all()).stream()
                .filter(p -> p.gifted() && p.kept().signum() > 0 && r.currency.equals(p.currency())).toList();
        return kept.isEmpty() ? null
                : new Gifts(kept.size(), kept.stream().mapToLong(LinePortions.Portion::keptMinor).sum());
    }

    private static ReportVO withHash(ReportVO v, String hash) {
        return new ReportVO(v.businessDate(), v.currency(), v.batchCount(), v.quantitiesByUnit(),
                v.originalOrderServiceQuantitiesByActionUnit(), v.returnAndServiceScope(), v.settlementAttemptCount(),
                v.requestedDueMinor(), v.returnCount(), v.salesCompleteness(), v.settlementCompleteness(),
                v.refundCompleteness(), v.issues(), hash, v.originalOrderReceivables(), v.effectiveReceivableMinor(),
                v.receivableAdjustmentMinor(), v.money(), v.uncollected(), v.lateCollected(),
                v.lateRefunded(), v.currencies(), v.gifts(), v.closing());
    }

    /** 厨房各动作的数量；组件的单位不一定是菜的售卖单位，不混进来。 */
    private Map<String, BigDecimal> served(Reading r, List<String> batchNos, Map<String, String> units) {
        var ticketNos = in(batchNos, part -> tickets.selectList(Wrappers.<FnbKitchenTicket>lambdaQuery()
                .eq(FnbKitchenTicket::getEntityNo, r.entity).in(FnbKitchenTicket::getBatchNo, part))).stream()
                .map(FnbKitchenTicket::getTicketNo).toList();
        var unitOfTask = new HashMap<String, String>();
        for (var task : in(ticketNos, part -> tasks.selectList(Wrappers.<FnbKitchenTask>lambdaQuery()
                .eq(FnbKitchenTask::getEntityNo, r.entity).in(FnbKitchenTask::getTicketNo, part)
                .isNull(FnbKitchenTask::getComponentNo))))
            unitOfTask.put(task.getTaskNo(), units.getOrDefault(task.getFoodLineNo(), "UNKNOWN"));
        var result = new TreeMap<String, BigDecimal>();
        for (var event : in(unitOfTask.keySet(), part -> events.selectList(Wrappers.<FnbKitchenEvent>lambdaQuery()
                .eq(FnbKitchenEvent::getEntityNo, r.entity).in(FnbKitchenEvent::getTaskNo, part))))
            if (event.getQty() != null)
                result.merge(event.getAction() + ":" + unitOfTask.get(event.getTaskNo()), event.getQty(), BigDecimal::add);
        return result;
    }

    /** 这天的批次开过的结帐单，取消的也算。 */
    private List<FnbSettlement> attempts(Reading r, Collection<FnbCoreOrderBinding> bound, List<FnbOrderBatch> dayBatches) {
        var numbers = in(bound.stream().map(FnbCoreOrderBinding::getPaymentRootNo).toList(), part ->
                settlementItems.selectList(Wrappers.<FnbSettlementItem>lambdaQuery()
                        .eq(FnbSettlementItem::getEntityNo, r.entity)
                        .in(FnbSettlementItem::getPaymentRootNo, part))).stream()
                .map(FnbSettlementItem::getSettlementNo).collect(Collectors.toCollection(TreeSet::new));
        var byNo = new TreeMap<String, FnbSettlement>();
        in(numbers, part -> settlements.selectList(Wrappers.<FnbSettlement>lambdaQuery()
                .eq(FnbSettlement::getEntityNo, r.entity)
                .eq(FnbSettlement::getStoreNo, r.store)
                .eq(FnbSettlement::getCurrency, r.currency)
                .in(FnbSettlement::getSettlementNo, part))).forEach(s -> byNo.put(s.getSettlementNo(), s));
        in(dayBatches.stream().map(b -> b.getCheckNo() == null
                        ? DiningPostpayCheckout.BATCH_PREFIX + b.getBatchNo()
                        : DiningPostpayCheckout.QUOTE_PREFIX + b.getCheckNo()).distinct().toList(), part -> settlements.selectList(
                Wrappers.<FnbSettlement>lambdaQuery()
                        .eq(FnbSettlement::getEntityNo, r.entity)
                        .eq(FnbSettlement::getStoreNo, r.store)
                        .eq(FnbSettlement::getCurrency, r.currency)
                        .in(FnbSettlement::getQuoteRef, part))).forEach(s -> byNo.put(s.getSettlementNo(), s));
        return List.copyOf(byNo.values());
    }

    private Map<String, IndustryOrderPort.Result> coreOrders(String entity, String store, String actor,
            Collection<FnbCoreOrderBinding> bound) {
        var result = new TreeMap<String, IndustryOrderPort.Result>();
        if (bound.isEmpty()) return result;
        var owner = coreOrders.get();
        if (owner == null) throw BizException.of(ErrorCode.PRICING_OWNER_UNSUPPORTED);
        for (var reference : bound) {
            var actual = owner.getForStore(new Scope(MAIN, entity, store), actor, reference.getPaymentRootNo());
            if (actual == null
                    || !reference.getPaymentRootNo().equals(actual.orderNo())
                    || !reference.getStoreOrderNo().equals(actual.subOrderNo())
                    || actual.payAmountMinor() == null) throw BizException.of(ErrorCode.CONFLICT);
            result.put(reference.getBatchNo(), actual);
        }
        return result;
    }

    private static OrderReceivable receivable(String batchNo, IndustryOrderPort.Result actual) {
        return new OrderReceivable(batchNo, actual.orderNo(), actual.subOrderNo(), actual.currency(),
                actual.payAmountMinor(), actual.actualReceivableMinor(),
                Objects.requireNonNullElse(actual.receivableAdjustmentMinor(), 0L), actual.amendmentSourceHash(),
                PricingSnapshotHash.of(actual));
    }

    private Map<String, View> views(Reading r, Collection<String> storeOrderNos) {
        if (storeOrderNos.isEmpty()) return Map.of();
        var port = storeOrders.get();
        if (port == null) throw BizException.of(ErrorCode.PRICING_OWNER_UNSUPPORTED);
        return port.list(storeOrderNos.stream().distinct()
                        .map(no -> new IndustryStoreOrderPort.Ref(r.entity, r.store, no)).toList()).stream()
                .collect(Collectors.toMap(View::storeOrderNo, Function.identity()));
    }

    private Map<String, FnbOrderBatch> batches(Reading r, Collection<String> numbers) {
        return in(numbers, part -> batches.selectList(Wrappers.<FnbOrderBatch>lambdaQuery()
                .eq(FnbOrderBatch::getTenantNo, MAIN)
                .eq(FnbOrderBatch::getEntityNo, r.entity)
                .eq(FnbOrderBatch::getStoreNo, r.store)
                .in(FnbOrderBatch::getBatchNo, part))).stream()
                .collect(Collectors.toMap(FnbOrderBatch::getBatchNo, Function.identity()));
    }

    private List<FnbCheck> checks(Reading r, Collection<String> numbers) {
        return in(numbers, part -> checks.selectList(Wrappers.<FnbCheck>lambdaQuery()
                .eq(FnbCheck::getTenantNo, MAIN)
                .eq(FnbCheck::getEntityNo, r.entity)
                .eq(FnbCheck::getStoreNo, r.store)
                .in(FnbCheck::getCheckNo, part)));
    }

    /** 补上桌号桌名（放了台的取最后坐过的那张），再按种类、单号排好。 */
    private List<Issue> named(Reading r, Collection<Issue> rows) {
        var tableOf = new HashMap<String, String>();
        in(rows.stream().filter(i -> i.tableNo() == null).map(Issue::checkNo).toList(), part -> occupancies.selectList(
                Wrappers.<FnbTableOccupancy>lambdaQuery()
                        .eq(FnbTableOccupancy::getEntityNo, r.entity)
                        .in(FnbTableOccupancy::getCheckNo, part)
                        .orderByAsc(FnbTableOccupancy::getId)))
                .forEach(o -> tableOf.put(o.getCheckNo(), o.getTableNo()));
        Function<Issue, String> table = i -> i.tableNo() != null ? i.tableNo() : tableOf.get(i.checkNo());
        var names = in(rows.stream().map(table).toList(), part -> tables.selectList(Wrappers.<FnbTable>lambdaQuery()
                        .eq(FnbTable::getEntityNo, r.entity).in(FnbTable::getTableNo, part))).stream()
                .collect(Collectors.toMap(FnbTable::getTableNo,
                        t -> t.getCode() != null ? t.getCode() : Objects.requireNonNullElse(t.getName(), t.getTableNo())));
        return rows.stream().map(i -> new Issue(i.kind(), i.sourceRef(), i.reason(), i.handleAt(), i.businessDate(),
                        i.batchNo(), i.checkNo(), table.apply(i), names.get(table.apply(i)), i.amountMinor()))
                .sorted(Comparator.comparing(Issue::kind).thenComparing(Issue::sourceRef)).toList();
    }

    /** 分段查，去掉空的和重复的；一个都没有就不查。 */
    private static <T> List<T> in(Collection<String> keys, Function<List<String>, List<T>> query) {
        var wanted = keys.stream().filter(Objects::nonNull).distinct().toList();
        var result = new ArrayList<T>();
        for (int from = 0; from < wanted.size(); from += CHUNK)
            result.addAll(query.apply(wanted.subList(from, Math.min(wanted.size(), from + CHUNK))));
        return result;
    }
}
