package ai.neargo.shop.promotion.service.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.CashStepPolicy;
import ai.neargo.shop.common.CashSteps;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.promotion.config.PromotionFeatureProperties;
import ai.neargo.shop.promotion.cost.BrandPromotionCostModels.ActivityFact;
import ai.neargo.shop.promotion.cost.BrandPromotionCostService;
import ai.neargo.shop.promotion.dto.UnifiedActivityDefinition;
import ai.neargo.shop.promotion.entity.EntUsage;
import ai.neargo.shop.promotion.entity.PmtActivity;
import ai.neargo.shop.promotion.entity.PmtActivityBudget;
import ai.neargo.shop.promotion.entity.PmtActivityParticipant;
import ai.neargo.shop.promotion.entity.PmtActivityVersion;
import ai.neargo.shop.promotion.entity.PmtCoupon;
import ai.neargo.shop.promotion.mapper.PmtActivityBudgetMapper;
import ai.neargo.shop.promotion.mapper.PmtActivityParticipantMapper;
import ai.neargo.shop.promotion.mapper.PmtActivityVersionMapper;
import ai.neargo.shop.promotion.mapper.PromotionMappers.ActivityMapper;
import ai.neargo.shop.promotion.service.UnifiedOrderActivityPricingService;
import ai.neargo.shop.spi.marketing.ActivityOrderFactsPort;
import ai.neargo.shop.spi.marketing.ActivityRefusal;
import ai.neargo.shop.spi.marketing.ActivityRefusal.Reason;
import ai.neargo.shop.spi.marketing.CampaignPort;
import ai.neargo.shop.spi.member.MemberQueryPort;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.HashSet;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import ai.neargo.shop.promotion.service.BrandActivityOwnershipService;
import java.util.Objects;
import java.util.Set;

/** Unified order discounts use published facts, never mutable drafts or legacy group/flash-price paths. */
@Service
public class UnifiedOrderActivityPricingServiceImpl implements UnifiedOrderActivityPricingService {
    // The current trade checkout is single-tenant MAIN; never discover an owner across tenants.
    private static final String CHECKOUT_TENANT = "MAIN";
    /** 订单取消了、整单退完了，才谈得上退名额 */
    private static final Set<String> RETURNABLE = Set.of("CANCELLED","REFUNDED");
    private final ActivityMapper heads;
    private final PmtActivityVersionMapper versions;
    @Autowired private ObjectProvider<BrandActivityOwnershipService> brandOwners;
    @Autowired(required = false) private BrandPromotionCostService costs;
    @Autowired private CashSteps cashSteps;
    private final PmtActivityBudgetMapper budgets;
    private final PmtActivityParticipantMapper people;
    private final ActivityOrderQuota quota;
    private final ActivityOrderFactsPort orders;
    private final MemberQueryPort members;
    private final PromotionFeatureProperties flags;
    private final ObjectMapper json;

    public UnifiedOrderActivityPricingServiceImpl(ActivityMapper heads, PmtActivityVersionMapper versions,
            PmtActivityBudgetMapper budgets, PmtActivityParticipantMapper people,
            ActivityOrderQuota quota, ActivityOrderFactsPort orders,
            MemberQueryPort members, PromotionFeatureProperties flags,
            ObjectMapper json) {
        this.heads=heads; this.versions=versions; this.budgets=budgets; this.people=people;
        this.quota=quota; this.orders=orders;
        this.members=members; this.flags=flags; this.json=json;
    }

    public List<CampaignPort.AppliedActivity> candidates(String userNo, List<CampaignPort.MerchantAmount> groups) {
        if (!flags.getActivity().isEnabled() || userNo == null) return List.of();
        return DataScopeContext.executeWithoutScope(() -> {
            List<CampaignPort.AppliedActivity> result = new ArrayList<>();
            for (var group : groups) {
                if (group.storeNo() == null) continue; // new protocol requires an actual fulfillment store
                var candidates=new ArrayList<>(heads.selectList(Wrappers.<PmtActivity>lambdaQuery()
                        .eq(PmtActivity::getTenantNo,CHECKOUT_TENANT)
                        .eq(PmtActivity::getEntityNo, group.merchantNo()).eq(PmtActivity::getScene,"ORDER")
                        .eq(PmtActivity::getStatus,"RUNNING").isNotNull(PmtActivity::getCurrentVersionNo)
                        .isNotNull(PmtActivity::getDraftSnapshot).isNull(PmtActivity::getArchivedAt)));
                var owner=brandOwners==null?null:brandOwners.getIfAvailable();
                var shared=owner==null?List.<String>of():owner.ordinaryActivities(CHECKOUT_TENANT,group.merchantNo(),group.storeNo());
                if(!shared.isEmpty())candidates.addAll(heads.selectList(Wrappers.<PmtActivity>lambdaQuery().eq(PmtActivity::getTenantNo,CHECKOUT_TENANT).in(PmtActivity::getActivityNo,shared).eq(PmtActivity::getScene,"ORDER").eq(PmtActivity::getStatus,"RUNNING").isNotNull(PmtActivity::getCurrentVersionNo).isNotNull(PmtActivity::getDraftSnapshot).isNull(PmtActivity::getArchivedAt)));
                var seen=new HashSet<String>();
                for (var head : candidates) {
                    if(!seen.add(head.getActivityNo()) || !participates(head,group.merchantNo(),group.storeNo()))continue;
                    var snapshot = snapshot(head);
                    long off = discount(snapshot.definition(), group, Instant.now(), null);
                    if (off > 0 && audience(snapshot, head.getEntityNo(), userNo) && capacity(head, userNo, off)) {
                        result.add(new CampaignPort.AppliedActivity(head.getActivityNo(), group.merchantNo(),
                                off, 1, 0L, null, snapshot.definition().name()).atStore(group.storeNo()));
                    }
                }
            }
            return result;
        });
    }

    /** Returns true for unified activities, including rejected unified requests (which throw). */
    @Transactional(value="transactionManager", propagation=Propagation.MANDATORY)
    public boolean commit(String userNo, String orderNo, CampaignPort.AppliedActivity selected) {
        return commit(userNo, orderNo, selected, null, 1) != null;
    }

    @Override
    @Transactional(value="transactionManager", propagation=Propagation.MANDATORY)
    public String commitPos(String userNo, String orderNo, CampaignPort.AppliedActivity selected, String currency) {
        return commit(userNo, orderNo, selected, currency, cashSteps.of(currency));
    }

    @Override
    @Transactional(value="transactionManager", propagation=Propagation.MANDATORY)
    public String commitOnline(String userNo, String orderNo, CampaignPort.AppliedActivity selected, String currency) {
        return commit(userNo, orderNo, selected, null, cashSteps.of(currency));
    }

    @Override
    public PosQuote quotePos(String userNo, String activityNo, CampaignPort.MerchantAmount group, String currency) {
        return DataScopeContext.executeWithoutScope(() -> {
            var head = head(activityNo, false);
            if (head == null || head.getDraftSnapshot() == null || !flags.getActivity().isEnabled()
                    || !"ORDER".equals(head.getScene())) return refused(Reason.UNKNOWN);
            if (PmtActivity.ENDED.equals(head.getStatus()) || head.getArchivedAt() != null) return refused(Reason.ENDED);
            if (!PmtActivity.RUNNING.equals(head.getStatus())) return refused(Reason.NOT_RUNNING);
            if (!participates(head, group.merchantNo(), group.storeNo())) return refused(Reason.STORE_NOT_INCLUDED);
            if (userNo == null) return refused(Reason.MEMBER_REQUIRED);
            var snapshot = snapshot(head);
            long off = posDiscount(snapshot.definition(), group, currency);
            if (off <= 0) {
                var why = refusal(snapshot.definition(), group, Instant.now(), currency);
                return why == null ? refused(Reason.NO_REDUCTION) : new PosQuote(0, why);
            }
            if (!audience(snapshot, head.getEntityNo(), userNo)) return refused(Reason.CUSTOMER_NOT_ELIGIBLE);
            var full = full(head, userNo, off);
            return full == null ? new PosQuote(off, null) : refused(full);
        });
    }

    private static PosQuote refused(Reason reason) {
        return new PosQuote(0, ActivityRefusal.of(reason));
    }

    /** @param posCurrency 柜台收款的币种；线上为空，不核对币种标签 */
    private String commit(String userNo, String orderNo, CampaignPort.AppliedActivity selected, String posCurrency, long step) {
        return DataScopeContext.executeWithoutScope(() -> {
            var preflight = head(selected.activityNo(), false);
            if (preflight == null || preflight.getDraftSnapshot() == null) return null;
            var snapshot=snapshot(preflight);
            var sub=orders.find(preflight.getTenantNo(),orderNo,selected.merchantNo(),selected.storeNo());
            boolean audienceMatches=audience(snapshot,preflight.getEntityNo(),userNo);
            // Cross-owner reads finish before taking promotion resource locks.
            var head = head(selected.activityNo(), quota.sharesOrderTransaction());
            if (head==null || !Objects.equals(head.getCurrentVersionNo(),preflight.getCurrentVersionNo())
                    || !Objects.equals(head.getEntityNo(),preflight.getEntityNo())) unavailable();
            if (!"ORDER".equals(head.getScene()) || !participates(head,selected.merchantNo(),selected.storeNo())
                    || selected.storeNo()==null || selected.qty()!=1 || selected.platformMinor()!=0
                    || selected.enrollmentNo()!=null) unavailable();
            if (!flags.getActivity().isEnabled() || !"RUNNING".equals(head.getStatus())
                    || head.getArchivedAt()!=null) unavailable();
            if (sub==null || !"WAIT_PAY".equals(sub.status()) || (posCurrency == null ? !Objects.equals(userNo,sub.userNo()) : userNo == null)) unavailable();
            var group=new CampaignPort.MerchantAmount(selected.merchantNo(),
                    sub.goodsAmountMinor(),sub.goodsQuantity(),selected.storeNo());
            long off=CashStepPolicy.floor(discount(snapshot.definition(),group,Instant.now(),posCurrency),step);
            if (off<=0 || off!=selected.amountMinor() || !audienceMatches) unavailable();
            // Capacity is taken in the member-marketing library under its own transaction and ledger (ActivityOrderQuota);
            // it rolls back with the order when they share a transaction, and is released by completion otherwise.
            var budget=budgets.selectOne(Wrappers.<PmtActivityBudget>lambdaQuery()
                    .eq(PmtActivityBudget::getTenantNo,head.getTenantNo()).eq(PmtActivityBudget::getTargetNo,head.getActivityNo())
                    .eq(PmtActivityBudget::getTargetType,"ACTIVITY").eq(PmtActivityBudget::getQuotaDimension,"TOTAL"));
            if (budget==null || !Objects.equals(budget.getCurrency(),snapshot.definition().currency())) unavailable();
            String usageNo=quota.reserve(ActivityOrderQuota.Request.published(head,userNo,orderNo,sub.subOrderNo(),
                    selected.merchantNo(),selected.storeNo(),snapshot.definition().currency(),off,
                    posCurrency==null?PmtCoupon.REDEEM_ORDER:EntUsage.POS_ORDER)).usageNo();
            if ("BRAND".equals(head.getOwner())) {
                if (costs == null) unavailable();
                costs.captureActivity(new ActivityFact(head.getTenantNo(),usageNo,
                        head.getActivityNo(),head.getCurrentVersionNo(),orderNo,sub.subOrderNo(),
                        selected.merchantNo(),selected.storeNo(),off));
            }
            return usageNo;
        });
    }

    @Override
    public void checkReturnable(EntUsage use) {
        DataScopeContext.executeWithoutScope(() -> {
            var head=head(use.getActivityNo(),false);
            if (head==null || head.getDraftSnapshot()==null) return null;
            var sub=orders.find(use.getTenantNo(),use.getSourceOrderNo(),use.getEntityNo(),use.getStoreNo());
            if (sub==null || !RETURNABLE.contains(sub.status())
                    || !Objects.equals(sub.subOrderNo(),use.getSubOrderNo())) unavailable();
            return null;
        });
    }

    private PmtActivity head(String no,boolean lock) {
        return heads.selectOne(Wrappers.<PmtActivity>lambdaQuery().eq(PmtActivity::getTenantNo,CHECKOUT_TENANT)
                .eq(PmtActivity::getActivityNo,no)
                .last(lock ? "FOR UPDATE" : ""));
    }
    private ActivityVersionServiceImpl.PublishedSnapshot snapshot(PmtActivity head) {
        var version=versions.selectOne(Wrappers.<PmtActivityVersion>lambdaQuery()
                .eq(PmtActivityVersion::getTenantNo,head.getTenantNo())
                .eq(PmtActivityVersion::getActivityNo,head.getActivityNo())
                .eq(PmtActivityVersion::getVersionNo,head.getCurrentVersionNo()));
        if (version==null) throw BizException.of(ErrorCode.ACTIVITY_CHOICE_UNAVAILABLE);
        return json.readValue(version.getRuleSnapshot(),ActivityVersionServiceImpl.PublishedSnapshot.class);
    }
    private boolean audience(ActivityVersionServiceImpl.PublishedSnapshot snapshot,String entity,String user) {
        return snapshot.audienceRuleSnapshot()==null || members.matchesRule(entity,user,snapshot.audienceRuleSnapshot());
    }
    private boolean capacity(PmtActivity head,String user,long off) { return full(head,user,off)==null; }
    /** 名额、预算、每人次数哪一样不够；都够为空 */
    private Reason full(PmtActivity head,String user,long off) {
        var b=budgets.selectOne(Wrappers.<PmtActivityBudget>lambdaQuery()
                .eq(PmtActivityBudget::getTenantNo,head.getTenantNo()).eq(PmtActivityBudget::getTargetNo,head.getActivityNo())
                .eq(PmtActivityBudget::getTargetType,"ACTIVITY").eq(PmtActivityBudget::getQuotaDimension,"TOTAL"));
        if (b==null) return Reason.UNKNOWN;
        if (b.getQuotaLimit()!=null && b.getQuotaLimit()-b.getQuotaHeld()-b.getQuotaUsed()<1) return Reason.QUOTA_USED_UP;
        if (b.getBudgetLimitAmount()!=null && b.getBudgetLimitAmount()-b.getBudgetHeldAmount()-b.getBudgetUsedAmount()<off) return Reason.BUDGET_SHORT;
        var p=people.selectOne(Wrappers.<PmtActivityParticipant>lambdaQuery()
                .eq(PmtActivityParticipant::getTenantNo,head.getTenantNo()).eq(PmtActivityParticipant::getTargetNo,head.getActivityNo())
                .eq(PmtActivityParticipant::getTargetType,"ACTIVITY").eq(PmtActivityParticipant::getQuotaDimension,"PER_USER")
                .eq(PmtActivityParticipant::getUserNo,user));
        return p==null || b.getPerUserLimit()-p.getQuotaHeld()-p.getQuotaUsed()>0 ? null : Reason.CUSTOMER_LIMIT_REACHED;
    }
    private boolean participates(PmtActivity head,String entity,String store){
        if(!"BRAND".equals(head.getOwner()))return Objects.equals(head.getEntityNo(),entity);
        var owner=brandOwners==null?null:brandOwners.getIfAvailable();return owner!=null&&owner.participates(head,entity,store);
    }

    /** 柜台的减额向下取到币种的步长（台币整元，TDD-试算与报价统一 §3.1）；线上在 {@link #commitOnline} 里取 */
    private long posDiscount(UnifiedActivityDefinition d, CampaignPort.MerchantAmount group, String currency) {
        return CashStepPolicy.floor(discount(d, group, Instant.now(), currency), cashSteps.of(currency));
    }

    static boolean supportsDefinition(UnifiedActivityDefinition definition, String currency) {
        return "ORDER".equals(definition.scene()) && currency.equals(definition.currency())
                && definition.rule().tiers().isEmpty() && !definition.rule().benefits().isEmpty()
                && definition.rule().benefits().stream().allMatch(benefit -> "CUT".equals(benefit.kind()))
                && List.of("NONE", "AMOUNT", "QTY").contains(definition.rule().trigger().type());
    }

    /**
     * Fixed cuts are the only unified effect this adapter owns; no flash/gift/group widening.
     *
     * @param saleCurrency 柜台收款的币种，与活动对不上就不减。线上下单没有这个事实，传空：币种在发布时已经核对过，
     *                     2026-12-22 之前发布的一律标成 CNY，按标签拦会让它们全部停掉
     */
    static long discount(UnifiedActivityDefinition d, CampaignPort.MerchantAmount group, Instant now, String saleCurrency) {
        if (refusal(d, group, now, saleCurrency) != null) return 0;
        long off=0;
        for (var b:d.rule().benefits()) off=Math.addExact(off,Objects.requireNonNull(b.amountMinor()));
        return Math.min(off,group.goodsAmount());
    }

    /** 这一组为什么够不上这一版规则；够得上为空。只看规则与货，不看人、名额 */
    private static ActivityRefusal refusal(UnifiedActivityDefinition d, CampaignPort.MerchantAmount group, Instant now, String saleCurrency) {
        if (!supportsDefinition(d, saleCurrency == null ? d.currency() : saleCurrency) || group.storeNo()==null) return ActivityRefusal.of(Reason.UNKNOWN);
        if (group.goodsAmount()<=0) return ActivityRefusal.of(Reason.GOODS_NOT_ELIGIBLE);
        var scope=d.storeParticipationScope();
        if (!"ALL".equals(scope.mode()) && !("STORES".equals(scope.mode()) && scope.refs().contains(group.storeNo()))) return ActivityRefusal.of(Reason.STORE_NOT_INCLUDED);
        var schedule=d.schedule();
        if (now.isBefore(schedule.startAt())) return ActivityRefusal.of(Reason.NOT_IN_PERIOD);
        if (schedule.endAt()!=null && !now.isBefore(schedule.endAt())) return ActivityRefusal.of(Reason.ENDED);
        if ("RECURRING".equals(schedule.type())) {
            var local=now.atZone(ZoneId.of(schedule.zone()));
            if (!schedule.weekdays().contains(local.getDayOfWeek().getValue())
                    || local.toLocalTime().isBefore(LocalTime.parse(schedule.from()))
                    || !local.toLocalTime().isBefore(LocalTime.parse(schedule.to()))) return ActivityRefusal.of(Reason.NOT_IN_PERIOD);
        }
        var trigger=d.rule().trigger();
        return switch(trigger.type()) {
            case "NONE" -> null;
            case "AMOUNT" -> trigger.amountMinor()==null ? ActivityRefusal.of(Reason.UNKNOWN)
                    : group.goodsAmount()>=trigger.amountMinor() ? null
                    : ActivityRefusal.amountShort(trigger.amountMinor()-group.goodsAmount());
            case "QTY" -> trigger.quantity()==null ? ActivityRefusal.of(Reason.UNKNOWN)
                    : group.goodsQty()>=trigger.quantity() ? null
                    : ActivityRefusal.quantityShort(trigger.quantity()-group.goodsQty());
            default -> ActivityRefusal.of(Reason.UNKNOWN);
        };
    }
    private static void changed(int count) { if(count!=1) unavailable(); }
    private static void unavailable() { throw BizException.of(ErrorCode.ACTIVITY_CHOICE_UNAVAILABLE); }
}
