package ai.neargo.shop.promotion.service.impl;

import ai.neargo.shop.promotion.entity.EntTemplate;
import ai.neargo.shop.promotion.entity.PmtActivityScope;
import ai.neargo.shop.promotion.entity.PmtCoupon;
import java.util.List;

/** 一张券发出那一刻的规则，存在 {@code ent_instance.rule_snapshot}。模板之后怎么改都不影响已发出的这张。 */
record CouponRule(String templateNo, String title, String funder, String redeemMode,
                  String benefitMode, Long benefitValue, Long benefitCapMinor, String benefitRef,
                  Long minAmountMinor, Integer minQty, String scopeType, List<String> scopeRefs,
                  /* 2026-12-22 之前发出的券没有记，按主体的市场取 */ String currency,
                  /* 次卡限定的商品；其余类别为空 */ List<String> goodsRefs) {

    static CouponRule of(EntTemplate t, List<PmtActivityScope> scope) {
        String type = scope.getFirst().getScopeKind();
        return new CouponRule(t.getTemplateNo(), t.getTitle(), t.getFunder(), t.getRedeemMode(), t.getBenefitMode(),
                t.getBenefitValue(), t.getBenefitCapMinor(), t.getBenefitRef(), t.getMinAmountMinor(), t.getMinQty(), type,
                PmtCoupon.SCOPE_ALL.equals(type) ? List.of() : refs(scope, type), t.getCurrency(),
                EntTemplate.PAID_CARD.equals(t.getKind()) ? refs(scope, PmtCoupon.SCOPE_GOODS) : null);
    }

    static List<String> refs(List<PmtActivityScope> scope, String kind) {
        return scope.stream().filter(s -> kind.equals(s.getScopeKind())).map(PmtActivityScope::getRefNo).toList();
    }

    /** 只能在这几家店用；空 = 不限 */
    List<String> storeNos() {
        return PmtCoupon.SCOPE_STORE.equals(scopeType) ? scopeRefs : List.of();
    }

    /** 次卡只能用在这几个商品上；空 = 不限 */
    List<String> goodsNos() {
        return goodsRefs == null ? List.of() : goodsRefs;
    }

    /** 下单能减钱、C 端的券形状也表达得了的那两种 */
    static boolean payable(String redeemMode, String benefitMode) {
        return PmtCoupon.REDEEM_ORDER.equals(redeemMode)
                && (PmtCoupon.CASH.equals(benefitMode) || PmtCoupon.PERCENT.equals(benefitMode));
    }

    boolean payable() {
        return payable(redeemMode, benefitMode);
    }
}
