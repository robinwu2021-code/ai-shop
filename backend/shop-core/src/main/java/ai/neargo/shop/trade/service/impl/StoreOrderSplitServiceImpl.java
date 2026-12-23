package ai.neargo.shop.trade.service.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.CashSteps;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.common.pricing.PricingSnapshotHash;
import ai.neargo.shop.spi.pay.PaidCollectionPort.PaidCollection;
import ai.neargo.shop.store.entity.OrdSplitPlan;
import ai.neargo.shop.store.entity.OrdSplitShare;
import ai.neargo.shop.store.entity.OrdTerminalPayment;
import ai.neargo.shop.store.mapper.PaymentMappers.SplitPlanMapper;
import ai.neargo.shop.store.mapper.PaymentMappers.SplitShareMapper;
import ai.neargo.shop.store.mapper.PaymentMappers.TerminalPaymentMapper;
import ai.neargo.shop.trade.entity.OrdItem;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.mapper.OfflinePaymentMapper;
import ai.neargo.shop.trade.mapper.TradeMappers.OrderItemMapper;
import ai.neargo.shop.trade.mapper.TradeMappers.SubOrderMapper;
import ai.neargo.shop.trade.order.machine.collection.CollectionAttemptStatus;
import ai.neargo.shop.trade.order.refund.policy.LineShares;
import ai.neargo.shop.trade.service.CollectionEntry;
import ai.neargo.shop.trade.service.StoreOrderSettlementService;
import ai.neargo.shop.trade.service.StoreOrderSplitService;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import tools.jackson.databind.ObjectMapper;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;

/** 门店订单分帐（餐饮点餐 M9 步骤 6）。写方案与份额前锁门店订单行，与收款、取消订单排队。 */
@Service
public class StoreOrderSplitServiceImpl implements StoreOrderSplitService {
    static final String TENANT = "MAIN";
    static final String CONFIRMED = "CONFIRMED";
    static final String CANCELLED = "CANCELLED";
    static final String UNPAID = "UNPAID";
    static final String PARTIAL = "PARTIAL";
    static final String PAID = "PAID";

    private final SubOrderMapper subOrders;
    private final SplitPlanMapper plans;
    private final SplitShareMapper shares;
    private final StoreOrderSettlementService settlements;
    private final OfflinePaymentMapper payments;
    private final TerminalPaymentMapper attempts;
    private final OrderItemMapper items;
    private final TransactionTemplate writes;
    private final ObjectMapper json;
    private final CashSteps cashSteps;

    public StoreOrderSplitServiceImpl(SubOrderMapper subOrders, SplitPlanMapper plans, SplitShareMapper shares,
            StoreOrderSettlementService settlements, OfflinePaymentMapper payments,
            TerminalPaymentMapper attempts, OrderItemMapper items, ObjectMapper json, CashSteps cashSteps,
            @Qualifier(ModuleDataSources.TRADE_TX_MANAGER) PlatformTransactionManager manager) {
        this.subOrders = subOrders;
        this.plans = plans;
        this.shares = shares;
        this.settlements = settlements;
        this.payments = payments;
        this.attempts = attempts;
        this.items = items;
        this.cashSteps = cashSteps;
        this.json = json;
        this.writes = new TransactionTemplate(manager);
        this.writes.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    @Override
    public PlanView create(Scope scope, CreateCmd cmd) {
        require(scope);
        if (cmd == null || blank(cmd.storeOrderNo()) || blank(cmd.reason()) || cmd.reason().length() > 255)
            throw bad();
        return unscoped(() -> writes.execute(tx -> {
            var sub = lock(scope, cmd.storeOrderNo());
            long remaining = sub.getPayAmount() - settlements.paidMinor(sub.getEntityNo(), sub.getStoreNo(),
                    sub.getStoreOrderNo(), sub.getCurrency());
            if (remaining <= 0) throw invalid();
            var existing = confirmed(sub.getStoreOrderNo());
            boolean byLine = BY_LINE.equals(cmd.mode());
            // 重送时份额可能已收过，按当时参与分的金额重算，才认得出是同一分法
            var dues = SplitDivision.divide(cmd, existing != null ? existing.getEffectiveAmountMinor() : remaining,
                    cashSteps.of(sub.getCurrency()), byLine ? linesOf(sub) : List.of());
            Object definition = byLine ? Map.of("mode", cmd.mode(), "dues", dues, "shares", cmd.shares(),
                    "proratedLineNos", cmd.proratedLineNos()) : Map.of("mode", cmd.mode(), "dues", dues);
            String planHash = PricingSnapshotHash.of(byLine
                    ? List.of("STORE_ORDER_SPLIT_V1", sub.getStoreOrderNo(), dues, cmd.shares(), cmd.proratedLineNos())
                    : List.of("STORE_ORDER_SPLIT_V1", sub.getStoreOrderNo(), dues));
            if (existing != null) {
                if (planHash.equals(existing.getPlanHash())) return view(existing);
                throw BizException.of(ErrorCode.CONFLICT);
            }
            requireNotCollecting(sub.getStoreOrderNo());
            var plan = new OrdSplitPlan();
            plan.setTenantNo(TENANT);
            plan.setEntityNo(sub.getEntityNo());
            plan.setStoreNo(sub.getStoreNo());
            plan.setStoreOrderNo(sub.getStoreOrderNo());
            plan.setPlanNo(BizKey.next("SPL"));
            plan.setStatus(CONFIRMED);
            plan.setMode(cmd.mode());
            plan.setCurrency(sub.getCurrency());
            plan.setOriginalAmountMinor(sub.getPayAmount());
            plan.setEffectiveAmountMinor(remaining);
            var source = Map.of("storeOrderNo", sub.getStoreOrderNo(), "payAmountMinor", sub.getPayAmount(),
                    "remainingMinor", remaining, "currency", sub.getCurrency());
            plan.setSourceSnapshot(json.writeValueAsString(source));
            plan.setSourceHash(PricingSnapshotHash.of(source));
            plan.setDivisionSnapshot(json.writeValueAsString(dues));
            plan.setDefinitionSnapshot(json.writeValueAsString(definition));
            plan.setPlanHash(planHash);
            plan.setReason(cmd.reason());
            plan.setConfirmedBy(scope.operatorNo());
            plan.setCreatedBy(scope.operatorNo());
            plan.setUpdatedBy(scope.operatorNo());
            if (plans.insert(plan) != 1) throw BizException.of(ErrorCode.CONFLICT);
            for (int i = 0; i < dues.size(); i++) {
                var share = new OrdSplitShare();
                share.setTenantNo(TENANT);
                share.setEntityNo(sub.getEntityNo());
                share.setStoreNo(sub.getStoreNo());
                share.setShareNo(BizKey.next("SPS"));
                share.setPlanNo(plan.getPlanNo());
                share.setSeq(i + 1);
                share.setPayerLabel("第" + (i + 1) + "份");
                share.setCurrency(sub.getCurrency());
                share.setDueMinor(dues.get(i));
                if (byLine) share.setLineRefs(json.writeValueAsString(cmd.shares().get(i)));
                share.setPaidMinor(0L);
                share.setStatus(UNPAID);
                share.setCreatedBy(scope.operatorNo());
                share.setUpdatedBy(scope.operatorNo());
                if (shares.insert(share) != 1) throw BizException.of(ErrorCode.CONFLICT);
            }
            return view(plan);
        }));
    }

    @Override
    public PlanView current(Scope scope, String storeOrderNo) {
        require(scope);
        if (blank(storeOrderNo)) throw bad();
        return unscoped(() -> {
            var plan = confirmed(storeOrderNo);
            return plan == null || !owned(scope, plan) ? null : view(plan);
        });
    }

    @Override
    public PlanView cancel(Scope scope, String planNo, String reason) {
        require(scope);
        if (blank(planNo) || blank(reason) || reason.length() > 255) throw bad();
        return unscoped(() -> {
            var found = plans.selectOne(new QueryWrapper<OrdSplitPlan>().eq("tenant_no", TENANT)
                    .eq("plan_no", planNo));
            if (found == null || !owned(scope, found) || found.getStoreOrderNo() == null) throw notFound();
            return writes.execute(tx -> {
                lock(scope, found.getStoreOrderNo(), false);
                var plan = plans.selectOne(new QueryWrapper<OrdSplitPlan>().eq("id", found.getId()));
                if (CANCELLED.equals(plan.getStatus())) return view(plan);
                if (sharesOf(planNo).stream().anyMatch(s -> s.getPaidMinor() != null && s.getPaidMinor() > 0))
                    throw invalid();
                requireNotCollecting(found.getStoreOrderNo());
                int changed = plans.update(null, new UpdateWrapper<OrdSplitPlan>().eq("id", plan.getId())
                        .eq("status", CONFIRMED).set("status", CANCELLED).set("cancelled_by", scope.operatorNo())
                        .set("cancellation_reason", reason).set("updated_by", scope.operatorNo())
                        .setSql("version=version+1"));
                if (changed != 1) throw BizException.of(ErrorCode.CONFLICT);
                shares.update(null, new UpdateWrapper<OrdSplitShare>().eq("tenant_no", TENANT).eq("plan_no", planNo)
                        .set("status", CANCELLED).set("updated_by", scope.operatorNo()).setSql("version=version+1"));
                return view(plans.selectOne(new QueryWrapper<OrdSplitPlan>().eq("id", plan.getId())));
            });
        });
    }

    @Override
    public long shareDue(String entityNo, String storeNo, String storeOrderNo, String shareNo) {
        if (blank(entityNo) || blank(storeNo) || blank(storeOrderNo) || blank(shareNo)) throw bad();
        return unscoped(() -> {
            var plan = confirmed(storeOrderNo);
            if (plan == null || !entityNo.equals(plan.getEntityNo()) || !storeNo.equals(plan.getStoreNo()))
                throw invalid();
            var share = sharesOf(plan.getPlanNo()).stream().filter(s -> shareNo.equals(s.getShareNo())).findFirst()
                    .orElseThrow(StoreOrderSplitServiceImpl::invalid);
            long due = share.getDueMinor() - Objects.requireNonNullElse(share.getPaidMinor(), 0L);
            if (due <= 0) throw invalid();
            return due;
        });
    }

    @Override
    public void applyPayment(String storeOrderNo, String recordNo, long paidMinor, String shareNo,
            PaidCollection collection) {
        unscoped(() -> {
            var plan = confirmed(storeOrderNo);
            if (plan == null) {
                if (shareNo != null) throw invalid();
                return null;
            }
            var open = sharesOf(plan.getPlanNo());
            String target = shareNo != null ? requireExact(open, shareNo, paidMinor)
                    : collection == null ? null : collected(storeOrderNo, open, collection);
            if (target == null) target = guess(open, paidMinor);
            if (target != null) payments.linkShare(recordNo, target);
            // 收款码、终端的钱已经到了，多收由入帐另记异常；店员手记的收款还来得及拒
            if (collection == null) requireWithinDue(plan);
            recount(plan);
            return null;
        });
    }

    @Override
    public void ledgerChanged(String storeOrderNo) {
        unscoped(() -> {
            var plan = confirmed(storeOrderNo);
            if (plan == null) return null;
            requireWithinDue(plan);
            recount(plan);
            return null;
        });
    }

    /** 店员指定收这一份：还没收齐，而且金额正好 */
    private static String requireExact(List<OrdSplitShare> shares, String shareNo, long paidMinor) {
        long due = remaining(shares.stream().filter(s -> shareNo.equals(s.getShareNo())).findFirst()
                .orElseThrow(StoreOrderSplitServiceImpl::invalid));
        if (due <= 0) throw invalid();
        if (paidMinor != due) throw BizException.of(ErrorCode.STORE_ORDER_AMOUNT_EXCEEDS_DUE);
        return shareNo;
    }

    /** 没说收哪一份（旧客户端）：金额正好的那份优先，否则能整笔落进第一份没收齐的就记它；跨份的不记份额号 */
    private static String guess(List<OrdSplitShare> shares, long paidMinor) {
        var open = shares.stream().filter(s -> remaining(s) > 0).toList();
        return open.stream().filter(s -> remaining(s) == paidMinor).findFirst()
                .or(() -> open.stream().findFirst().filter(s -> paidMinor < remaining(s)))
                .map(OrdSplitShare::getShareNo).orElse(null);
    }

    /**
     * 这笔付款是哪次收款尝试的、收的哪一份。收款码尝试随入帐一起收尾（否则要等对帐任务，期间占着订单，下一份收不了）；
     * 终端收款由它自己的服务在同一事务里收尾。推送可能比建单应答先到，那时行上还没有支付单号，认同额的未决那笔。
     */
    private String collected(String storeOrderNo, List<OrdSplitShare> shares, PaidCollection paid) {
        // 先按支付单号认：换码后旧码才到帐的，不能算到同额的新码头上
        var row = attempts.selectOne(new QueryWrapper<OrdTerminalPayment>().eq("tenant_no", TENANT)
                .eq("store_order_no", storeOrderNo).eq("pay_order_no", paid.payOrderNo()).last("LIMIT 1"));
        if (row == null) {
            row = attempts.selectOne(new QueryWrapper<OrdTerminalPayment>().eq("tenant_no", TENANT)
                    .eq("store_order_no", storeOrderNo).isNull("pay_order_no").eq("amount_minor", paid.paidMinor())
                    .in("status", CollectionAttemptStatus.UNRESOLVED).last("LIMIT 1"));
        }
        if (row == null) return null;
        if (CollectionEntry.COLLECT.contains(row.getEntry())) {
            var now = LocalDateTime.now();
            attempts.update(null, CollectionAttemptStatus.settle(TENANT, row.getAttemptNo(),
                    CollectionAttemptStatus.UNRESOLVED, CollectionAttemptStatus.SUCCEEDED, now)
                    .set("pay_order_no", paid.payOrderNo()).set("paid_minor", paid.paidMinor())
                    .set("pay_channel", paid.payChannel()).set("payment_method", paid.paymentMethod())
                    .set("paid_at", now));
        }
        return CollectionShares.shareOf(row, numbers(shares));
    }

    /** 已收加进行中不超过订单应收；分帐之前收的那部分不能少（少了各份合计就不等于应收） */
    private void requireWithinDue(OrdSplitPlan plan) {
        long paid = paid(plan);
        long collecting = attempts.selectList(new QueryWrapper<OrdTerminalPayment>().eq("tenant_no", TENANT)
                .eq("store_order_no", plan.getStoreOrderNo()).in("status", CollectionAttemptStatus.UNRESOLVED)).stream()
                .mapToLong(OrdTerminalPayment::getAmountMinor).sum();
        if (paid + collecting > plan.getOriginalAmountMinor())
            throw BizException.of(ErrorCode.STORE_ORDER_AMOUNT_EXCEEDS_DUE);
        long linked = payments.shareLedger(plan.getStoreOrderNo()).stream()
                .mapToLong(OfflinePaymentMapper.ShareRow::amountMinor).sum();
        if (paid - linked < before(plan)) throw invalid();
    }

    /** 各份已收 = 流水里记在它名下的；没记份额的、超出本份的，按序号往下填 */
    private void recount(OrdSplitPlan plan) {
        var ledger = payments.shareLedger(plan.getStoreOrderNo());
        long loose = paid(plan) - before(plan);
        var paidOf = new LinkedHashMap<String, Long>();
        var recordOf = new HashMap<String, String>();
        var shares = sharesOf(plan.getPlanNo());
        for (var share : shares) {
            String no = share.getShareNo();
            long own = 0;
            for (var row : ledger) {
                if (!no.equals(row.shareNo())) continue;
                own += row.amountMinor();
                recordOf.put(no, row.recordNo());
            }
            long kept = Math.min(own, share.getDueMinor());
            loose -= kept;
            paidOf.put(no, kept);
        }
        for (var share : shares) {
            long own = paidOf.get(share.getShareNo());
            long take = Math.max(0, Math.min(loose, share.getDueMinor() - own));
            loose -= take;
            write(share, own + take, recordOf.get(share.getShareNo()));
        }
    }

    private void write(OrdSplitShare share, long paid, String recordNo) {
        String status = paid >= share.getDueMinor() ? PAID : paid > 0 ? PARTIAL : UNPAID;
        if (paid == Objects.requireNonNullElse(share.getPaidMinor(), 0L) && status.equals(share.getStatus())
                && Objects.equals(recordNo, share.getRecordNo())) return;
        shares.update(null, new UpdateWrapper<OrdSplitShare>().eq("id", share.getId()).set("paid_minor", paid)
                .set("status", status).set("record_no", recordNo)
                .set("paid_at", !PAID.equals(status) ? null
                        : share.getPaidAt() != null ? share.getPaidAt() : LocalDateTime.now())
                .setSql("version=version+1"));
    }

    private long paid(OrdSplitPlan plan) {
        return settlements.paidMinor(plan.getEntityNo(), plan.getStoreNo(), plan.getStoreOrderNo(), plan.getCurrency());
    }

    /** 建方案之前已经收的 */
    private static long before(OrdSplitPlan plan) {
        return plan.getOriginalAmountMinor() - plan.getEffectiveAmountMinor();
    }

    /** 本单正在收款（或有异常收款待处理）时不能分、不能取消：订单行已锁，与三种收款的发起互斥 */
    private void requireNotCollecting(String storeOrderNo) {
        var active = attempts.selectList(new QueryWrapper<OrdTerminalPayment>().eq("tenant_no", TENANT)
                .eq("store_order_no", storeOrderNo).in("status", CollectionAttemptStatus.ACTIVE));
        if (active.isEmpty()) return;
        throw BizException.of(active.stream().allMatch(a -> CollectionEntry.COLLECT.contains(a.getEntry()))
                ? ErrorCode.STORE_ORDER_COLLECTION_IN_PROGRESS : ErrorCode.STORE_ORDER_TERMINAL_PAYMENT_IN_PROGRESS);
    }

    private static List<String> numbers(List<OrdSplitShare> shares) {
        return shares.stream().map(OrdSplitShare::getShareNo).toList();
    }

    private static long remaining(OrdSplitShare share) {
        return share.getDueMinor() - Objects.requireNonNullElse(share.getPaidMinor(), 0L);
    }

    /** 订单行，顺序与门店订单详情的行号一致 */
    private List<SplitDivision.Line> linesOf(OrdSubOrder sub) {
        var rows = items.selectList(new QueryWrapper<OrdItem>().eq("tenant_no", TENANT)
                .eq("store_order_no", sub.getStoreOrderNo()).orderByAsc("id"));
        var paid = LineShares.of(sub, rows);
        return rows.stream().map(r -> new SplitDivision.Line(r.getQty(), paid.get(r.getId()))).toList();
    }

    private OrdSubOrder lock(Scope scope, String storeOrderNo) {
        return lock(scope, storeOrderNo, true);
    }

    /** 锁门店订单行；{@code open} 时还要求是待付款、能走通用收款的单。 */
    private OrdSubOrder lock(Scope scope, String storeOrderNo, boolean open) {
        var sub = subOrders.selectOne(new QueryWrapper<OrdSubOrder>().eq("tenant_no", TENANT)
                .eq("entity_no", scope.entityNo()).eq("store_no", scope.storeNo())
                .eq("store_order_no", storeOrderNo).last("FOR UPDATE"));
        if (sub == null) throw notFound();
        if (open && (!OrdSubOrder.WAIT_PAY.equals(sub.getStatus()) || !StoreOrderGate.counter(sub)))
            throw invalid();
        return sub;
    }

    private OrdSplitPlan confirmed(String storeOrderNo) {
        return plans.selectOne(new QueryWrapper<OrdSplitPlan>().eq("tenant_no", TENANT)
                .eq("store_order_no", storeOrderNo).eq("status", CONFIRMED));
    }

    private List<OrdSplitShare> sharesOf(String planNo) {
        return shares.selectList(new QueryWrapper<OrdSplitShare>().eq("tenant_no", TENANT).eq("plan_no", planNo)
                .orderByAsc("seq"));
    }

    private PlanView view(OrdSplitPlan plan) {
        var rows = attempts.selectList(new QueryWrapper<OrdTerminalPayment>().eq("tenant_no", TENANT)
                .eq("store_order_no", plan.getStoreOrderNo()).in("status", CollectionAttemptStatus.ACTIVE));
        var list = sharesOf(plan.getPlanNo()).stream().map(s -> new ShareView(s.getShareNo(), s.getSeq(),
                s.getPayerLabel(), s.getDueMinor(), Objects.requireNonNullElse(s.getPaidMinor(), 0L), s.getStatus(),
                s.getLineRefs() == null ? List.of() : List.of(json.readValue(s.getLineRefs(), LineRef[].class)),
                rows.stream().filter(r -> CollectionShares.matches(r, s.getShareNo())).findFirst()
                        .map(OrdTerminalPayment::getAttemptNo).orElse(null))).toList();
        return new PlanView(plan.getPlanNo(), plan.getStoreOrderNo(), plan.getStatus(), plan.getMode(),
                plan.getCurrency(), plan.getOriginalAmountMinor(), plan.getEffectiveAmountMinor(), list);
    }

    private static boolean owned(Scope scope, OrdSplitPlan plan) {
        return scope.entityNo().equals(plan.getEntityNo()) && scope.storeNo().equals(plan.getStoreNo());
    }

    private static void require(Scope scope) {
        if (scope == null || blank(scope.entityNo()) || blank(scope.storeNo()) || blank(scope.operatorNo()))
            throw bad();
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }

    private static <T> T unscoped(Supplier<T> action) {
        return DataScopeContext.executeWithoutScope(action::get);
    }

    private static BizException bad() {
        return BizException.of(ErrorCode.BAD_REQUEST);
    }

    private static BizException notFound() {
        return BizException.of(ErrorCode.NOT_FOUND);
    }

    private static BizException invalid() {
        return BizException.of(ErrorCode.STORE_ORDER_STATE_INVALID);
    }
}
