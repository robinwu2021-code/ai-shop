package ai.neargo.shop.trade.service.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.common.pricing.PricingSnapshotHash;
import ai.neargo.shop.store.entity.OrdSplitPlan;
import ai.neargo.shop.store.entity.OrdSplitShare;
import ai.neargo.shop.store.mapper.PaymentMappers.SplitPlanMapper;
import ai.neargo.shop.store.mapper.PaymentMappers.SplitShareMapper;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.mapper.OfflinePaymentMapper;
import ai.neargo.shop.trade.mapper.TradeMappers.SubOrderMapper;
import ai.neargo.shop.trade.service.StoreOrderSettlementService;
import ai.neargo.shop.trade.service.StoreOrderSplitService;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import tools.jackson.databind.ObjectMapper;

import java.time.LocalDateTime;
import java.util.ArrayList;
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
    static final int MIN_SHARES = 2;
    static final int MAX_SHARES = 20;

    private final SubOrderMapper subOrders;
    private final SplitPlanMapper plans;
    private final SplitShareMapper shares;
    private final StoreOrderSettlementService settlements;
    private final OfflinePaymentMapper payments;
    private final TransactionTemplate writes;
    private final ObjectMapper json;

    public StoreOrderSplitServiceImpl(SubOrderMapper subOrders, SplitPlanMapper plans, SplitShareMapper shares,
            StoreOrderSettlementService settlements, OfflinePaymentMapper payments, ObjectMapper json,
            @Qualifier(ModuleDataSources.TRADE_TX_MANAGER) PlatformTransactionManager manager) {
        this.subOrders = subOrders;
        this.plans = plans;
        this.shares = shares;
        this.settlements = settlements;
        this.payments = payments;
        this.json = json;
        this.writes = new TransactionTemplate(manager);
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
            var dues = divide(cmd, remaining);
            var definition = Map.of("mode", cmd.mode(), "dues", dues);
            String planHash = PricingSnapshotHash.of(List.of("STORE_ORDER_SPLIT_V1", sub.getStoreOrderNo(), dues));
            var existing = confirmed(sub.getStoreOrderNo());
            if (existing != null) {
                if (planHash.equals(existing.getPlanHash())) return view(existing);
                throw BizException.of(ErrorCode.CONFLICT);
            }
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
    public void applyPayment(String storeOrderNo, String recordNo, long paidMinor) {
        if (blank(storeOrderNo) || paidMinor <= 0) return;
        unscoped(() -> {
            var plan = confirmed(storeOrderNo);
            if (plan == null) return null;
            var open = sharesOf(plan.getPlanNo()).stream().filter(s -> remaining(s) > 0).toList();
            var exact = open.stream().filter(s -> remaining(s) == paidMinor).findFirst().orElse(null);
            var targets = exact != null ? List.of(exact) : open;
            long left = paidMinor;
            var touched = new ArrayList<String>();
            for (var share : targets) {
                if (left <= 0) break;
                long take = Math.min(left, remaining(share));
                left -= take;
                long paid = Objects.requireNonNullElse(share.getPaidMinor(), 0L) + take;
                boolean full = paid >= share.getDueMinor();
                var update = new UpdateWrapper<OrdSplitShare>().eq("id", share.getId()).set("paid_minor", paid)
                        .set("status", full ? PAID : PARTIAL).setSql("version=version+1");
                if (full) update.set("paid_at", LocalDateTime.now());
                shares.update(null, update);
                touched.add(share.getShareNo());
            }
            if (touched.size() == 1 && recordNo != null) {
                shares.update(null, new UpdateWrapper<OrdSplitShare>().eq("tenant_no", TENANT)
                        .eq("share_no", touched.get(0)).set("record_no", recordNo));
                payments.linkShare(recordNo, touched.get(0));
            }
            return null;
        });
    }

    private static long remaining(OrdSplitShare share) {
        return share.getDueMinor() - Objects.requireNonNullElse(share.getPaidMinor(), 0L);
    }

    /** 份额金额：按人均分时余数给前几份（每份多 1 分）；按金额时逐份给定、合计必须等于剩余应付。 */
    static List<Long> divide(CreateCmd cmd, long remaining) {
        if (BY_PERSON.equals(cmd.mode())) {
            Integer persons = cmd.persons();
            if (persons == null || persons < MIN_SHARES || persons > MAX_SHARES || !cmd.amounts().isEmpty()
                    || remaining < persons) throw bad();
            long base = remaining / persons;
            long extra = remaining % persons;
            var dues = new ArrayList<Long>();
            for (int i = 0; i < persons; i++) dues.add(base + (i < extra ? 1 : 0));
            return dues;
        }
        if (BY_AMOUNT.equals(cmd.mode())) {
            var amounts = cmd.amounts();
            if (cmd.persons() != null || amounts.size() < MIN_SHARES || amounts.size() > MAX_SHARES
                    || amounts.stream().anyMatch(a -> a == null || a <= 0)) throw bad();
            long sum = amounts.stream().mapToLong(Long::longValue).reduce(0, Math::addExact);
            if (sum != remaining) throw BizException.of(ErrorCode.STORE_ORDER_AMOUNT_EXCEEDS_DUE);
            return amounts;
        }
        throw bad();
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
        if (open && (!OrdSubOrder.WAIT_PAY.equals(sub.getStatus()) || !StoreOrderGate.collectable(sub)))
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
        var list = sharesOf(plan.getPlanNo()).stream().map(s -> new ShareView(s.getShareNo(), s.getSeq(),
                s.getPayerLabel(), s.getDueMinor(), Objects.requireNonNullElse(s.getPaidMinor(), 0L), s.getStatus()))
                .toList();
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
