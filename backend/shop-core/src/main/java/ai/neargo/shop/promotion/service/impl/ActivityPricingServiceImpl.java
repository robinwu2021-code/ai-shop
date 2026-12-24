package ai.neargo.shop.promotion.service.impl;

import ai.neargo.shop.common.time.BusinessCalendar;
import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.CashStepPolicy;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.time.UtcTime;
import ai.neargo.shop.promotion.entity.EntUsage;
import ai.neargo.shop.promotion.entity.PmtActivity;
import ai.neargo.shop.promotion.entity.PmtActivityRule;
import ai.neargo.shop.promotion.entity.PmtEnrollment;
import ai.neargo.shop.promotion.mapper.PmtActivityScopeMapper;
import tools.jackson.databind.ObjectMapper;
import ai.neargo.shop.promotion.entity.PmtActivityAudience;
import ai.neargo.shop.promotion.entity.PmtActivityGoods;
import ai.neargo.shop.promotion.entity.PmtCoupon;
import ai.neargo.shop.promotion.mapper.PromotionMappers.ActivityMapper;
import ai.neargo.shop.promotion.service.ActivityPricingService;
import ai.neargo.shop.promotion.service.impl.ActivityOrderQuota.Counter;
import ai.neargo.shop.promotion.service.impl.ActivityOrderQuota.Request;
import ai.neargo.shop.promotion.service.ActivityCommandDeduplicator;
import ai.neargo.shop.promotion.service.UnifiedOrderActivityPricingService;
import ai.neargo.shop.spi.marketing.ActivityRefusal;
import ai.neargo.shop.spi.marketing.ActivityRefusal.Reason;
import ai.neargo.shop.spi.marketing.CampaignPort;
import ai.neargo.shop.promotion.service.OrderActivityService.Line;
import ai.neargo.shop.promotion.service.OrderActivityService.Offer;
import ai.neargo.shop.promotion.service.OrderActivityService.OnlineOffer;
import ai.neargo.shop.promotion.service.OrderActivityService.Shopper;
import ai.neargo.shop.promotion.service.OrderActivityService.Use;
import ai.neargo.shop.spi.product.GoodsQueryPort;
import ai.neargo.shop.spi.user.MerchantQueryPort;
import ai.neargo.shop.spi.pay.MarketPort;
import org.springframework.transaction.annotation.Propagation;
import ai.neargo.shop.spi.member.MemberQueryPort;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;


@Service
public class ActivityPricingServiceImpl implements ActivityPricingService {

    private static final String TENANT = "MAIN";

    @Autowired private MerchantQueryPort posMerchants;
    @Autowired private MarketPort posMarkets;

    @Override
    public java.util.Set<String> itemOffers(String tenant, List<String> activityNos) {
        return activityMapper.selectList(Wrappers.<PmtActivity>lambdaQuery().eq(PmtActivity::getTenantNo,tenant)
                .in(PmtActivity::getActivityNo,activityNos).orderByAsc(PmtActivity::getActivityNo).last("FOR UPDATE"))
                .stream().filter(a->a.getDraftSnapshot()==null && ("PRICE".equals(a.getBenefitType()) || "GIFT".equals(a.getBenefitType())))
                .map(PmtActivity::getActivityNo).collect(java.util.stream.Collectors.toSet());
    }

    @Override
    public List<String> accountOnly(String tenant, List<String> activityNos) {
        return DataScopeContext.executeWithoutScope(() -> {
            // 新模型活动按人记次数；其余的看有没有限定人群
            var ids = new HashSet<>(activityMapper.selectList(Wrappers.<PmtActivity>lambdaQuery()
                            .eq(PmtActivity::getTenantNo, tenant).in(PmtActivity::getActivityNo, activityNos)
                            .isNotNull(PmtActivity::getDraftSnapshot)).stream()
                    .map(PmtActivity::getActivityNo).toList());
            scopes.audience(activityNos).forEach(r -> ids.add(r.getActivityNo()));
            return activityNos.stream().filter(ids::contains).toList();
        });
    }

    @Override
    @Transactional(value="transactionManager", propagation=Propagation.MANDATORY)
    public Use apply(String tenant, String entity, String store, String orderNo, String subOrderNo,
            String userNo, String currency, String activityNo, long expectedMinor, List<Line> lines) {
        var head = activityMapper.selectOne(Wrappers.<PmtActivity>lambdaQuery()
                .eq(PmtActivity::getTenantNo, tenant).eq(PmtActivity::getActivityNo, activityNo).last("FOR UPDATE"));
        if (head == null || expectedMinor <= 0 || head.getArchivedAt() != null) throw posUnavailable();
        if (head.getDraftSnapshot() != null) {
            if (lines.stream().anyMatch(l->l.quantity()==0)) throw posUnavailable();
            var selected = new CampaignPort.AppliedActivity(activityNo, entity, expectedMinor, 1, 0L, null,
                    head.getName()).atStore(store);
            String usageNo = unifiedOrders.commitPos(userNo, orderNo, selected, currency);
            if (usageNo == null) throw posUnavailable();
            return new Use(usageNo, head.getCurrentVersionNo(),
                    lines.stream().mapToLong(l -> Math.multiplyExact(l.unitPriceMinor(), l.quantity())).toArray(), true);
        }
        var eval = posEvaluate(head, entity, store, userNo, currency, lines).eval();
        if (eval == null || expectedMinor != eval.off()) throw posUnavailable();
        long[] weights = eval.weights(); long off = eval.off(); boolean itemOffer = eval.itemOffer();
        String snapshot = ruleSnapshot(head, eval, entity, currency);
        String version = ActivityCommandDeduplicator.hash(snapshot);
        var taken = quota.reserve(new Request(Counter.MERCHANT, tenant, activityNo, version, head.getName(), null, userNo,
                orderNo, subOrderNo, entity, store, currency, 1, off, 0L, off, EntUsage.POS_ORDER, snapshot, true));
        return new Use(taken.usageNo(), version, weights, !itemOffer);
    }

    /** 这一刻的规则全文；它的摘要就是老模型活动的版本号，试算与占用都从这里取 */
    private String ruleSnapshot(PmtActivity head, PosEval eval, String entity, String currency) {
        return snapshotJson.writeValueAsString(java.util.Arrays.asList(head.getTriggerType(),head.getTriggerAmount(),
                head.getTriggerQty(),head.getBenefitType(),head.getBenefitAmount(),head.getBenefitQty(),head.getBenefitRef(),
                currency,eval.goodsScopes().stream().map(s -> List.of(s.getScopeType(),s.getRefNo())).toList(),eval.rules(),
                head.getScheduleType(),UtcTime.millis(head.getStartAt()),UtcTime.millis(head.getEndAt()),
                head.getScheduleRule(),eval.market().timeZone(),
                entity,head.getStoreNo(),head.getQuota(),head.getBudgetAmount(),
                eval.audience().stream().map(r->java.util.Arrays.asList(r.getAudienceType(),r.getAudienceValue(),r.getRuleSnapshot())).toList()));
    }

    private static BizException posUnavailable() { return BizException.of(ErrorCode.ACTIVITY_CHOICE_UNAVAILABLE); }

    /** 柜台求值的结果与留痕要用的规则事实 */
    private record PosEval(long off, long[] weights, boolean itemOffer, MarketPort.MarketBrief market,
            List<PmtActivityAudience> audience, List<PmtActivityGoods> goodsScopes,
            List<ai.neargo.shop.promotion.dto.ActivityVOs.RuleItem> rules) {}

    /** 用得上给 {@code eval}，用不上给 {@code refusal} */
    private record PosJudged(PosEval eval, ActivityRefusal refusal) {
        static PosJudged refused(Reason reason) { return new PosJudged(null, ActivityRefusal.of(reason)); }
    }

    /**
     * 商家活动在这一车上减多少：{@link #apply}（扣量）与 {@link #evaluate}（只读）共用。用不上时给出原因。
     * 减额向下取到币种的步长（台币整元，TDD-试算与报价统一 §3.1）：单品类逐件取，整单类取合计。
     */
    private PosJudged posEvaluate(PmtActivity head, String entity, String store, String userNo, String currency,
            List<Line> lines) {
        return posEvaluate(head, entity, store, userNo, currency, lines, false);
    }

    private MarketPort.MarketBrief market(String entity, String currency) {
        return posMarkets.find(posMerchants.marketOf(entity)).filter(m -> m.enabled() && currency.equals(m.currency()))
                .orElse(null);
    }

    /** @param giftsApart 赠品另加：件数是付钱的件数（线上）。为假时赠品算在件数里（柜台） */
    private PosJudged posEvaluate(PmtActivity head, String entity, String store, String userNo, String currency,
            List<Line> lines, boolean giftsApart) {
        String activityNo = head.getActivityNo();
        var market = market(entity, currency);
        if (market == null) return PosJudged.refused(Reason.UNKNOWN);
        long step = CashStepPolicy.step(currency, market.currencyScale());
        var audience = scopes.audience(List.of(activityNo));
        if (!PmtActivity.OWNER_MERCHANT.equals(head.getOwner())) return PosJudged.refused(Reason.UNKNOWN);
        if (!entity.equals(head.getEntityNo()) || head.getStoreNo() != null && !store.equals(head.getStoreNo())) {
            return PosJudged.refused(Reason.STORE_NOT_INCLUDED);
        }
        // 名额、预算用完的活动会自动结束，先说用完，比「已结束」说得清
        if (!head.hasQuotaLeft()) return PosJudged.refused(Reason.QUOTA_USED_UP);
        if (!head.hasBudgetLeft()) return PosJudged.refused(Reason.BUDGET_SHORT);
        var inactive = head.inactiveReason(System.currentTimeMillis(), ZoneId.of(market.timeZone()));
        if (inactive != null) return PosJudged.refused(inactive);
        if (!audienceHits(audience, entity, userNo)) {
            return PosJudged.refused(userNo == null ? Reason.MEMBER_REQUIRED : Reason.CUSTOMER_NOT_ELIGIBLE);
        }
        var goodsScopes = scopes.goods(List.of(activityNo));
        var rules = scopes.rules(activityNo).stream().map(ActivityServiceImpl::readParams).toList();
        long[] weights = new long[lines.size()];
        var goods = new ArrayList<CampaignPort.GoodsLine>();
        boolean itemOffer = PmtActivity.BENEFIT_GIFT.equals(head.getBenefitType())
                || PmtActivity.BENEFIT_PRICE.equals(head.getBenefitType());
        var priced = limitedPrice(head) ? pricedGoods(goodsScopes, lines) : Set.<String>of();
        for (int i = 0; i < lines.size(); i++) {
            var l = lines.get(i);
            if (l.goodsNo().isEmpty() || !goodsScopes.isEmpty() && goodsScopes.stream().noneMatch(s ->
                    PmtActivityGoods.ALL.equals(s.getScopeType())
                    || PmtActivityGoods.GOODS.equals(s.getScopeType()) && l.goodsNo().equals(s.getRefNo())
                    || PmtActivityGoods.CATEGORY.equals(s.getScopeType()) && s.getRefNo().equals(l.categoryNo()))) continue;
            if (rules.stream().anyMatch(r -> "CONDITION".equals(r.kind()) && "GOODS".equals(r.type())
                    && !r.goodsNos().contains(l.goodsNo()))) continue;
            long amount = Math.multiplyExact(l.unitPriceMinor(), l.quantity());
            goods.add(new CampaignPort.GoodsLine(l.goodsNo(), amount, l.quantity()));
            weights[i] = switch (head.getBenefitType()) {
                case "PRICE" -> priced.contains(l.goodsNo())
                        ? Math.multiplyExact(CashStepPolicy.floor(Math.max(0L,l.unitPriceMinor()-nz(head.getBenefitAmount())),step),l.quantity()) : 0;
                case "GIFT" -> "QTY".equals(head.getTriggerType()) && (head.getBenefitRef()==null || head.getBenefitRef().equals(l.goodsNo()))
                        && nz(head.getTriggerQty()) > 0 && nz(head.getBenefitQty()) > 0
                        ? Math.multiplyExact(CashStepPolicy.floor(l.unitPriceMinor(),step), (long) giftQty(head, l.quantity(), giftsApart)) : 0;
                default -> amount;
            };
        }
        long base = goods.stream().mapToLong(CampaignPort.GoodsLine::amount).sum();
        var group = new CampaignPort.MerchantAmount(entity, base, goods.stream().mapToInt(CampaignPort.GoodsLine::qty).sum(), store, goods, false);
        long off;
        if (itemOffer) off = java.util.Arrays.stream(weights).sum();
        else if ("CUT".equals(head.getBenefitType()) && cutTriggerHits(head, group)) off = Math.min(base,nz(head.getBenefitAmount()));
        else if ("COMBO".equals(head.getBenefitType())) {
            var combo = comboHit(head,group);
            off = combo == null || combo.points() != 0 ? 0 : combo.off();
        } else off = 0;
        off = CashStepPolicy.floor(off, step);
        if (off <= 0) return new PosJudged(null, nothingOff(head, group, rules, priced));
        // 预算不够这一单减的，等同不可用（建单时期望金额 = off，与原来「预算 < 期望金额」同判）
        if (head.budgetLeft() < off) return PosJudged.refused(Reason.BUDGET_SHORT);
        return new PosJudged(new PosEval(off, weights, itemOffer, market, audience, goodsScopes, rules), null);
    }

    /** 活动在用、这位顾客也能用，这一车却减不到：没有参加的货、没到门槛、还是没有可减的 */
    private static ActivityRefusal nothingOff(PmtActivity head, CampaignPort.MerchantAmount group,
            List<ai.neargo.shop.promotion.dto.ActivityVOs.RuleItem> rules, Set<String> priced) {
        if (group.lines().isEmpty()) return ActivityRefusal.of(Reason.GOODS_NOT_ELIGIBLE);
        var shortOf = switch (head.getBenefitType() == null ? "" : head.getBenefitType()) {
            case PmtActivity.BENEFIT_PRICE -> !limitedPrice(head) ? ActivityRefusal.of(Reason.UNKNOWN)
                    : group.lines().stream().noneMatch(l -> priced.contains(l.goodsNo()))
                            ? ActivityRefusal.of(Reason.GOODS_NOT_ELIGIBLE) : null;
            case PmtActivity.BENEFIT_GIFT -> giftShort(head, group);
            case PmtActivity.BENEFIT_CUT -> cutShort(head, group);
            // 送积分的组合柜台不支持
            case PmtActivity.BENEFIT_COMBO -> rules.stream().anyMatch(r -> "BENEFIT".equals(r.kind())
                    && "POINTS".equals(r.type())) ? ActivityRefusal.of(Reason.UNKNOWN)
                    : comboShort(rules, group.goodsAmount(), group.goodsQty());
            default -> ActivityRefusal.of(Reason.UNKNOWN);
        };
        return shortOf != null ? shortOf : ActivityRefusal.of(Reason.NO_REDUCTION);
    }

    /** 买赠按行算：差几件看件数最多的那一行 */
    private static ActivityRefusal giftShort(PmtActivity head, CampaignPort.MerchantAmount group) {
        if (!PmtActivity.TRIGGER_QTY.equals(head.getTriggerType()) || nz(head.getTriggerQty()) <= 0
                || nz(head.getBenefitQty()) <= 0) return ActivityRefusal.of(Reason.UNKNOWN);
        var most = group.lines().stream()
                .filter(l -> head.getBenefitRef() == null || head.getBenefitRef().equals(l.goodsNo()))
                .mapToInt(CampaignPort.GoodsLine::qty).max();
        if (most.isEmpty()) return ActivityRefusal.of(Reason.GOODS_NOT_ELIGIBLE);
        int missing = head.getTriggerQty() + head.getBenefitQty() - most.getAsInt();
        return missing > 0 ? ActivityRefusal.quantityShort(missing) : null;
    }

    /** 买 N 送 M 送几件 */
    private static int giftQty(PmtActivity head, int quantity, boolean giftsApart) {
        int buy = head.getTriggerQty(), free = head.getBenefitQty();
        return Math.multiplyExact(quantity / (giftsApart ? buy : buy + free), free);
    }

    // ------------------------------------------------------------------ 线上下单（TDD-试算与报价统一 §6.8）

    /** 绕开数据域：下单的会话是买家，活动按商家登记，不绕就一个都查不到（见 {@link #live}） */
    @Override
    public List<OnlineOffer> onlineOffers(Shopper shopper, List<Line> lines) {
        return DataScopeContext.executeWithoutScope(() -> {
            var out = new ArrayList<OnlineOffer>();
            for (var head : runningHeads(shopper.tenantNo(), shopper.entityNo(), shopper.storeNo())) {
                if (head.getDraftSnapshot() != null) continue;
                var eval = onlineEvaluate(head, shopper, lines);
                if (eval != null && eval.off() > 0) out.add(merchantOffer(head, eval, shopper, lines));
            }
            var market = market(shopper.entityNo(), shopper.currency());
            if (market == null) return out;
            long step = CashStepPolicy.step(shopper.currency(), market.currencyScale());
            var group = group(shopper, lines);
            for (var hit : platformHits(group, System.currentTimeMillis())) {
                var offer = platformOffer(hit, step, lines);
                if (offer != null) out.add(offer);
            }
            // 新模型的整单活动按整单商品额算，有行让出就用不上（占用时按整张子单重算，见 UnifiedOrderActivityPricingServiceImpl）
            if (unifiedOrders != null && lines.stream().allMatch(l -> l.quantity() > 0)) {
                for (var hit : unifiedOrders.candidates(shopper.userNo(), List.of(group))) {
                    long off = CashStepPolicy.floor(hit.amountMinor(), step);
                    if (off > 0) out.add(new OnlineOffer(new Offer(hit.activityNo(), hit.name(), off, amounts(lines), true),
                            0, null, List.of()));
                }
            }
            return out;
        });
    }

    @Override
    @Transactional(value="transactionManager", propagation=Propagation.MANDATORY)
    public Use applyOnline(Shopper shopper, String payGroupNo, String storeOrderNo, String activityNo, long expectedMinor,
            List<Line> lines) {
        return DataScopeContext.executeWithoutScope(() -> {
            var head = activityMapper.selectOne(Wrappers.<PmtActivity>lambdaQuery()
                    .eq(PmtActivity::getTenantNo, shopper.tenantNo()).eq(PmtActivity::getActivityNo, activityNo)
                    .last("FOR UPDATE"));
            if (head == null || expectedMinor <= 0 || head.getArchivedAt() != null) throw posUnavailable();
            if (head.getDraftSnapshot() != null) {
                String usageNo = unifiedOrders.commitOnline(shopper.userNo(), payGroupNo, new CampaignPort.AppliedActivity(
                        activityNo, shopper.entityNo(), expectedMinor, 1, 0L, null, head.getName()).atStore(shopper.storeNo()),
                        shopper.currency());
                if (usageNo == null) throw posUnavailable();
                return new Use(usageNo, head.getCurrentVersionNo(), amounts(lines), true);
            }
            return PmtActivity.OWNER_PLATFORM.equals(head.getOwner())
                    ? applyPlatform(head, shopper, payGroupNo, storeOrderNo, expectedMinor, lines)
                    : applyMerchant(head, shopper, payGroupNo, storeOrderNo, expectedMinor, lines);
        });
    }

    private Use applyMerchant(PmtActivity head, Shopper shopper, String payGroupNo, String storeOrderNo, long expectedMinor,
            List<Line> lines) {
        var eval = onlineEvaluate(head, shopper, lines);
        if (eval == null || expectedMinor != eval.off()) throw posUnavailable();
        String snapshot = ruleSnapshot(head, eval, shopper.entityNo(), shopper.currency());
        String version = ActivityCommandDeduplicator.hash(snapshot);
        // 送的东西不是减的钱，记 0；占的预算照实记
        long amount = PmtActivity.BENEFIT_GIFT.equals(head.getBenefitType()) ? 0 : eval.off();
        var taken = quota.reserve(new Request(Counter.MERCHANT, shopper.tenantNo(), head.getActivityNo(), version,
                head.getName(), null, shopper.userNo(), payGroupNo, storeOrderNo, shopper.entityNo(), shopper.storeNo(),
                shopper.currency(), 1, amount, 0L, eval.off(), PmtCoupon.REDEEM_ORDER, snapshot, true));
        return new Use(taken.usageNo(), version, eval.weights(), !eval.itemOffer());
    }

    private Use applyPlatform(PmtActivity head, Shopper shopper, String payGroupNo, String storeOrderNo, long expectedMinor,
            List<Line> lines) {
        var market = market(shopper.entityNo(), shopper.currency());
        if (market == null) throw posUnavailable();
        long step = CashStepPolicy.step(shopper.currency(), market.currencyScale());
        var hit = platformHits(group(shopper, lines), System.currentTimeMillis()).stream()
                .filter(h -> head.getActivityNo().equals(h.activity().getActivityNo())).map(h -> platformOffer(h, step, lines))
                .filter(java.util.Objects::nonNull).findFirst().orElseThrow(ActivityPricingServiceImpl::posUnavailable);
        if (hit.offer().amountMinor() != expectedMinor) throw posUnavailable();
        var taken = quota.reserve(new Request(Counter.PLATFORM, shopper.tenantNo(), head.getActivityNo(), null, head.getName(),
                hit.enrollmentNo(), shopper.userNo(), payGroupNo, storeOrderNo, shopper.entityNo(), shopper.storeNo(),
                shopper.currency(), 1, expectedMinor, hit.platformMinor(), hit.platformMinor(), PmtCoupon.REDEEM_ORDER,
                null, true));
        return new Use(taken.usageNo(), null, hit.offer().weights(), true);
    }

    /** 用不上返回 null，不带原因：原因里「差几件」是按柜台的件数（含赠品）算的 */
    private PosEval onlineEvaluate(PmtActivity head, Shopper shopper, List<Line> lines) {
        return posEvaluate(head, shopper.entityNo(), shopper.storeNo(), shopper.userNo(), shopper.currency(), lines, true).eval();
    }

    private OnlineOffer merchantOffer(PmtActivity head, PosEval eval, Shopper shopper, List<Line> lines) {
        var gifts = new ArrayList<Integer>();
        if (PmtActivity.BENEFIT_GIFT.equals(head.getBenefitType())) {
            for (int i = 0; i < lines.size(); i++) {
                gifts.add(eval.weights()[i] > 0 ? giftQty(head, lines.get(i).quantity(), true) : 0);
            }
        }
        return new OnlineOffer(new Offer(head.getActivityNo(), head.getName(), eval.off(), eval.weights(), !eval.itemOffer(),
                ActivityCommandDeduplicator.hash(ruleSnapshot(head, eval, shopper.entityNo(), shopper.currency())),
                limitedPrice(head)), 0, null, gifts);
    }

    /** 平台活动：减额取到步长；平台出的那份也取到步长，零头归商家。减 0 返回空 */
    private static OnlineOffer platformOffer(PlatformHit hit, long step, List<Line> lines) {
        long off = CashStepPolicy.floor(hit.off(), step);
        if (off <= 0) return null;
        long[] weights = lines.stream().mapToLong(l -> hit.goods().contains(l.goodsNo())
                ? Math.multiplyExact(l.unitPriceMinor(), l.quantity()) : 0).toArray();
        return new OnlineOffer(new Offer(hit.activity().getActivityNo(), hit.activity().getName(), off, weights, true),
                CashStepPolicy.floor(platformShare(hit.activity(), off), step), hit.enrollmentNo(), List.of());
    }

    private static CampaignPort.MerchantAmount group(Shopper shopper, List<Line> lines) {
        var goods = lines.stream().filter(l -> l.quantity() > 0).map(l -> new CampaignPort.GoodsLine(l.goodsNo(),
                Math.multiplyExact(l.unitPriceMinor(), l.quantity()), l.quantity())).toList();
        return new CampaignPort.MerchantAmount(shopper.entityNo(), goods.stream().mapToLong(CampaignPort.GoodsLine::amount).sum(),
                goods.stream().mapToInt(CampaignPort.GoodsLine::qty).sum(), shopper.storeNo(), goods, false);
    }

    private static long[] amounts(List<Line> lines) {
        return lines.stream().mapToLong(l -> Math.multiplyExact(l.unitPriceMinor(), l.quantity())).toArray();
    }

    // ------------------------------------------------------------------ 柜台试算

    @Override
    public Offer evaluate(String tenant, String entity, String store,
            String userNo, String currency, String activityNo, List<Line> lines) {
        return judge(tenant, entity, store, userNo, currency, activityNo, lines).offer();
    }

    @Override
    public ActivityRefusal refusal(String tenant, String entity, String store,
            String userNo, String currency, String activityNo, List<Line> lines) {
        return judge(tenant, entity, store, userNo, currency, activityNo, lines).refusal();
    }

    /** 用得上给 {@code offer}，用不上给 {@code refusal} */
    private record Judged(Offer offer, ActivityRefusal refusal) {
        static Judged refused(Reason reason) { return new Judged(null, ActivityRefusal.of(reason)); }
    }

    private Judged judge(String tenant, String entity, String store,
            String userNo, String currency, String activityNo, List<Line> lines) {
        var head = activityMapper.selectOne(Wrappers.<PmtActivity>lambdaQuery()
                .eq(PmtActivity::getTenantNo, tenant).eq(PmtActivity::getActivityNo, activityNo));
        if (head == null) return Judged.refused(Reason.UNKNOWN);
        if (head.getArchivedAt() != null) return Judged.refused(Reason.ENDED);
        if (head.getDraftSnapshot() != null) {
            // 新模型的整单活动：按整单商品额算，与单品活动不同用（建单时同判，见 apply）
            if (lines.stream().anyMatch(l -> l.quantity() == 0)) return Judged.refused(Reason.LINES_HAVE_ITEM_OFFER);
            long[] amounts = lines.stream().mapToLong(l -> Math.multiplyExact(l.unitPriceMinor(), l.quantity())).toArray();
            var quoted = unifiedOrders.quotePos(userNo, activityNo, new CampaignPort.MerchantAmount(entity,
                    java.util.Arrays.stream(amounts).sum(), lines.stream().mapToInt(Line::quantity).sum(), store), currency);
            return quoted.refusal() != null ? new Judged(null, quoted.refusal()) : new Judged(new Offer(activityNo,
                    head.getName(), quoted.off(), amounts, true, head.getCurrentVersionNo()), null);
        }
        var judged = posEvaluate(head, entity, store, userNo, currency, lines);
        var eval = judged.eval();
        return eval == null ? new Judged(null, judged.refusal()) : new Judged(new Offer(
                activityNo, head.getName(), eval.off(), eval.weights(), !eval.itemOffer(),
                ActivityCommandDeduplicator.hash(ruleSnapshot(head, eval, entity, currency)), limitedPrice(head)), null);
    }

    @Override
    public List<String> running(String tenant, String entity, String store) {
        return runningHeads(tenant, entity, store).stream().map(PmtActivity::getActivityNo).toList();
    }

    @Override
    public List<String> limitedPrices(String tenant, String entity, String store) {
        return runningHeads(tenant, entity, store).stream().filter(ActivityPricingServiceImpl::limitedPrice)
                .map(PmtActivity::getActivityNo).toList();
    }

    private List<PmtActivity> runningHeads(String tenant, String entity, String store) {
        return activityMapper.selectList(Wrappers.<PmtActivity>lambdaQuery().eq(PmtActivity::getTenantNo, tenant)
                .eq(PmtActivity::getEntityNo, entity).eq(PmtActivity::getStatus, PmtActivity.RUNNING)
                .isNull(PmtActivity::getArchivedAt)
                .and(w -> w.isNull(PmtActivity::getStoreNo).or().eq(PmtActivity::getStoreNo, store))
                .orderByAsc(PmtActivity::getActivityNo));
    }

    /**
     * 是不是限时特价。线上取价与柜台单品优惠都问这里，同一个活动两边才认得一样。
     *
     * <p>★ <b>团购的成团价不是限时特价</b>（2026-09-18）：两者的优惠都是 {@code BENEFIT_PRICE}，只有触发分得开。
     * 不判触发的话，商家建一个团购活动会让所有人按成团价买到，而价照样算得出、订单照样成，对账时才看得出每一单都少收了钱。
     * 成团价只在团里生效，由开团那条链（pmt_group）自己算。
     */
    private static boolean limitedPrice(PmtActivity a) {
        return PmtActivity.BENEFIT_PRICE.equals(a.getBenefitType()) && a.getDraftSnapshot() == null
                && !PmtActivity.TRIGGER_GROUP.equals(a.getTriggerType());
    }

    /**
     * 这一车里哪些货按特价卖，与线上取价同一口径：只认点了名的货；多规格商品不给——特价一件商品只有一个价，
     * 大小规格会被拉成同一个价。
     */
    private Set<String> pricedGoods(List<PmtActivityGoods> goodsScopes, List<Line> lines) {
        var inCart = lines.stream().map(Line::goodsNo).collect(Collectors.toSet());
        var named = goodsScopes.stream().filter(s -> PmtActivityGoods.GOODS.equals(s.getScopeType()))
                .map(PmtActivityGoods::getRefNo).filter(inCart::contains)
                .collect(Collectors.toCollection(HashSet::new));
        if (named.isEmpty() || products == null) return named;
        var specs = products.getObject().skuCounts(named);
        named.removeIf(no -> specs.getOrDefault(no, 1) > 1);
        return named;
    }

    /** 商品有几个规格。用到时才取：商品取价要问会员营销，两边直接注入会成环。setter 注入：切片测试里没有它时不过滤 */
    private ObjectProvider<GoodsQueryPort> products;

    @Autowired
    public void setProducts(ObjectProvider<GoodsQueryPort> products) {
        this.products = products;
    }

    @Autowired
    private ObjectMapper snapshotJson;

    private static final org.slf4j.Logger log =
            org.slf4j.LoggerFactory.getLogger(ActivityPricingServiceImpl.class);

    private static ZoneId marketZone() {
        return BusinessCalendar.current().zone();
    }

    private final ActivityMapper activityMapper;
    /** 商家活动的商品、人群、组合规则：按当前发布版本读（TDD-会员营销库收敛 P6-R2） */
    private final MerchantActivityScopes scopes;
    private final MemberQueryPort memberPort;
    /** 占名额、记使用记录、取消退回都在这里（会员营销库） */
    private final ActivityOrderQuota quota;
    private final MarketingCurrency currencies;

    private UnifiedOrderActivityPricingService unifiedOrders;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setUnifiedOrders(UnifiedOrderActivityPricingService unifiedOrders) {
        this.unifiedOrders = unifiedOrders;
    }

    /**
     * 平台活动的报名单与报名的货（P3）。setter 注入：切片测试里没有它们时，平台活动不参与算价，
     * 其余行为与加这一段之前逐字相同。
     */
    private ai.neargo.shop.promotion.mapper.PromotionMappers.EnrollmentMapper enrollmentMapper;
    private PmtActivityScopeMapper enrollmentScopes;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setEnrollmentMappers(ai.neargo.shop.promotion.mapper.PromotionMappers.EnrollmentMapper enrollmentMapper,
                                     PmtActivityScopeMapper enrollmentScopes) {
        this.enrollmentMapper = enrollmentMapper;
        this.enrollmentScopes = enrollmentScopes;
    }

    public ActivityPricingServiceImpl(ActivityMapper activityMapper,
                                      MerchantActivityScopes scopes,
                                      MemberQueryPort memberPort,
                                      ActivityOrderQuota quota,
                                      MarketingCurrency currencies) {
        this.quota = quota;
        this.currencies = currencies;
        this.activityMapper = activityMapper;
        this.scopes = scopes;
        this.memberPort = memberPort;
    }

    @Override
    public CampaignPort.Discount autoDiscount(String userNo,
                                              List<CampaignPort.MerchantAmount> groups) {
        // 与顾客「一个都没选」同一条路：每家店取最优（CampaignPort.pick 里写着取法）
        return CampaignPort.pick(candidates(userNo, groups), java.util.Map.of());
    }

    /**
     * 商品页的活动标签。<b>只列全主体的</b>（门店级活动要知道顾客在哪家店下单，商品页不知道）；
     * 只列减钱类（满额减 / 满件减 / 无门槛减）—— 组合、特价、买赠各有各的露出。
     */
    @Override
    public List<CampaignPort.ActivityTag> activityTags(String merchantNo) {
        List<CampaignPort.ActivityTag> out = new ArrayList<>();
        if (merchantNo == null) {
            return out;
        }
        for (PmtActivity a : live(merchantNo, null, System.currentTimeMillis())) {
            if (!PmtActivity.BENEFIT_CUT.equals(a.getBenefitType())) {
                continue;
            }
            String trig = a.getTriggerType() == null ? PmtActivity.TRIGGER_NONE : a.getTriggerType();
            if (!PmtActivity.TRIGGER_NONE.equals(trig) && !PmtActivity.TRIGGER_AMOUNT.equals(trig)
                    && !PmtActivity.TRIGGER_QTY.equals(trig)) {
                continue;
            }
            boolean newOnly = scopes.audience(List.of(a.getActivityNo())).stream().anyMatch(r -> PmtActivityAudience.NON_MEMBER.equals(r.getAudienceType()));
            out.add(new CampaignPort.ActivityTag(a.getActivityNo(), a.getName(), nz(a.getBenefitAmount()),
                    PmtActivity.TRIGGER_AMOUNT.equals(trig) ? nz(a.getTriggerAmount()) : 0L,
                    PmtActivity.TRIGGER_QTY.equals(trig) && a.getTriggerQty() != null ? a.getTriggerQty() : 0,
                    newOnly));
        }
        return out;
    }

    /**
     * 每家店命中的<b>全部</b>活动（优惠券全链路梳理 批 2）。
     *
     * <p>此前这里只算出每家店「最优的那一个」—— 顾客没法说「这家店的满减我不要」。
     * 现在先列全、再由 {@link CampaignPort#pick} 按选择（或默认最优）挑一个。
     * 候选的顺序就是原来比较的顺序（本店活动在前、平台活动在后），
     * 所以没人选的时候挑出来的与改造前一模一样。
     *
     * <p>只送积分、不减钱的组合（金额 0）也列进来：没有别的活动时它照样生效。
     */
    @Override
    public List<CampaignPort.AppliedActivity> candidates(String userNo,
                                                         List<CampaignPort.MerchantAmount> groups) {
        List<CampaignPort.AppliedActivity> out = new ArrayList<>();
        if (groups == null || groups.isEmpty()) {
            return out;
        }
        long now = System.currentTimeMillis();
        for (CampaignPort.MerchantAmount g : groups) {
            for (PmtActivity a : live(g.merchantNo(), g.storeNo(), now)) {
                if (PmtActivity.BENEFIT_COMBO.equals(a.getBenefitType())) {
                    if (!audienceHits(a, g.merchantNo(), userNo)) {
                        continue;
                    }
                    ComboHit h = comboHit(a, g);
                    if (h != null && (g.pointsRewardsEnabled() || h.points() == 0)
                            && (h.off() > 0 || h.points() > 0)) {
                        // 预算只剩一部分时按剩余封顶（理由见下面减钱那一支）
                        out.add(new CampaignPort.AppliedActivity(a.getActivityNo(), g.merchantNo(),
                                Math.min(h.off(), a.budgetLeft()), 1, 0L, null, a.getName()).atStore(g.storeNo()));
                    }
                    continue;
                }
                if (!PmtActivity.BENEFIT_CUT.equals(a.getBenefitType())
                        || !cutTriggerHits(a, g) || !audienceHits(a, g.merchantNo(), userNo)) {
                    continue;
                }
                // 减不能超过商品额：券那边同一条规矩，否则会减出负数
                long off = Math.min(nz(a.getBenefitAmount()), g.goodsAmount());
                /*
                 * 也不能超过剩余预算：预算剩 4 元时照减 6 元，扣预算那条带条件的 UPDATE 会拒掉这一单，
                 * 而活动看起来还「有预算」—— 之后每一单都减、每一单都扣不进去，预算形同虚设。
                 * 按剩余封顶，最后一单正好把预算用完，活动随之结束。
                 */
                off = Math.min(off, a.budgetLeft());
                if (off > 0) {
                    out.add(new CampaignPort.AppliedActivity(a.getActivityNo(), g.merchantNo(),
                            off, 1, 0L, null, a.getName()).atStore(g.storeNo()));
                }
            }
            /*
             * 平台活动（P3）与商家活动**同类取最优**：同样的钱，谁出资不影响买家该减多少。
             * 平台活动只按报名里那几件货的小计判门槛与封顶。
             */
            for (PlatformHit h : platformHits(g, now)) {
                if (h.off() > 0) {
                    out.add(new CampaignPort.AppliedActivity(h.activity().getActivityNo(), g.merchantNo(),
                            h.off(), 1, h.platformMinor(), h.enrollmentNo(), h.activity().getName())
                            .atStore(g.storeNo()));
                }
            }
        }
        if (unifiedOrders != null) out.addAll(unifiedOrders.candidates(userNo, groups));
        return out;
    }

    @Override
    @org.springframework.transaction.annotation.Transactional
    public void release(String orderNo) {
        if (orderNo == null || orderNo.isBlank()) {
            return;
        }
        giveBack(quota.ofOrder(orderNo));
    }

    @Override
    @Transactional
    public void releaseStoreOrder(String orderNo, String storeOrderNo) {
        giveBack(quota.ofOrder(orderNo).stream().filter(u -> storeOrderNo.equals(u.getSubOrderNo())).toList());
    }

    private void giveBack(List<EntUsage> used) {
        // 一次占用可能有两行（平台、商家各出一份），按占用退。活动号排序：多张单同时取消时加锁顺序一致
        Map<String, EntUsage> uses = new TreeMap<>();
        for (EntUsage u : used) {
            uses.putIfAbsent(u.getActivityNo() + "|" + u.getOperationNo(), u);
        }
        for (EntUsage u : uses.values()) {
            if (unifiedOrders != null) unifiedOrders.checkReturnable(u);
            quota.reverse(u.getTenantNo(), u.getOperationNo());
        }
    }

    @Override
    public java.util.List<CampaignPort.AppliedDiscount> appliedOf(String orderNo) {
        if (orderNo == null || orderNo.isBlank()) {
            return java.util.List.of();
        }
        // 名字取用的时候那一个。只送积分的组合也有一行（减 0），那不是「优惠依据」，不列
        return quota.recordsOf(orderNo).stream()
                .filter(u -> u.getAmount() > 0 && u.getTitle() != null && !u.getTitle().isBlank())
                .map(u -> new CampaignPort.AppliedDiscount(CampaignPort.AppliedDiscount.ACTIVITY, u.getTitle(),
                        u.getAmount(), u.getEntityNo(), u.getFunder()))
                .toList();
    }

    /**
     * 自己组合在这一家上的命中。
     *
     * @param off    买家少付多少（减钱与打折按顺序叠加，不超过作用范围的小计）
     * @param points 付款后额外送的积分
     */
    private record ComboHit(long off, long points) {
    }

    /**
     * 条件全部满足才生效（原型 s11「条件 · 全部满足」）。有「指定商品」时，
     * 件数与金额都按那几件货的小计判、优惠也只作用在它们上；没有就按整家的货。
     * 老调用方不传逐件明细时，带「指定商品」的组合不生效（不退回按整单判）。
     */
    /** 「自己组合」的门槛差多少；都到了为空 */
    private static ActivityRefusal comboShort(List<ai.neargo.shop.promotion.dto.ActivityVOs.RuleItem> items, long amount,
            int qty) {
        for (var r : items) {
            if (!"CONDITION".equals(r.kind())) {
                continue;
            }
            if ("AMOUNT".equals(r.type()) && amount < nz(r.amountMinor())) {
                return ActivityRefusal.amountShort(nz(r.amountMinor()) - amount);
            }
            if ("QTY".equals(r.type()) && qty < nz(r.n())) {
                return ActivityRefusal.quantityShort(nz(r.n()) - qty);
            }
        }
        return null;
    }

    private ComboHit comboHit(PmtActivity a, CampaignPort.MerchantAmount g) {
        List<PmtActivityRule> rules = scopes.rules(a.getActivityNo());
        var items = rules.stream().map(ActivityServiceImpl::readParams).toList();
        long amount = g.goodsAmount();
        int qty = g.goodsQty();
        var scope = items.stream().filter(r -> "CONDITION".equals(r.kind()) && "GOODS".equals(r.type()))
                .findFirst().orElse(null);
        if (scope != null) {
            if (g.lines() == null || g.lines().isEmpty()) {
                return null;
            }
            java.util.Set<String> goods = new java.util.HashSet<>(scope.goodsNos() == null ? List.of() : scope.goodsNos());
            amount = 0L;
            qty = 0;
            for (CampaignPort.GoodsLine l : g.lines()) {
                if (goods.contains(l.goodsNo())) {
                    amount += l.amount();
                    qty += l.qty();
                }
            }
            if (amount <= 0) {
                return null;
            }
        }
        if (comboShort(items, amount, qty) != null) {
            return null;
        }
        long off = 0L;
        long points = 0L;
        for (var r : items) {
            if (!"BENEFIT".equals(r.kind())) {
                continue;
            }
            switch (r.type()) {
                case "CUT" -> off += Math.min(nz(r.amountMinor()), amount - off);
                case "PERCENT" -> {
                    long cut = (amount - off) * (10_000 - (r.bp() == null ? 10_000 : r.bp())) / 10_000;
                    off += Math.min(cut, nz(r.capMinor()));
                }
                case "POINTS" -> points += r.n() == null ? 0 : r.n();
                default -> { }
            }
        }
        return new ComboHit(Math.max(0, Math.min(off, amount)), points);
    }

    @Override
    public long bonusPoints(String orderNo, String merchantNo) {
        if (orderNo == null) {
            return 0L;
        }
        List<String> promos = quota.ofOrder(orderNo).stream().filter(u -> merchantNo.equals(u.getEntityNo()))
                .map(EntUsage::getActivityNo).distinct().toList();
        long total = 0L;
        for (String activityNo : promos) {
            total += scopes.rules(activityNo).stream()
                    .filter(r -> "BENEFIT".equals(r.getKind()) && "POINTS".equals(r.getRuleType()))
                    .map(ActivityServiceImpl::readParams)
                    .mapToLong(r -> r.n() == null ? 0 : r.n()).sum();
        }
        return total;
    }

    /**
     * 平台活动在这一家上的命中（P3 · 详细设计 §1.6）。
     *
     * @param off           买家这一单少付多少（按报名货的小计封顶）
     * @param platformMinor 其中平台出的部分 = off × 出资比例（向下取整，零头归商家）
     * @param goods         报名的货
     */
    private record PlatformHit(PmtActivity activity, String enrollmentNo, long off, long platformMinor, Set<String> goods) {
    }

    private static long platformShare(PmtActivity a, long off) {
        return off * nz(a.getPlatformShareBp()) / 10_000;
    }

    /**
     * 这家店<b>已通过、还有份数</b>的报名里，此刻在跑的平台活动能减多少。
     *
     * <p>生效范围是报名里的货：门槛按那几件货的小计判（{@code MerchantAmount.lines}）。
     * 老调用方不传逐件明细时这里返回空 —— 平台活动不生效，而不是退回按整单判
     * （那会让「买一件报名的货加一堆别的货」凑够满减）。
     *
     * <p>绕数据域读报名，边界靠 {@code entity_no = 这一单的商家}（买家会话下不绕就恒为空）。
     */
    private List<PlatformHit> platformHits(CampaignPort.MerchantAmount g, long now) {
        if (enrollmentMapper == null || g.lines() == null || g.lines().isEmpty()) {
            return List.of();
        }
        List<ai.neargo.shop.promotion.entity.PmtEnrollment> es = DataScopeContext.executeWithoutScope(() ->
                enrollmentMapper.selectList(Wrappers.<ai.neargo.shop.promotion.entity.PmtEnrollment>lambdaQuery()
                        .eq(ai.neargo.shop.promotion.entity.PmtEnrollment::getEntityNo, g.merchantNo())
                        .eq(ai.neargo.shop.promotion.entity.PmtEnrollment::getStatus,
                                ai.neargo.shop.promotion.entity.PmtEnrollment.APPROVED)
                        .apply("quota_used < quota")));
        List<PlatformHit> out = new ArrayList<>();
        for (var e : es) {
            PmtActivity a = DataScopeContext.executeWithoutScope(() ->
                    activityMapper.selectOne(Wrappers.<PmtActivity>lambdaQuery()
                            .eq(PmtActivity::getActivityNo, e.getActivityNo())
                            .eq(PmtActivity::getOwner, PmtActivity.OWNER_PLATFORM)
                            .last("limit 1")));
            if (a == null || !PmtActivity.BENEFIT_CUT.equals(a.getBenefitType()) || !a.isActiveAt(now, marketZone())) {
                continue;
            }
            var goods = new HashSet<>(DataScopeContext.executeWithoutScope(() ->
                    enrollmentScopes.enrollmentGoods(e.getTenantNo(), e.getEnrollmentNo(), e.getScopeVersionNo())));
            long amount = 0L;
            int qty = 0;
            for (CampaignPort.GoodsLine l : g.lines()) {
                if (goods.contains(l.goodsNo())) {
                    amount += l.amount();
                    qty += l.qty();
                }
            }
            if (amount <= 0) {
                continue;
            }
            CampaignPort.MerchantAmount scoped = new CampaignPort.MerchantAmount(g.merchantNo(), amount, qty, g.storeNo());
            if (!cutTriggerHits(a, scoped)) {
                continue;
            }
            long off = Math.min(nz(a.getBenefitAmount()), amount);
            out.add(new PlatformHit(a, e.getEnrollmentNo(), off, platformShare(a, off), goods));
        }
        return out;
    }

    /**
     * 减钱类活动的门槛判定。<b>三种触发，各判各的字段</b>：
     *
     * <ul>
     *   <li>{@code AMOUNT} —— 满额减，看金额</li>
     *   <li>{@code QTY} —— 满件减，看件数（不含赠品，见 {@code MerchantAmount.goodsQty}）</li>
     *   <li>{@code NONE} —— 无门槛立减，恒命中</li>
     * </ul>
     *
     * <p><b>其余触发一律跳过而不是放行</b>：{@code GOODS × CUT}「买这几件货减 X」
     * 这一侧拿到的是按商家汇总后的金额，没有逐件明细，减在哪一件上无从摊分。
     * 放行的话它会变成一个整单减 —— 商家选了三件货，结果全店都减，且不报错。
     * 存那一侧已在 {@code ActivityServiceImpl.assertSane} 里直接拒绝这个组合。
     */
    private boolean cutTriggerHits(PmtActivity a, CampaignPort.MerchantAmount g) {
        return cutShort(a, g) == null;
    }

    /** 满减的门槛差多少；到了为空，认不得的门槛说不清 */
    private static ActivityRefusal cutShort(PmtActivity a, CampaignPort.MerchantAmount g) {
        return switch (a.getTriggerType() == null ? PmtActivity.TRIGGER_NONE : a.getTriggerType()) {
            case PmtActivity.TRIGGER_AMOUNT -> g.goodsAmount() >= nz(a.getTriggerAmount()) ? null
                    : ActivityRefusal.amountShort(nz(a.getTriggerAmount()) - g.goodsAmount());
            case PmtActivity.TRIGGER_QTY -> nz(a.getTriggerQty()) <= 0 ? ActivityRefusal.of(Reason.UNKNOWN)
                    : g.goodsQty() >= nz(a.getTriggerQty()) ? null
                    : ActivityRefusal.quantityShort(nz(a.getTriggerQty()) - g.goodsQty());
            case PmtActivity.TRIGGER_NONE -> null;
            default -> ActivityRefusal.of(Reason.UNKNOWN);
        };
    }

    @Override
    public Map<String, Long> flashPrices(String userNo, Collection<String> goodsNos) {
        Map<String, Long> out = new HashMap<>();
        flashWinners(userNo, goodsNos).forEach((goodsNo, a) -> out.put(goodsNo, nz(a.getBenefitAmount())));
        return out;
    }

    @Override
    public Map<String, String> flashActivityOf(String userNo, Collection<String> goodsNos) {
        Map<String, String> out = new HashMap<>();
        flashWinners(userNo, goodsNos).forEach((goodsNo, a) -> out.put(goodsNo, a.getActivityNo()));
        return out;
    }

    @Override
    public Map<String, CampaignPort.PriceOffer> flashOffers(String userNo, Collection<String> goodsNos) {
        Map<String, CampaignPort.PriceOffer> out = new HashMap<>();
        flashWinners(userNo, goodsNos).forEach((goodsNo, activity) ->
                out.put(goodsNo, new CampaignPort.PriceOffer(
                        activity.getActivityNo(), nz(activity.getBenefitAmount()))));
        return out;
    }

    /** 每件货此刻胜出的限时特价活动（取最低价）。价与「扣哪个活动的量」共用候选与归属判据。 */
    private Map<String, PmtActivity> flashWinners(String userNo, Collection<String> goodsNos) {
        if (goodsNos == null || goodsNos.isEmpty()) {
            return Map.of();
        }
        Map<String, PmtActivity> out = new HashMap<>();
        Map<String, Boolean> owned = new HashMap<>();
        for (PmtActivity a : liveByGoods(goodsNos, PmtActivity.BENEFIT_PRICE)) {
            if (!limitedPrice(a)) {
                continue;
            }
            if (!audienceHits(a, a.getEntityNo(), userNo)) {
                continue;
            }
            for (String goodsNo : goodsOf(a.getActivityNo())) {
                if (!goodsNos.contains(goodsNo) || !ownedBy(a, goodsNo, owned)) {
                    continue;
                }
                // **取最低价**：与满减「取最优」同一侧 —— 都往对用户有利的方向走
                out.merge(goodsNo, a, (current, candidate) ->
                        nz(candidate.getBenefitAmount()) < nz(current.getBenefitAmount()) ? candidate : current);
            }
        }
        return out;
    }

    @Override
    public Map<String, CampaignPort.GiftRule> giftRules(String userNo, Collection<String> goodsNos) {
        Map<String, CampaignPort.GiftRule> out = new HashMap<>();
        giftWinners(userNo, goodsNos).forEach((goodsNo, a) ->
                out.put(goodsNo, new CampaignPort.GiftRule(
                        nz(a.getTriggerQty()), nz(a.getBenefitQty()), a.getActivityNo())));
        return out;
    }

    @Override
    public Map<String, String> giftActivityOf(String userNo, Collection<String> goodsNos) {
        Map<String, String> out = new HashMap<>();
        giftWinners(userNo, goodsNos).forEach((goodsNo, a) -> out.put(goodsNo, a.getActivityNo()));
        return out;
    }

    /** 每件货此刻胜出的买赠活动（送得最多那个） */
    private Map<String, PmtActivity> giftWinners(String userNo, Collection<String> goodsNos) {
        if (goodsNos == null || goodsNos.isEmpty()) {
            return Map.of();
        }
        Map<String, PmtActivity> out = new HashMap<>();
        Map<String, Boolean> owned = new HashMap<>();
        for (PmtActivity a : liveByGoods(goodsNos, PmtActivity.BENEFIT_GIFT)) {
            if (!audienceHits(a, a.getEntityNo(), userNo)) {
                continue;
            }
            int buyN = nz(a.getTriggerQty());
            int giftM = nz(a.getBenefitQty());
            if (buyN <= 0 || giftM <= 0) {
                continue;
            }
            for (String goodsNo : goodsOf(a.getActivityNo())) {
                if (!goodsNos.contains(goodsNo) || !ownedBy(a, goodsNo, owned)) {
                    continue;
                }
                PmtActivity cur = out.get(goodsNo);
                // 送得最多的那个赢 —— 同样往对用户有利的一侧走
                if (cur == null || giftM > nz(cur.getBenefitQty())) {
                    out.put(goodsNo, a);
                }
            }
        }
        return out;
    }

    @Override
    @Transactional
    public boolean commitItemUsage(String userNo, String orderNo, String activityNo, String merchantNo,
            int qty, long amountMinor) {
        if (orderNo == null || activityNo == null || qty <= 0) {
            return true;
        }
        PmtActivity activity = DataScopeContext.executeWithoutScope(() -> activityMapper.selectOne(
                Wrappers.<PmtActivity>lambdaQuery().eq(PmtActivity::getActivityNo, activityNo)
                        .eq(PmtActivity::getEntityNo, merchantNo)));
        if (activity == null) throw BizException.of(ErrorCode.NOT_FOUND);
        // 优惠在价里，减的钱记 0，不进订单优惠额；占的预算照实记
        return quota.reserve(new Request(Counter.MERCHANT, TENANT, activityNo, null, activity.getName(), null, userNo,
                orderNo, null, merchantNo, null, currencies.of(merchantNo), qty, 0L, 0L, amountMinor,
                PmtCoupon.REDEEM_ORDER, null, false)).held();
    }

    @Override
    @Transactional
    public void commit(String userNo, String orderNo, CampaignPort.Discount discount) {
        if (discount == null || discount.applied().isEmpty()) {
            return;
        }
        // Stable lock ordering across a multi-merchant order avoids cross-activity deadlocks.
        for (CampaignPort.AppliedActivity it : discount.applied().stream()
                .sorted(java.util.Comparator.comparing(CampaignPort.AppliedActivity::activityNo)
                        .thenComparing(a -> a.storeNo() == null ? "" : a.storeNo())).toList()) {
            if (unifiedOrders != null && unifiedOrders.commit(userNo, orderNo, it)) continue;
            /*
             * 占名额并记一行使用记录，金额是算价时的结果，不在这里重算（重算依赖的规则会变）。
             * 没抢到最后一份（或预算装不下）**不抛异常**：订单已经按算价时的金额落库了，这时候翻脸会让用户
             * 付了钱却下不成单。照样留账、标明超发，否则减了的钱在活动效果与对账里都查不到。
             * 平台活动：限量扣在报名单上，平台花掉的钱记到活动预算，按出资方记两行，与子单的
             * discount_platform / discount_merchant 对得上。
             */
            boolean platform = it.enrollmentNo() != null;
            quota.reserve(new Request(platform ? Counter.PLATFORM : Counter.MERCHANT, TENANT, it.activityNo(), null,
                    it.name(), it.enrollmentNo(), userNo, orderNo, null, it.merchantNo(), it.storeNo(),
                    currencies.of(it.merchantNo()), it.qty(), it.amountMinor(), it.platformMinor(),
                    platform ? it.platformMinor() : it.amountMinor(), PmtCoupon.REDEEM_ORDER, null, false));
        }
    }

    /**
     * 这家店此刻在跑的活动。
     *
     * <p>绕开数据域：算价时的会话是**买家**（SELF），而 {@code pmt_activity}
     * 按 entity_no 登记 —— 不绕的话查出来恒为空，表现是「所有活动都不生效」，
     * 而接口成功、日志干净。
     */
    private List<PmtActivity> live(String entityNo, String storeNo, long now) {
        List<PmtActivity> all = DataScopeContext.executeWithoutScope(() ->
                activityMapper.selectList(Wrappers.<PmtActivity>lambdaQuery()
                        .eq(PmtActivity::getEntityNo, entityNo)
                        .eq(PmtActivity::getStatus, PmtActivity.RUNNING)));
        List<PmtActivity> out = new ArrayList<>();
        for (PmtActivity a : all) {
            /*
             * 门店级活动只对那家店生效；全主体活动对谁都生效。
             * **storeNo 为空时只有全主体活动生效** —— 不是「所有门店活动都生效」，
             * 那会让一家店的开业满减减到别家店的单上。
             */
            if (a.getStoreNo() != null && !a.getStoreNo().equals(storeNo)) {
                continue;
            }
            // 预算与限量同等对待：用完的活动不再参与算价（只设预算的长期活动靠这一条才停得下来）
            if (a.getDraftSnapshot() != null || !a.isActiveAt(now, marketZone()) || !a.hasQuotaLeft()
                    || !a.hasBudgetLeft()) {
                continue;
            }
            out.add(a);
        }
        return out;
    }

    /** 按商品反查在跑的活动 —— `idx_pmt_goods_ref` 就是为这条路建的 */
    private List<PmtActivity> liveByGoods(Collection<String> goodsNos, String benefitType) {
        long now = System.currentTimeMillis();
        List<PmtActivityGoods> refs = scopes.goodsReferencing(null, PmtActivityGoods.GOODS, goodsNos);
        List<PmtActivity> out = new ArrayList<>();
        for (String activityNo : refs.stream().map(PmtActivityGoods::getActivityNo)
                .distinct().toList()) {
            PmtActivity a = DataScopeContext.executeWithoutScope(() ->
                    activityMapper.selectOne(Wrappers.<PmtActivity>lambdaQuery()
                            .eq(PmtActivity::getActivityNo, activityNo).last("limit 1")));
            if (a == null || !benefitType.equals(a.getBenefitType())) {
                continue;
            }
            if (a.getDraftSnapshot() != null || !a.isActiveAt(now, marketZone()) || !a.hasQuotaLeft()
                    || !a.hasBudgetLeft()) {
                continue;
            }
            out.add(a);
        }
        return out;
    }

    /** 货的归属（见 {@link #ownedBy}）。setter 注入：切片测试里没有它时不过滤，运行时恒在 */
    private ai.neargo.shop.spi.product.ProductScopeFactsPort productFacts;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setProductFacts(ai.neargo.shop.spi.product.ProductScopeFactsPort productFacts) {
        this.productFacts = productFacts;
    }

    /**
     * 这件货是不是活动主体自己的。
     *
     * <p>保存时已经拦住了别家的货（ActivityServiceImpl#assertGoodsOwned），这里是<b>纵深防御</b>：
     * 库里可能已有拦截之前存下的行，而按货号反查活动不看活动归属 —— A 店一个 ¥0.01 特价
     * 就会改掉 B 店那件货在全平台的价。一次调用内按「主体|货号」缓存。
     */
    private boolean ownedBy(PmtActivity a, String goodsNo, Map<String, Boolean> cache) {
        if (productFacts == null) {
            return true;
        }
        String tenant = a.getTenantNo() == null || a.getTenantNo().isBlank() ? "MAIN" : a.getTenantNo();
        return cache.computeIfAbsent(tenant + "|" + a.getEntityNo() + "|" + goodsNo, k -> a.getEntityNo() != null
                && productFacts.goodsOwned(tenant, a.getEntityNo(), java.util.Set.of(goodsNo)));
    }

    private List<String> goodsOf(String activityNo) {
        return scopes.goods(List.of(activityNo)).stream().map(PmtActivityGoods::getRefNo).toList();
    }

    /**
     * 他在不在这个活动的受众里。
     *
     * <p><b>一行受众都没有 = 对所有人生效</b>。这条默认值让存量活动迁过来之后
     * 行为逐分不变 —— 「空 = 谁都不给」会让所有老活动在上线那一刻集体失效。
     *
     * <p>多行之间是<b>或</b>：受众是「这些人都可以」，不是「必须同时满足」。
     * 与人群里的标签取交集刚好相反 —— 那边是筛人（收窄），这边是圈人（放宽）。
     */
    private boolean audienceHits(PmtActivity a, String entityNo, String userNo) {
        List<PmtActivityAudience> rules = scopes.audience(List.of(a.getActivityNo()));
        return audienceHits(rules,entityNo,userNo);
    }

    private boolean audienceHits(List<PmtActivityAudience> rules,String entityNo,String userNo) {
        if (rules.isEmpty()) {
            return true;
        }
        MemberQueryPort.MemberSnapshot me = memberPort.judge(entityNo, userNo);
        for (PmtActivityAudience r : rules) {
            boolean hit = switch (r.getAudienceType()) {
                case PmtActivityAudience.NON_MEMBER -> !me.member();
                case PmtActivityAudience.LEVEL -> me.member()
                        && r.getAudienceValue().equals(me.level());
                case PmtActivityAudience.SOURCE -> me.member()
                        && r.getAudienceValue().equals(me.source());
                case PmtActivityAudience.TAG -> me.tagNos().contains(r.getAudienceValue());
                // 有快照按快照（发布那一刻的人群），没有的是存量行，按人群此刻的条件（AC-9）
                case PmtActivityAudience.SEGMENT -> r.getRuleSnapshot() != null
                        ? memberPort.matchesRule(entityNo, userNo, r.getRuleSnapshot())
                        : me.segmentNos().contains(r.getAudienceValue());
                default -> false;
            };
            if (hit) {
                return true;
            }
        }
        return false;
    }

    private static long nz(Long v) {
        return v == null ? 0L : v;
    }

    private static int nz(Integer v) {
        return v == null ? 0 : v;
    }
}
