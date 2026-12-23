package ai.neargo.shop.trade.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.Fulfillments;
import ai.neargo.shop.promotion.entity.PmtCoupon;
import ai.neargo.shop.spi.marketing.CampaignPort;
import ai.neargo.shop.trade.policy.OnlinePricing;
import ai.neargo.shop.trade.service.OrderService.CreateOrderCommand;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.security.core.context.SecurityContextHolder;

/**
 * 开关是 {@code UNIFIED} 时线上单的金额（TDD-试算与报价统一 §6.7）。单与 {@link OnlineCheckoutLegacyPricingTest} 是同一批，
 * 两边不一样的都写在 §6.7 的差异表里。
 */
class OnlineCheckoutUnifiedPricingTest {
    private static final Map<OnlineSale, List<String>> PINNED = new EnumMap<>(OnlineSale.class);

    private static void pin(OnlineSale sale, String cnyOffers, String cny, String twdOffers, String twd) {
        PINNED.put(sale, List.of(cnyOffers, cny, twdOffers, twd));
    }

    static {
        pin(OnlineSale.SINGLE_STORE, "",
                "10530|0|0|10530 S1 10530+0-0(0/0)=10530[A×2@2990:5980,B×1@4550:4550]",
                "",
                "10500|0|0|10500 S1 10500+0-0(0/0)=10500[A×2@3000:6000,B×1@4500:4500]");
        pin(OnlineSale.MULTI_STORE, "",
                "12720|0|0|12720 S1 2990+0-0(0/0)=2990[A×1@2990:2990] S2 3330+0-0(0/0)=3330[D×1@3330:3330] "
                        + "S3 6400+0-0(0/0)=6400[E×1@6400:6400]",
                "",
                "12700|0|0|12700 S1 3000+0-0(0/0)=3000[A×1@3000:3000] S2 3300+0-0(0/0)=3300[D×1@3300:3300] "
                        + "S3 6400+0-0(0/0)=6400[E×1@6400:6400]");
        pin(OnlineSale.LIMITED_PRICE, "",
                "10530|0|1080|9450 S1 10530+0-1080(0/1080)=9450[A×2@2990:4900:PRICE 1080,B×1@4550:4550] "
                        + "FLASH=1080/1080",
                "",
                "10500|0|1000|9500 S1 10500+0-1000(0/1000)=9500[A×2@3000:5000:PRICE 1000,B×1@4500:4500] "
                        + "FLASH=1000/1000");
        pin(OnlineSale.GIFT, "",
                "11750|0|0|11750 S1 11750+0-0(0/0)=11750[C×6@1200:7200,C×3@0:null:GIFT 3600,B×1@4550:4550] "
                        + "GIFT=0/3600",
                "",
                "11700|0|0|11700 S1 11700+0-0(0/0)=11700[C×6@1200:7200,C×3@0:null:GIFT 3600,B×1@4500:4500] "
                        + "GIFT=0/3600");
        pin(OnlineSale.GIFT_OUT_OF_STOCK, "",
                "11750|0|0|11750 S1 11750+0-0(0/0)=11750[C×6@1200:7200,B×1@4550:4550]",
                "",
                "11700|0|0|11700 S1 11700+0-0(0/0)=11700[C×6@1200:7200,B×1@4500:4500]");
        pin(OnlineSale.CUT, "S1{CUT=1333}→CUT 建议 S1:CUT+null=1333",
                "10530|0|1333|9197 S1 10530+0-1333(0/1333)=9197[A×2@2990:5223,B×1@4550:3974] CUT=1333/1333",
                "S1{CUT=1300}→CUT 建议 S1:CUT+null=1300",
                "10500|0|1300|9200 S1 10500+0-1300(0/1300)=9200[A×2@3000:5300,B×1@4500:3900] CUT=1300/1300");
        pin(OnlineSale.CUT_DECLINED, "S1{CUT=1333}→NONE 建议 S1:CUT+null=1333",
                "10530|0|0|10530 S1 10530+0-0(0/0)=10530[A×2@2990:5980,B×1@4550:4550]",
                "S1{CUT=1300}→NONE 建议 S1:CUT+null=1300",
                "10500|0|0|10500 S1 10500+0-0(0/0)=10500[A×2@3000:6000,B×1@4500:4500]");
        pin(OnlineSale.LIMITED_PRICE_AND_CUT, "",
                "10530|0|1080|9450 S1 10530+0-1080(0/1080)=9450[A×2@2990:4900:PRICE 1080,B×1@4550:4550] "
                        + "FLASH=1080/1080",
                "",
                "10500|0|1000|9500 S1 10500+0-1000(0/1000)=9500[A×2@3000:5000:PRICE 1000,B×1@4500:4500] "
                        + "FLASH=1000/1000");
        pin(OnlineSale.GIFT_AND_CUT, "",
                "11750|0|0|11750 S1 11750+0-0(0/0)=11750[C×6@1200:7200,C×3@0:null:GIFT 3600,B×1@4550:4550] "
                        + "GIFT=0/3600",
                "",
                "11700|0|0|11700 S1 11700+0-0(0/0)=11700[C×6@1200:7200,C×3@0:null:GIFT 3600,B×1@4500:4500] "
                        + "GIFT=0/3600");
        pin(OnlineSale.CUT_BUDGET_LOW, "",
                "10530|0|0|10530 S1 10530+0-0(0/0)=10530[A×2@2990:5980,B×1@4550:4550]",
                "",
                "10500|0|0|10500 S1 10500+0-0(0/0)=10500[A×2@3000:6000,B×1@4500:4500]");
        pin(OnlineSale.SHOP_COUPON_PERCENT, " 建议 +CP-SHOP=543",
                "17270|0|543|16727 S1 7540+0-377(0/377)=7163[A×1@2990:2841,B×1@4550:4322] S2 "
                        + "3330+0-166(0/166)=3164[D×1@3330:3164] S3 6400+0-0(0/0)=6400[E×1@6400:6400] CP-SHOP=543",
                " 建议 +CP-SHOP=500",
                "17200|0|500|16700 S1 7500+0-300(0/300)=7200[A×1@3000:2900,B×1@4500:4300] S2 "
                        + "3300+0-200(0/200)=3100[D×1@3300:3100] S3 6400+0-0(0/0)=6400[E×1@6400:6400] CP-SHOP=500");
        pin(OnlineSale.PLATFORM_ACTIVITY, "S1{PLATFORM=999}→PLATFORM 建议 S1:PLATFORM+null=999",
                "10530|0|999|9531 S1 10530+0-999(399/600)=9531[A×2@2990:4981,B×1@4550:4550] PLATFORM=999/399",
                "S1{PLATFORM=900}→PLATFORM 建议 S1:PLATFORM+null=900",
                "10500|0|900|9600 S1 10500+0-900(300/600)=9600[A×2@3000:5100,B×1@4500:4500] PLATFORM=900/300");
        pin(OnlineSale.PLATFORM_ACTIVITY_OFFLINE, "",
                "10530|0|0|10530 S1 10530+0-0(0/0)=10530[A×2@2990:5980,B×1@4550:4550]",
                "",
                "10500|0|0|10500 S1 10500+0-0(0/0)=10500[A×2@3000:6000,B×1@4500:4500]");
        pin(OnlineSale.PLATFORM_COUPON_CASH, " 建议 +CP-PLATFORM=1000",
                "12720|0|1000|11720 S1 2990+0-235(235/0)=2755[A×1@2990:2755] S2 "
                        + "3330+0-262(262/0)=3068[D×1@3330:3068] S3 6400+0-503(503/0)=5897[E×1@6400:5897] "
                        + "CP-PLATFORM=1000",
                " 建议 +CP-PLATFORM=1000",
                "12700|0|1000|11700 S1 3000+0-200(200/0)=2800[A×1@3000:2800] S2 "
                        + "3300+0-300(300/0)=3000[D×1@3300:3000] S3 6400+0-500(500/0)=5900[E×1@6400:5900] "
                        + "CP-PLATFORM=1000");
        pin(OnlineSale.FREIGHT, "",
                "7540|800|0|8340 S1 7540+800-0(0/0)=8340[A×1@2990:2990,B×1@4550:4550]",
                "",
                "7500|800|0|8300 S1 7500+800-0(0/0)=8300[A×1@3000:3000,B×1@4500:4500]");
        pin(OnlineSale.FREIGHT_AND_LIMITED_PRICE, "",
                "10530|0|1080|9450 S1 10530+0-1080(0/1080)=9450[A×2@2990:4900:PRICE 1080,B×1@4550:4550] "
                        + "FLASH=1080/1080",
                "",
                "10500|0|1000|9500 S1 10500+0-1000(0/1000)=9500[A×2@3000:5000:PRICE 1000,B×1@4500:4500] "
                        + "FLASH=1000/1000");
        pin(OnlineSale.POINTS, " 建议 +CP-SHOP=526",
                "10530|0|526|10004 S1 10530+0-526(0/526)=10004[A×2@2990:5681,B×1@4550:4323] CP-SHOP=526 积分按 "
                        + "10004[5681,4323]",
                " 建议 +CP-SHOP=500",
                "10500|0|500|10000 S1 10500+0-500(0/500)=10000[A×2@3000:5700,B×1@4500:4300] CP-SHOP=500 积分按 "
                        + "10000[5700,4300]");
        pin(OnlineSale.GROUP_PRICE, " 建议 +CP-SHOP=300",
                "4000|0|300|3700 S1 4000+0-300(0/300)=3700[A×2@2000:3700] CP-SHOP=300",
                " 建议 +CP-SHOP=300",
                "4000|0|300|3700 S1 4000+0-300(0/300)=3700[A×2@2000:3700] CP-SHOP=300");
        pin(OnlineSale.EVERYTHING, "S1{PLATFORM=999,CUT=500}→PLATFORM S2{STORE2=777,CUT=500}→STORE2 建议 "
                        + "S1:PLATFORM,S2:STORE2+CP-SHOP=3633",
                "24810|0|3633|21177 S1 15080+0-2728(399/2329)=12352[A×2@2990:4655:PRICE 1080,B×2@4550:7697] "
                        + "S2 3330+0-905(0/905)=2425[D×1@3330:2425] S3 6400+0-0(0/0)=6400[E×1@6400:6400] "
                        + "FLASH=1080/1080 PLATFORM=999/399 STORE2=777/777 CP-SHOP=777",
                "S1{PLATFORM=900,CUT=500}→PLATFORM S2{STORE2=700,CUT=500}→STORE2 建议 "
                        + "S1:PLATFORM,S2:STORE2+CP-SHOP=3300",
                "24700|0|3300|21400 S1 15000+0-2500(300/2200)=12500[A×2@3000:4800:PRICE 1000,B×2@4500:7700] "
                        + "S2 3300+0-800(0/800)=2500[D×1@3300:2500] S3 6400+0-0(0/0)=6400[E×1@6400:6400] "
                        + "FLASH=1000/1000 PLATFORM=900/300 STORE2=700/700 CP-SHOP=700");
    }

    @AfterEach
    void logout() {
        SecurityContextHolder.clearContext();
    }

    @ParameterizedTest
    @EnumSource
    void renminbi(OnlineSale sale) {
        check(sale, "CNY", 0);
    }

    /** 减额与每一行都落到整元 */
    @ParameterizedTest
    @EnumSource
    void taiwanDollars(OnlineSale sale) {
        check(sale, "TWD", 2);
    }

    private static void check(OnlineSale sale, String currency, int column) {
        var checkout = unified(currency);
        var cmd = sale.cart.apply(checkout);
        var preview = checkout.orders.preview(cmd);
        assertThat(OnlineCheckoutLegacyPricingTest.offers(preview.offers())).isEqualTo(PINNED.get(sale).get(column));
        assertThat(checkout.placed(cmd)).isEqualTo(PINNED.get(sale).get(column + 1));
    }

    private static OnlineCheckout unified(String currency) {
        return new OnlineCheckout(currency).pricing(OnlinePricing.UNIFIED);
    }

    /** 随机活动、券、件数：预览就是建单的数；各行实付加运费就是应付；照建议选，减的就是建议说的 */
    @ParameterizedTest
    @ValueSource(strings = {"CNY", "TWD"})
    void whateverTheCart(String currency) {
        var random = new Random(20261223);
        for (int n = 0; n < 150; n++) {
            var c = unified(currency);
            if (random.nextBoolean()) c.flash(pick(random, "A", "B"), 1000 + random.nextInt(2500));
            if (random.nextBoolean()) c.gift(pick(random, "A", "C"), 2, 1);
            if (random.nextBoolean()) c.cut("CUT", random.nextInt(12_000), 1 + random.nextInt(2000));
            if (random.nextBoolean()) c.cut("STORE2", random.nextInt(4_000), 1 + random.nextInt(2000)).setStoreNo("S2");
            if (random.nextBoolean()) c.platform(random.nextInt(6_000), 1 + random.nextInt(2000), random.nextInt(10_001), "A", "B");
            c.coupons.put(OnlineCheckout.SHOP_COUPON, new OnlineCheckout.Coupon("E1", PmtCoupon.PERCENT, 5000 + random.nextInt(4900),
                    random.nextInt(9_000)));
            c.coupons.put(OnlineCheckout.PLATFORM_COUPON, new OnlineCheckout.Coupon(null, PmtCoupon.CASH, 100 + random.nextInt(2000),
                    random.nextInt(9_000)));
            String[] cart = {"A*" + (1 + random.nextInt(4)), "B*" + (1 + random.nextInt(2)), "C*" + (1 + random.nextInt(7)),
                    "D*" + (1 + random.nextInt(2)), "E*1"};
            var first = c.orders.preview(c.command(Fulfillments.EXPRESS, null, null, null, null, cart));
            var offers = first.offers();
            var choices = new HashMap<String, String>();
            offers.suggestedChoices().forEach(choice -> choices.put(choice.storeNo(), choice.activityNo()));
            var cmd = c.command(Fulfillments.EXPRESS, null, offers.suggestedCouponNo(), null, choices, cart);
            var preview = c.orders.preview(cmd);
            assertThat(preview.amount().discountMinor()).as("第 %d 张", n).isEqualTo(offers.suggestedDiscountMinor())
                    .isGreaterThanOrEqualTo(first.amount().discountMinor());
            c.placed(digested(cmd, preview.priceDigest()));

            var order = c.payments.getLast();
            assertThat(order.getPayAmount()).isEqualTo(preview.amount().payableMinor());
            long step = "TWD".equals(currency) ? 100 : 1;
            for (var sub : c.subs) {
                var lines = c.items.stream().filter(i -> sub.getStoreOrderNo().equals(i.getStoreOrderNo())
                        && !Boolean.TRUE.equals(i.getIsGift())).toList();
                assertThat(lines).allMatch(i -> i.getPaidShareMinor() >= 0 && i.getPaidShareMinor() <= i.getAmount()
                        && i.getPaidShareMinor() % step == 0);
                assertThat(lines.stream().mapToLong(i -> i.getPaidShareMinor()).sum() + sub.getFreightAmount())
                        .isEqualTo(sub.getPayAmount());
                assertThat(sub.getDiscountMerchant() + sub.getDiscountPlatform()).isEqualTo(sub.getDiscountAmount());
            }
        }
    }

    private static String pick(Random random, String... from) {
        return from[random.nextInt(from.length)];
    }

    private static CreateOrderCommand digested(CreateOrderCommand c, String digest) {
        return new CreateOrderCommand(c.items(), c.fulfillment(), c.pickupNo(), c.addressId(), c.couponNo(), c.usePoints(),
                c.remark(), c.appointmentAt(), c.payMode(), c.payScene(), c.appointmentSlotNo(), c.groupNo(), c.openGroup(),
                c.activityChoices(), c.storeChoices(), c.addressChoices(), digest);
    }

    // ------------------------------------------------------------------ 选活动、用券

    @Test
    void namingAnActivityThatDoesNotApplyRefusesTheOrder() {
        var c = unified("CNY");
        c.cut("CUT", 90_000, 500);
        refused(() -> c.orders.preview(c.cart(null, null, Map.of("S1", "CUT"), "A*1")), ErrorCode.ACTIVITY_CHOICE_UNAVAILABLE);
        refused(() -> c.orders.preview(c.cart(null, null, Map.of("S9", "CUT"), "A*1")), ErrorCode.ACTIVITY_CHOICE_UNAVAILABLE);
    }

    /** 老端上按主体选：两家店都照办 */
    @Test
    void aChoiceByMerchantReachesEveryStore() {
        var c = unified("CNY");
        c.cut("CUT", 1_000, 300);
        var preview = c.orders.preview(c.cart(null, null, Map.of("E1", CampaignPort.CHOICE_NONE), "A*1", "D*1"));
        assertThat(preview.amount().discountMinor()).isZero();
        assertThat(preview.offers().suggestedDiscountMinor()).isEqualTo(600);
    }

    /** 台币 0.6 元的券减不到一元：与柜台一样拒绝，不当没用券 */
    @Test
    void aCouponWorthLessThanADollarIsRefused() {
        var c = unified("TWD");
        c.coupons.put(OnlineCheckout.SHOP_COUPON, new OnlineCheckout.Coupon("E1", PmtCoupon.CASH, 60, 0));
        refused(() -> c.orders.preview(c.cart(OnlineCheckout.SHOP_COUPON, null, null, "A*1")), ErrorCode.COUPON_NOT_APPLICABLE);
        assertThat(c.orders.preview(c.cart(null, null, null, "A*1")).offers().suggestedCouponNo()).isNull();
    }

    /** 建单时名额刚被别人占完：拒单，不超发 */
    @Test
    void aFullActivityRefusesTheOrder() {
        var c = unified("CNY");
        c.cut("CUT", 1_000, 300);
        org.mockito.Mockito.doThrow(BizException.of(ErrorCode.ACTIVITY_CHOICE_UNAVAILABLE)).when(c.quota)
                .reserve(org.mockito.ArgumentMatchers.argThat(r -> r != null && r.mustHold()));
        refused(() -> c.placed(c.cart(null, null, null, "A*1")), ErrorCode.ACTIVITY_CHOICE_UNAVAILABLE);
    }

    /** 特价与买赠落在同一件货：这一行取更值的一项 */
    @Test
    void oneBenefitPerLine() {
        var c = unified("CNY");
        c.flash("C", 1100);
        c.gift("C", 2, 1);
        assertThat(c.placed(c.cart(null, null, null, "C*2"))).isEqualTo(
                "2400|0|0|2400 S1 2400+0-0(0/0)=2400[C×2@1200:2400,C×1@0:null:GIFT 1200] GIFT=0/1200");
        var one = unified("CNY");
        one.flash("C", 1100);
        one.gift("C", 2, 1);
        assertThat(one.placed(one.cart(null, null, null, "C*1"))).isEqualTo(
                "1200|0|100|1100 S1 1200+0-100(0/100)=1100[C×1@1200:1100:PRICE 100] FLASH=100/100");
    }

    /** 顾客会话只看得到自己的数据；活动、报价表都不是按顾客分的，每一次读写都要在免过滤里 */
    @Test
    void marketingAndQuoteRowsAreReadOutsideTheShopperScope() {
        var c = unified("CNY");
        c.cut("CUT", 1_000, 300);
        var scoped = new java.util.ArrayList<String>();
        org.mockito.stubbing.Answer<Object> linked = a -> {
            if (!ai.neargo.common.data.scope.DataScopeContext.isSkipped()) scoped.add(a.getMethod().getName());
            return 1;
        };
        org.mockito.Mockito.doAnswer(linked).when(c.saleFacts).insertOnlineQuote(any());
        org.mockito.Mockito.doAnswer(linked).when(c.saleFacts).insertQuoteLine(any());
        org.mockito.Mockito.doAnswer(linked).when(c.saleFacts).insertAllocation(any());
        c.placed(c.cart(null, null, null, "A*1"));
        assertThat(scoped).isEmpty();
        org.mockito.Mockito.verify(c.saleFacts).insertAllocation(any());
    }

    // ------------------------------------------------------------------ 顾客看到的价（Q5）

    @ParameterizedTest
    @EnumSource
    void thePricePreviewedIsThePriceCharged(OnlinePricing mode) {
        var c = new OnlineCheckout("CNY").pricing(mode);
        var cut = c.cut("CUT", 10_000, 1333);
        var cmd = c.cart(null, null, null, "A*2", "B*1");
        var preview = c.orders.preview(cmd);
        assertThat(preview.priceDigest()).hasSize(64);
        assertThat(c.orders.preview(cmd).priceDigest()).isEqualTo(preview.priceDigest());

        // 提交前活动结束了
        c.activities.remove(cut);
        refused(() -> c.placed(digested(cmd, preview.priceDigest())), ErrorCode.PRICE_CHANGED);
        assertThat(c.payments).as("拒在任何写入之前").isEmpty();
        assertThat(c.reserved).isEmpty();
        // 旧端不带摘要：照现在的价成交
        assertThat(c.placed(cmd)).startsWith("10530|0|0|10530 ");
    }

    /** 十九种单照预览的摘要提交都建得成：没有哪一种是预览与建单各算各的 */
    @ParameterizedTest
    @EnumSource
    void everySaleGoesThroughWithItsOwnDigest(OnlineSale sale) {
        for (var mode : OnlinePricing.values()) {
            for (String currency : List.of("CNY", "TWD")) {
                var c = new OnlineCheckout(currency).pricing(mode);
                var cmd = sale.cart.apply(c);
                String plain = c.placed(cmd);
                var again = new OnlineCheckout(currency).pricing(mode);
                var same = sale.cart.apply(again);
                assertThat(again.placed(digested(same, again.orders.preview(same).priceDigest()))).as("%s %s", mode, currency)
                        .isEqualTo(plain);
            }
        }
    }

    private static void refused(ThrowingCallable call, ErrorCode code) {
        assertThatThrownBy(call).isInstanceOfSatisfying(BizException.class, e -> assertThat(e.errorCode()).isEqualTo(code));
    }
}
