package ai.neargo.shop.trade.service.impl;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.trade.dto.OrderVO;
import ai.neargo.shop.trade.mapper.PosActivitySaleMapper.Allocation;
import ai.neargo.shop.trade.policy.OnlinePricing;
import ai.neargo.shop.trade.policy.PriceQuoteAllocationCodes;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.springframework.security.core.context.SecurityContextHolder;

/** 线上单的会员价（TDD-试算与报价统一 §6.10）：只在 {@code UNIFIED} 下有。E1 的金卡九折；A 29.90、B 45.50、E 64.00（E2 的货）。 */
class OnlineMemberPriceTest {

    @AfterEach
    void logout() {
        SecurityContextHolder.clearContext();
    }

    private static OnlineCheckout unified() {
        var c = new OnlineCheckout("CNY").pricing(OnlinePricing.UNIFIED);
        c.gold("E1", 9000);
        return c;
    }

    @Test
    void onlyTheMembersOwnMerchantDiscounts() {
        var c = unified();
        assertThat(c.placed(c.cart(null, null, null, "A*2", "E*1"))).isEqualTo("12380|0|598|11782 "
                + "S1 5980+0-598(0/598)=5382[A×2@2990:5382] S3 6400+0-0(0/0)=6400[E×1@6400:6400]");
    }

    /** 旧算法、比对：线上的钱一分不变，每一种单都是 */
    @ParameterizedTest
    @EnumSource
    void legacyAmountsDoNotMove(OnlineSale sale) {
        for (var mode : List.of(OnlinePricing.LEGACY, OnlinePricing.COMPARE)) {
            var plain = new OnlineCheckout("CNY").pricing(mode);
            String before = plain.placed(sale.cart.apply(plain));
            var member = new OnlineCheckout("CNY").pricing(mode);
            member.gold("E1", 9000);
            member.gold("E2", 9000);
            assertThat(member.placed(sale.cart.apply(member))).isEqualTo(before);
        }
    }

    /** 每一种单，会员都不比不是会员的贵，预览的价就是建单的价 */
    @ParameterizedTest
    @EnumSource
    void membersNeverPayMore(OnlineSale sale) {
        for (String currency : List.of("CNY", "TWD")) {
            var plain = new OnlineCheckout(currency).pricing(OnlinePricing.UNIFIED);
            plain.placed(sale.cart.apply(plain));
            var member = new OnlineCheckout(currency).pricing(OnlinePricing.UNIFIED);
            member.gold("E1", 9500);
            member.gold("E2", 9500);
            var cmd = sale.cart.apply(member);
            var preview = member.orders.preview(cmd);
            member.placed(cmd);
            assertThat(member.payments.getLast().getPayAmount()).isLessThanOrEqualTo(plain.payments.getLast().getPayAmount())
                    .isEqualTo(preview.amount().payableMinor());
        }
    }

    /** 满减更省就用满减；会员价更省时，满减仍列着给顾客看，已选是不参加 */
    @Test
    void theCheaperOfCutAndMemberPriceIsUsed() {
        var c = unified();
        var cut = c.cut("CUT", 10_000, 1333);
        var cmd = c.cart(null, null, null, "A*2", "B*1");
        assertThat(c.orders.preview(cmd).discountLines()).extracting(OrderVO.DiscountLine::kind).containsExactly("ACTIVITY");

        cut.setBenefitAmountMinor(500L);
        var preview = c.orders.preview(cmd);
        assertThat(preview.discountLines()).extracting(d -> d.kind() + " " + d.name() + " " + d.amountMinor())
                .containsExactly("MEMBER_PRICE 金卡 1053");
        var store = preview.offers().merchants().getFirst();
        assertThat(store.options()).extracting(OrderVO.Option::activityNo).containsExactly("CUT");
        assertThat(store.chosen()).isEqualTo("NONE");
        assertThat(preview.offers().suggestedChoices().getFirst().activityNo()).isEqualTo("NONE");
        assertThat(preview.offers().suggestedDiscountMinor()).isEqualTo(1053);
        assertThat(c.placed(cmd)).startsWith("10530|0|1053|9477 ");
        assertThat(c.reserved).isEmpty();
    }

    /** 两家店各取便宜的：S1 用满减、S2 用会员价 */
    @Test
    void eachStoreTakesItsOwnCheaperWay() {
        var c = unified();
        c.gold("E2", 9000);
        c.cut("CUT", 5_000, 2000);
        assertThat(c.placed(c.cart(null, null, null, "A*2", "E*1"))).startsWith("12380|0|2640|9740 ");
    }

    /** 团价的行不再给 */
    @Test
    void groupPricedLinesAreSettled() {
        var plain = new OnlineCheckout("CNY").pricing(OnlinePricing.UNIFIED);
        String before = plain.placed(plain.opening(null, "A*1"));
        var c = unified();
        assertThat(c.placed(c.opening(null, "A*1"))).isEqualTo(before);
    }

    /** 分摊写明是会员价，记得住等级名，没有占用状态 */
    @Test
    void theAllocationNamesTheGrade() {
        var c = unified();
        c.placed(c.cart(null, null, null, "A*2"));
        var saved = ArgumentCaptor.forClass(Allocation.class);
        org.mockito.Mockito.verify(c.saleFacts).insertAllocation(saved.capture());
        var a = saved.getValue();
        assertThat(List.of(a.kind(), a.benefitRef(), a.originalVersion(), a.name(), a.discount(), a.owner()))
                .containsExactly(PriceQuoteAllocationCodes.Kind.MEMBER_PRICE, "GOLD", "LR-1", "金卡", 598L, "MERCHANT");
        assertThat(a.status()).isNull();
        assertThat(a.applyNo()).isNull();
    }
}
