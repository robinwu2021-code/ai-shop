package ai.neargo.shop.promotion.service.impl;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.promotion.dto.CouponVOs.CouponSaveCmd;
import ai.neargo.shop.promotion.entity.PmtCoupon;

/** 建券、改券的缺省值与硬校验。<b>每一条都堵的是「运行时才发现就晚了」的事</b>。 */
final class CouponSaveRules {

    private CouponSaveRules() {
    }

    /** 留空的选项补成缺省值 */
    static CouponSaveCmd normalize(CouponSaveCmd c) {
        return new CouponSaveCmd(c.couponNo(), c.title() == null ? null : c.title().trim(),
                or(c.benefitMode(), PmtCoupon.CASH), nz(c.benefitValue()), c.benefitCapMinor(), c.benefitRef(),
                c.minAmountMinor(), c.minQty(), or(c.scopeType(), PmtCoupon.SCOPE_ALL), c.scopeRefs(), c.scopeDesc(),
                or(c.validityMode(), PmtCoupon.ABSOLUTE), c.startAt(), c.endAt(), c.validDays(),
                or(c.issueMode(), PmtCoupon.ISSUE_TARGETED), or(c.redeemMode(), PmtCoupon.REDEEM_ORDER),
                atLeastOne(c.timesTotal()), c.totalCount(), atLeastOne(c.perUserLimit()), c.budgetMinor());
    }

    /**
     * @param c              已经过 {@link #normalize}
     * @param received       已领张数。发行量不能改到低于它 —— 那等于人为造出「已经超发」，而没有任何补救动作
     * @param issuedExposure 已发出那些张的敞口；未知为 null，按整个发行量估
     */
    static void check(CouponSaveCmd c, int received, Long issuedExposure) {
        if (blank(c.title())) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        switch (c.benefitMode()) {
            case PmtCoupon.PERCENT -> {
                /*
                 * 万分比：8500 = 八五折（顾客付 85%）。
                 *
                 * **下界卡在 1000（一折）而不是 0**：商家想写「88 折」时很容易填成 88，
                 * 而 88 在这个口径里是「顾客付 0.88%」—— 等于白送。两个数看着都像对的，
                 * 差 100 倍。真心想打一折以下的券几乎不存在，误填却很常见，
                 * 所以这里宁可错拒：被拒的商家会来问一句，白送出去的货追不回来。
                 */
                if (c.benefitValue() < 1_000 || c.benefitValue() >= 10_000) {
                    throw BizException.of(ErrorCode.COUPON_RATE_INVALID);
                }
                // 不封顶的折扣券，敞口随订单金额无限放大 —— 只能在核销那一刻去追预算
                if (nz(c.benefitCapMinor()) <= 0) {
                    throw BizException.of(ErrorCode.COUPON_DISCOUNT_CAP_REQUIRED);
                }
            }
            case PmtCoupon.CASH -> {
                if (c.benefitValue() <= 0) {
                    throw BizException.of(ErrorCode.BAD_REQUEST);
                }
            }
            case PmtCoupon.GIFT -> {
                if (blank(c.benefitRef())) {
                    throw BizException.of(ErrorCode.BAD_REQUEST);
                }
            }
            default -> { /* FREE_SHIP 没有额外参数 */ }
        }

        if (PmtCoupon.RELATIVE.equals(c.validityMode())) {
            if (c.validDays() == null || c.validDays() <= 0) {
                throw BizException.of(ErrorCode.BAD_REQUEST);
            }
        } else if (nz(c.startAt()) <= 0 || nz(c.endAt()) <= nz(c.startAt())) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }

        /*
         * **下单抵扣的券，范围只能是全店或指定门店。**
         *
         * 类目券、商品券要在算价时判「这一单里有没有这类商品」，而算价拿到的
         * 只有「哪个商家、多少钱」，没有商品明细（CouponPort.allocate 的签名）。
         * 放行的话，写着「仅限粮油」的券买猫粮照样能用 —— 这正是老模型
         * scope_desc 只是文案带来的那个问题，换个地方重演一遍。
         *
         * 到店核销的券不走算价，所以不受这条限制。
         */
        boolean itemScoped = PmtCoupon.SCOPE_CATEGORY.equals(c.scopeType())
                || PmtCoupon.SCOPE_GOODS.equals(c.scopeType());
        if (itemScoped && PmtCoupon.REDEEM_ORDER.equals(c.redeemMode())) {
            throw BizException.of(ErrorCode.COUPON_SCOPE_UNSUPPORTED);
        }

        Integer total = c.totalCount();
        if (total != null && total < received) {
            throw BizException.of(ErrorCode.COUPON_TOTAL_BELOW_ISSUED);
        }
        // 发行量留空只有定向发放允许：领券中心的券不限量，等于把敞口交给运气
        if (total == null && !PmtCoupon.ISSUE_TARGETED.equals(c.issueMode())) {
            throw BizException.of(ErrorCode.COUPON_TOTAL_COUNT_REQUIRED);
        }

        long budget = nz(c.budgetMinor());
        long exposure = exposure(total, received, issuedExposure,
                maxPerCoupon(c.benefitMode(), c.benefitValue(), c.benefitCapMinor(), c.timesTotal()));
        if (budget > 0 && budget < exposure) {
            /*
             * 文案是「预算不能低于最大敞口（{0} 分）」—— 必须把敞口传进去。
             * 不传的话运营看到的是字面的 `{0}`，而这条错误的全部价值就在那个数：
             * 它告诉运营该把预算提到多少。没有它，这句话等于「不行，我不告诉你为什么」。
             */
            throw BizException.of(ErrorCode.COUPON_BUDGET_BELOW_EXPOSURE, exposure);
        }
    }

    /** 最大敞口 = 已发出的 + 剩余发行量 × 当前单张最大优惠 */
    static long exposure(Integer total, int received, Long issued, long perCoupon) {
        int planned = total == null ? 0 : total;
        if (issued == null) return Math.multiplyExact((long) planned, perCoupon);
        long remaining = total == null ? 0L : planned - received;
        return Math.addExact(issued, Math.multiplyExact(remaining, perCoupon));
    }

    /** 单张最大优惠：现金看面额、折扣看封顶、兑换与免运费算 0 */
    static long maxPerCoupon(String mode, Long value, Long cap, Integer times) {
        return switch (mode) {
            case PmtCoupon.CASH -> nz(value);
            case PmtCoupon.PERCENT -> nz(cap);
            default -> 0L;
        } * atLeastOne(times);
    }

    private static String or(String value, String fallback) {
        return blank(value) ? fallback : value;
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }

    private static int atLeastOne(Integer v) {
        return v == null || v < 1 ? 1 : v;
    }

    private static long nz(Long v) {
        return v == null ? 0L : v;
    }
}
