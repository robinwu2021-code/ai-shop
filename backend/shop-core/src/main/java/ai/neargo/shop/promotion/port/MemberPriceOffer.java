package ai.neargo.shop.promotion.port;

import static ai.neargo.shop.promotion.port.OrderBenefitPortImpl.boxed;

import ai.neargo.shop.common.CashStepPolicy;
import ai.neargo.shop.spi.marketing.OrderBenefitPort.Applied;
import ai.neargo.shop.spi.marketing.OrderBenefitPort.Cart;
import ai.neargo.shop.spi.marketing.OrderBenefitPort.Funder;
import ai.neargo.shop.spi.marketing.OrderBenefitPort.Kind;
import ai.neargo.shop.spi.marketing.OrderBenefitPort.Line;
import ai.neargo.shop.spi.member.MemberQueryPort;
import ai.neargo.shop.spi.member.MemberQueryPort.GradeDiscount;
import java.util.Arrays;
import java.util.function.IntPredicate;

/**
 * 会员价（TDD-试算与报价统一 §6.10）：按顾客的权益等级对标价打折，每件的减额向下取到步长，再乘件数。
 * 柜台、行业门店单与线上都从这里取，只算这一处。
 *
 * @param off 每行最多能减多少；不是按标价卖的行是 0
 */
record MemberPriceOffer(GradeDiscount grade, long[] off) {

    /**
     * @param open 哪些行还能减；团价的行不能
     * @return 散客、没有等级折扣、一行都减不了时为空
     */
    static MemberPriceOffer of(MemberQueryPort members, Cart cart, IntPredicate open, long step) {
        if (cart.userNo() == null && cart.memberNo() == null || cart.lines().stream().noneMatch(Line::listPriced)) return null;
        var grade = (cart.memberWithoutAccount()
                ? members.memberGradeDiscount(cart.tenantNo(), cart.entityNo(), cart.memberNo())
                : members.gradeDiscount(cart.tenantNo(), cart.entityNo(), cart.userNo())).orElse(null);
        if (grade == null) return null;
        long[] off = new long[cart.lines().size()];
        for (int i = 0; i < off.length; i++) {
            var line = cart.lines().get(i);
            if (!line.listPriced() || !open.test(i)) continue;
            long each = Math.multiplyExact(line.amountMinor() / line.quantity(), 10_000L - grade.payableRateBp()) / 10_000;
            off[i] = Math.multiplyExact(CashStepPolicy.floor(each, step), (long) line.quantity());
        }
        return Arrays.stream(off).anyMatch(o -> o > 0) ? new MemberPriceOffer(grade, off) : null;
    }

    /** 给这几行用会员价；一行都没有为空 */
    Applied applied(IntPredicate given) {
        long[] shares = new long[off.length];
        for (int i = 0; i < off.length; i++) shares[i] = given.test(i) ? off[i] : 0;
        long total = Arrays.stream(shares).sum();
        return total == 0 ? null : new Applied(Kind.MEMBER_PRICE, grade.gradeCode(), grade.gradeName(), Funder.MERCHANT,
                grade.versionNo(), total, boxed(shares));
    }
}
