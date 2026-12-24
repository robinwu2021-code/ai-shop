package ai.neargo.shop.trade.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ai.neargo.shop.CashStepsFixture;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.promotion.port.OrderBenefitPortImpl;
import ai.neargo.shop.spi.marketing.CouponPort;
import ai.neargo.shop.promotion.service.OrderActivityService;
import ai.neargo.shop.spi.member.PosSaleMemberPort;
import ai.neargo.shop.spi.product.GoodsQueryPort;
import ai.neargo.shop.spi.trade.IndustryStoreOrderPort.Benefit;
import ai.neargo.shop.spi.trade.IndustryStoreOrderPort.Discount;
import ai.neargo.shop.spi.trade.IndustryStoreOrderPort.Manual;
import ai.neargo.shop.spi.user.StoreOwnershipWritePort;
import ai.neargo.shop.trade.entity.OrdPriceQuote;
import ai.neargo.shop.trade.mapper.TradeMappers.PriceQuoteMapper;
import ai.neargo.shop.trade.policy.PriceQuoteStatus;
import ai.neargo.shop.trade.service.StoreOrderService;
import ai.neargo.shop.trade.service.StoreOrderService.AdjustmentCmd;
import ai.neargo.shop.trade.service.StoreOrderService.CreateCmd;
import ai.neargo.shop.trade.service.StoreOrderService.LineCmd;
import ai.neargo.shop.trade.service.StoreOrderService.Quoted;
import ai.neargo.shop.trade.service.StoreOrderService.Scope;
import ai.neargo.shop.trade.service.StoreOrderService.Source;
import ai.neargo.shop.trade.service.StoreOrderService.StoreSaleView;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.json.JsonMapper;

/** 行业结账的算价与建单（TDD-行业结账用活动和券 §2.2）：活动 → 券 → 行业的整单优惠，占用交给建单主干。 */
class IndustryBenefitOrderServiceTest {
    private static final Scope SCOPE = new Scope("E1", "S1", "U1", false, false);
    private static final Benefit BOTH = new Benefit(null, List.of("A1"), "CP-1", null);

    private final PriceQuoteMapper quotes = mock(PriceQuoteMapper.class);
    private final GoodsQueryPort goods = mock(GoodsQueryPort.class);
    private final OrderActivityService activities = mock(OrderActivityService.class);
    private final PosSaleMemberPort members = mock(PosSaleMemberPort.class);
    private final CouponPort coupons = mock(CouponPort.class);
    private final StoreOrderService orders = mock(StoreOrderService.class);
    private final StoreOwnershipWritePort ownership = mock(StoreOwnershipWritePort.class);
    private final StoreSaleView placed = mock(StoreSaleView.class);
    private IndustryBenefitOrderServiceImpl service;

    @BeforeEach
    void wire() {
        service = new IndustryBenefitOrderServiceImpl(quotes, goods,
                new OrderBenefitPortImpl(activities, coupons, CashStepsFixture.taiwan(),
                        mock(ai.neargo.shop.spi.member.MemberQueryPort.class)), members, orders, ownership,
                JsonMapper.builder().build(), CashStepsFixture.taiwan(), 300);
        when(goods.snapshot(anyList(), anyMap())).thenReturn(Map.of());
        when(members.requireUser("MAIN", "E1", "S1", "M1")).thenReturn("USER-1");
        when(ownership.withStoreLock(any(), any(), any(), any()))
                .thenAnswer(a -> a.<Supplier<?>>getArgument(3).get());
        when(activities.evaluate(any(), any(), any(), any(), any(), eq("A1"), anyList()))
                .thenReturn(new OrderActivityService.Offer("A1", "满减", 300, new long[] {1800, 1200}, true));
        when(coupons.allocate(eq("USER-1"), eq("CP-1"), anyList())).thenReturn(new CouponPort.Allocation(
                200, true, List.of(new CouponPort.MerchantDiscount("E1", 200, "S1")), "两百券"));
        when(orders.create(any(), any())).thenReturn(placed);
    }

    /** 餐饮一桌：两行 3000；{@code discount} 是批次自己的整单优惠 */
    private static CreateCmd table(long discount) {
        var lines = List.of(new LineCmd("SKU", "SKU-A", 2, 900L, "面", null, null, "B1", 1800L),
                new LineCmd("SKU", "SKU-B", 1, 1200L, "汤", null, null, "B1", 1200L));
        return new CreateCmd("FSET-1", "FSET-1", null, "TWD", lines,
                discount == 0 ? List.of() : List.of(new AdjustmentCmd("DISCOUNT", "整单优惠", -discount)),
                null, null, null, "M1", null, new Source("FOOD", "DINE_IN", null, null, null), null);
    }

    private static void assertCode(ErrorCode code, Runnable action) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(BizException.class,
                e -> assertThat(e.errorCode()).isEqualTo(code));
    }

    @Test
    void activityCouponThenTheIndustrysOwnDiscount() {
        var bases = ArgumentCaptor.forClass(List.class);
        when(coupons.allocate(eq("USER-1"), eq("CP-1"), bases.capture())).thenReturn(new CouponPort.Allocation(
                200, true, List.of(new CouponPort.MerchantDiscount("E1", 200, "S1")), "两百券"));
        var quote = service.quote(SCOPE, table(100), BOTH);
        assertThat(((CouponPort.MerchantAmount) bases.getValue().getFirst()).goodsAmount()).isEqualTo(2700);
        assertThat(quote.goodsMinor()).isEqualTo(3000);
        assertThat(quote.totalMinor()).isEqualTo(2400);
        assertThat(quote.discounts()).containsExactly(new Discount("ACTIVITY", "A1", "满减", 300),
                new Discount("COUPON", "CP-1", "两百券", 200), new Discount("MANUAL", null, "整单优惠", 100));
        verify(quotes, never()).insert(any(OrdPriceQuote.class));
        verifyNoInteractions(orders);
    }

    /** 行业给的整单优惠带零头：同样向下取到整元 */
    @Test
    void theIndustrysOwnDiscountIsWholeDollarsInTaiwan() {
        var quote = service.quote(SCOPE, table(133), BOTH);
        assertThat(quote.discounts().getLast()).isEqualTo(new Discount("MANUAL", null, "整单优惠", 100));
        assertThat(quote.totalMinor()).isEqualTo(2400);
    }

    @Test
    void orderCarriesTheQuoteSoTheTrunkCanOccupy() {
        var row = ArgumentCaptor.forClass(OrdPriceQuote.class);
        var sent = ArgumentCaptor.forClass(CreateCmd.class);
        assertThat(service.create(SCOPE, table(100), new Benefit(null, List.of("A1"), "CP-1", 2400L)))
                .isSameAs(placed);
        verify(quotes).insert(row.capture());
        verify(orders).create(eq(SCOPE), sent.capture());
        assertThat(row.getValue().getIndustryCode()).isEqualTo("FOOD");
        assertThat(row.getValue().getSourceNo()).isEqualTo("FSET-1");
        assertThat(row.getValue().getReceivableMinor()).isEqualTo(2400);
        assertThat(sent.getValue().quoted()).isEqualTo(new Quoted(row.getValue().getQuoteNo(), "CP-1"));
        assertThat(sent.getValue().activityFactsVersion()).isEqualTo(1);
        assertThat(sent.getValue().adjustments()).containsExactly(new AdjustmentCmd("ACTIVITY", "满减", -300, "A1"),
                new AdjustmentCmd("COUPON", "两百券", -200), new AdjustmentCmd("DISCOUNT", "整单优惠", -100));
    }

    @Test
    void wrongExpectedTotalOrUnusableChoiceBuildsNothing() {
        assertCode(ErrorCode.PRICE_CHANGED, () -> service.create(SCOPE, table(0),
                new Benefit(null, List.of("A1"), null, 2600L)));
        assertCode(ErrorCode.ACTIVITY_CHOICE_UNAVAILABLE, () -> service.create(SCOPE, table(0),
                new Benefit(null, List.of("A9"), null, null)));
        assertCode(ErrorCode.STORE_ORDER_TOTAL_INVALID, () -> service.create(SCOPE, table(2501), BOTH));
        verify(quotes, never()).insert(any(OrdPriceQuote.class));
        verify(orders, never()).create(any(), any());
    }

    /** 店员改价排在活动和券之后，按比例算在剩下的金额上，原因就是这笔优惠的名字 */
    @Test
    void repriceComesLastAndKeepsItsReason() {
        var percent = new Benefit(null, List.of("A1"), "CP-1", null, new Manual("PERCENT", null, 9000, "熟客"));
        var quote = service.quote(SCOPE, table(0), percent);
        // 2500 打九折减 250，台币取整元减 200
        assertThat(quote.discounts().getLast()).isEqualTo(new Discount("MANUAL", null, "熟客", 200));
        assertThat(quote.totalMinor()).isEqualTo(2300);
        var amount = service.quote(SCOPE, table(0), new Benefit("NONE", null, null, 2500L,
                new Manual("AMOUNT", 500L, null, "补偿")));
        assertThat(amount.totalMinor()).isEqualTo(2500);
        assertCode(ErrorCode.BAD_REQUEST, () -> service.quote(SCOPE, table(100), percent));
    }

    /** 门店订单没有 0 元结清的入口：改价、券减到 0 都拒绝；行业自己退光的（没用优惠）照旧 */
    @Test
    void benefitsMayNotBringTheTotalToZero() {
        assertCode(ErrorCode.STORE_ORDER_TOTAL_INVALID, () -> service.create(SCOPE, table(0),
                new Benefit("NONE", null, null, 0L, new Manual("AMOUNT", 3000L, null, "招待"))));
        when(coupons.allocate(eq("USER-1"), eq("CP-1"), anyList())).thenReturn(new CouponPort.Allocation(
                3000, true, List.of(new CouponPort.MerchantDiscount("E1", 3000, "S1")), "全额券"));
        assertCode(ErrorCode.STORE_ORDER_TOTAL_INVALID, () -> service.quote(SCOPE, table(0),
                new Benefit(null, null, "CP-1", null)));
        assertThat(service.quote(SCOPE, table(3000), new Benefit("NONE", null, null, null)).totalMinor()).isZero();
        verify(orders, never()).create(any(), any());
    }

    /** 两道菜 8000、服务费 3000 */
    private static CreateCmd tableWithFee(long discount) {
        var sent = table(discount);
        var lines = List.of(new LineCmd("SKU", "SKU-A", 1, 4000L, "面", null, null, "B1", 4000L),
                new LineCmd("SKU", "SKU-B", 1, 4000L, "汤", null, null, "B1", 4000L),
                new LineCmd("CUSTOM", null, 1, 3000L, "其他费用", null, null, "B1", 3000L));
        return new CreateCmd(sent.idempotencyKey(), sent.clientOrderNo(), null, "TWD", lines, sent.adjustments(),
                null, null, null, "M1", null, sent.source(), null);
    }

    /** 服务费不打折（用户 2026-12-23）：券按菜钱算，店员改价按剩下的菜钱算，减额都不摊给费用行 */
    @Test
    void theFeeLineTakesNoPartInCouponsOrReprices() {
        var bases = ArgumentCaptor.forClass(List.class);
        when(coupons.allocate(eq("USER-1"), eq("CP-1"), bases.capture())).thenReturn(new CouponPort.Allocation(
                800, true, List.of(new CouponPort.MerchantDiscount("E1", 800, "S1")), "九折券"));
        var row = ArgumentCaptor.forClass(OrdPriceQuote.class);
        service.create(SCOPE, tableWithFee(0), new Benefit("NONE", null, "CP-1", 9000L,
                new Manual("PERCENT", null, 8200, "熟客")));
        verify(quotes).insert(row.capture());
        assertThat(((CouponPort.MerchantAmount) bases.getValue().getFirst()).goodsAmount()).isEqualTo(8000);
        var lines = JsonMapper.builder().build().readTree(row.getValue().getResultSnapshot()).path("lines");
        assertThat(lines.get(2).path("payableMinor").asLong()).isEqualTo(3000);
        assertThat(lines.get(0).path("payableMinor").asLong() + lines.get(1).path("payableMinor").asLong())
                .isEqualTo(row.getValue().getReceivableMinor() - 3000);
    }

    @Test
    void aRepriceMayNotEatIntoTheFeeButTheTablesOwnRoundingMay() {
        assertCode(ErrorCode.STORE_ORDER_TOTAL_INVALID, () -> service.quote(SCOPE, tableWithFee(0),
                new Benefit("NONE", null, null, null, new Manual("AMOUNT", 8100L, null, "招待"))));
        assertThat(service.quote(SCOPE, tableWithFee(8100), new Benefit("NONE", null, null, null)).totalMinor())
                .isEqualTo(2900);
    }

    @Test
    void repriceNeedsAReasonAndOneWayOfCounting() {
        assertCode(ErrorCode.BAD_REQUEST, () -> new Manual("AMOUNT", 100L, null, " "));
        assertCode(ErrorCode.BAD_REQUEST, () -> new Manual("AMOUNT", 100L, 9000, "熟客"));
        assertCode(ErrorCode.BAD_REQUEST, () -> new Manual("PERCENT", null, 10_000, "熟客"));
    }

    /** 再送同一单号：券已经被这一单占着，重新算一定用不上，所以直接回原单 */
    @Test
    void replayReturnsTheOrderWithoutPricingAgain() {
        when(quotes.selectOne(any())).thenReturn(consumed());
        when(orders.get(SCOPE, "SO-1")).thenReturn(placed);
        assertThat(service.create(SCOPE, table(0), BOTH)).isSameAs(placed);
        verifyNoInteractions(activities, coupons);
        verify(orders, never()).create(any(), any());
    }

    /** 两次同单号的请求同时到：后到的占不到券，等前一个提交后回它建的那一单；没有赢家才报错 */
    @Test
    void loserOfTheRaceReturnsTheWinnersOrder() {
        when(orders.create(any(), any())).thenThrow(BizException.of(ErrorCode.COUPON_NOT_APPLICABLE));
        assertCode(ErrorCode.COUPON_NOT_APPLICABLE, () -> service.create(SCOPE, table(0), BOTH));
        when(quotes.selectOne(any())).thenReturn(null, consumed());
        when(orders.get(SCOPE, "SO-1")).thenReturn(placed);
        assertThat(service.create(SCOPE, table(0), BOTH)).isSameAs(placed);
    }

    private static OrdPriceQuote consumed() {
        var row = new OrdPriceQuote();
        row.setStatus(PriceQuoteStatus.CONSUMED);
        row.setRetainedRef("SO-1");
        return row;
    }

    /** 美业送来的行金额是现价（特价）× 件数：换回标价，特价由会员营销减，应收不变；没选活动也一样 */
    @Test
    void aBeautyOrderStartsFromTheListPriceToo() {
        when(goods.bookingSnapshot("E1", "S1", "SKU-A")).thenReturn(new GoodsQueryPort.SkuSnapshot("SKU-A", "G-A", "E1",
                "護理", null, null, "SERVICE", "C1", 2000, 10, true, List.of(), null, null, null, null, null, "S1",
                "FLASH-1", 500));
        when(activities.limitedPrices("MAIN", "E1", "S1")).thenReturn(List.of("FLASH-1"));
        when(activities.evaluate(any(), any(), any(), eq("USER-1"), any(), eq("FLASH-1"), anyList()))
                .thenReturn(new OrderActivityService.Offer("FLASH-1", "限時特價", 1000, new long[] {1000}, false, "V", true));
        var order = new CreateCmd("S-1", "S-1", null, "TWD", List.of(new LineCmd("SKU", "SKU-A", 2, 2000L, null, null,
                null, "B1", 4000L)), List.of(), null, null, null, "M1", null,
                new Source("BEAUTY", "STORE_VERIFY", null, null, null), null);

        assertThat(service.quote(SCOPE, order, new Benefit("NONE", null, null, null)).discounts())
                .containsExactly(new Discount("ACTIVITY", "FLASH-1", "限時特價", 1000));
        service.create(SCOPE, order, new Benefit("NONE", null, null, 4000L));
        var sent = ArgumentCaptor.forClass(CreateCmd.class);
        verify(orders).create(eq(SCOPE), sent.capture());
        var line = sent.getValue().lines().getFirst();
        assertThat(List.of(line.unitPriceMinor(), line.amountMinor())).containsExactly(2500L, 5000L);
        assertThat(line.sourceBatchNo()).isEqualTo("B1");
        assertThat(sent.getValue().adjustments()).containsExactly(new AdjustmentCmd("ACTIVITY", "限時特價", -1000, "FLASH-1"));
        assertThat(sent.getValue().quoted().itemLines()).isEqualTo(Map.of("FLASH-1", List.of(0)));
    }

    /** 餐饮的行金额是点单时定的，不换、也不自动带特价 */
    @Test
    void aTableIsPricedByTheRestaurant() {
        assertThat(service.quote(SCOPE, table(0), new Benefit("NONE", null, null, null)).totalMinor()).isEqualTo(3000);
        verifyNoInteractions(activities);
    }
}
