package ai.neargo.shop.trade.service.impl;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.trade.dto.OrderVO;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.security.core.context.SecurityContextHolder;

/**
 * 钉住线上下单现在的金额（TDD-试算与报价统一 第 5 步）：换开关之前在旧代码（v2@2cab0cf896）上取出来的，
 * 开关是 {@code LEGACY} 时一分都不许变。格式见 {@link OnlineCheckout#written}。
 */
class OnlineCheckoutLegacyPricingTest {
    private static final Map<OnlineSale, List<String>> PINNED = new EnumMap<>(OnlineSale.class);

    /** @param offers 预览给的活动选项与最省组合 */
    private static void pin(OnlineSale sale, String offers, String cny, String twd) {
        PINNED.put(sale, List.of(offers, cny, twd));
    }

    static {
        pin(OnlineSale.SINGLE_STORE, "",
                "10530|0|0|10530 S1 10530+0-0(0/0)=10530[A×2@2990:5980,B×1@4550:4550]",
                "10500|0|0|10500 S1 10500+0-0(0/0)=10500[A×2@3000:6000,B×1@4500:4500]");
        pin(OnlineSale.MULTI_STORE, "",
                "12720|0|0|12720 S1 2990+0-0(0/0)=2990[A×1@2990:2990] S2 3330+0-0(0/0)=3330[D×1@3330:3330] "
                        + "S3 6400+0-0(0/0)=6400[E×1@6400:6400]",
                "12700|0|0|12700 S1 3000+0-0(0/0)=3000[A×1@3000:3000] S2 3300+0-0(0/0)=3300[D×1@3300:3300] "
                        + "S3 6400+0-0(0/0)=6400[E×1@6400:6400]");
        pin(OnlineSale.LIMITED_PRICE, "",
                "9450|0|0|9450 S1 9450+0-0(0/0)=9450[A×2@2450:4900:PRICE 1080,B×1@4550:4550] FLASH=0/1080",
                "9400|0|0|9400 S1 9400+0-0(0/0)=9400[A×2@2450:4900:PRICE 1100,B×1@4500:4500] FLASH=0/1100");
        pin(OnlineSale.GIFT, "",
                "11750|0|0|11750 S1 11750+0-0(0/0)=11750[C×6@1200:7200,C×3@0:null:GIFT 3600,B×1@4550:4550] "
                        + "GIFT=0/3600",
                "11700|0|0|11700 S1 11700+0-0(0/0)=11700[C×6@1200:7200,C×3@0:null:GIFT 3600,B×1@4500:4500] "
                        + "GIFT=0/3600");
        pin(OnlineSale.GIFT_OUT_OF_STOCK, "",
                "11750|0|0|11750 S1 11750+0-0(0/0)=11750[C×6@1200:7200,B×1@4550:4550]",
                "11700|0|0|11700 S1 11700+0-0(0/0)=11700[C×6@1200:7200,B×1@4500:4500]");
        pin(OnlineSale.CUT, "S1{CUT=1333}→CUT 建议 S1:CUT+null=1333",
                "10530|0|1333|9197 S1 10530+0-1333(0/1333)=9197[A×2@2990:5223,B×1@4550:3974] CUT=1333/1333",
                "10500|0|1333|9167 S1 10500+0-1333(0/1333)=9167[A×2@3000:5238,B×1@4500:3929] CUT=1333/1333");
        pin(OnlineSale.CUT_DECLINED, "S1{CUT=1333}→NONE 建议 S1:CUT+null=1333",
                "10530|0|0|10530 S1 10530+0-0(0/0)=10530[A×2@2990:5980,B×1@4550:4550]",
                "10500|0|0|10500 S1 10500+0-0(0/0)=10500[A×2@3000:6000,B×1@4500:4500]");
        pin(OnlineSale.LIMITED_PRICE_AND_CUT, "S1{CUT=1333}→CUT 建议 S1:CUT+null=1333",
                "9450|0|1333|8117 S1 9450+0-1333(0/1333)=8117[A×2@2450:4209:PRICE 1080,B×1@4550:3908] "
                        + "CUT=1333/1333 FLASH=0/1080",
                "9400|0|1333|8067 S1 9400+0-1333(0/1333)=8067[A×2@2450:4205:PRICE 1100,B×1@4500:3862] "
                        + "CUT=1333/1333 FLASH=0/1100");
        pin(OnlineSale.GIFT_AND_CUT, "S1{CUT=1333}→CUT 建议 S1:CUT+null=1333",
                "11750|0|1333|10417 S1 11750+0-1333(0/1333)=10417[C×6@1200:6383,C×3@0:null:GIFT "
                        + "3600,B×1@4550:4034] CUT=1333/1333 GIFT=0/3600",
                "11700|0|1333|10367 S1 11700+0-1333(0/1333)=10367[C×6@1200:6380,C×3@0:null:GIFT "
                        + "3600,B×1@4500:3987] CUT=1333/1333 GIFT=0/3600");
        pin(OnlineSale.CUT_BUDGET_LOW, "S1{CUT=500}→CUT 建议 S1:CUT+null=500",
                "10530|0|500|10030 S1 10530+0-500(0/500)=10030[A×2@2990:5696,B×1@4550:4334] CUT=500/500",
                "10500|0|500|10000 S1 10500+0-500(0/500)=10000[A×2@3000:5714,B×1@4500:4286] CUT=500/500");
        pin(OnlineSale.SHOP_COUPON_PERCENT, " 建议 +CP-SHOP=543",
                "17270|0|543|16727 S1 7540+0-377(0/377)=7163[A×1@2990:2841,B×1@4550:4322] S2 "
                        + "3330+0-166(0/166)=3164[D×1@3330:3164] S3 6400+0-0(0/0)=6400[E×1@6400:6400] CP-SHOP=543",
                "17200|0|540|16660 S1 7500+0-375(0/375)=7125[A×1@3000:2850,B×1@4500:4275] S2 "
                        + "3300+0-165(0/165)=3135[D×1@3300:3135] S3 6400+0-0(0/0)=6400[E×1@6400:6400] CP-SHOP=540");
        pin(OnlineSale.PLATFORM_ACTIVITY, "S1{PLATFORM=999}→PLATFORM 建议 S1:PLATFORM+null=999",
                "10530|0|999|9531 S1 10530+0-999(399/600)=9531[A×2@2990:5413,B×1@4550:4118] PLATFORM=999/399",
                "10500|0|999|9501 S1 10500+0-999(399/600)=9501[A×2@3000:5429,B×1@4500:4072] PLATFORM=999/399");
        pin(OnlineSale.PLATFORM_ACTIVITY_OFFLINE, "",
                "10530|0|0|10530 S1 10530+0-0(0/0)=10530[A×2@2990:5980,B×1@4550:4550]",
                "10500|0|0|10500 S1 10500+0-0(0/0)=10500[A×2@3000:6000,B×1@4500:4500]");
        pin(OnlineSale.PLATFORM_COUPON_CASH, " 建议 +CP-PLATFORM=1000",
                "12720|0|1000|11720 S1 2990+0-235(235/0)=2755[A×1@2990:2755] S2 "
                        + "3330+0-262(262/0)=3068[D×1@3330:3068] S3 6400+0-503(503/0)=5897[E×1@6400:5897] "
                        + "CP-PLATFORM=1000",
                "12700|0|1000|11700 S1 3000+0-236(236/0)=2764[A×1@3000:2764] S2 "
                        + "3300+0-260(260/0)=3040[D×1@3300:3040] S3 6400+0-504(504/0)=5896[E×1@6400:5896] "
                        + "CP-PLATFORM=1000");
        pin(OnlineSale.FREIGHT, "",
                "7540|800|0|8340 S1 7540+800-0(0/0)=8340[A×1@2990:2990,B×1@4550:4550]",
                "7500|800|0|8300 S1 7500+800-0(0/0)=8300[A×1@3000:3000,B×1@4500:4500]");
        pin(OnlineSale.FREIGHT_AND_LIMITED_PRICE, "",
                "9450|800|0|10250 S1 9450+800-0(0/0)=10250[A×2@2450:4900:PRICE 1080,B×1@4550:4550] "
                        + "FLASH=0/1080",
                "9400|800|0|10200 S1 9400+800-0(0/0)=10200[A×2@2450:4900:PRICE 1100,B×1@4500:4500] "
                        + "FLASH=0/1100");
        pin(OnlineSale.POINTS, " 建议 +CP-SHOP=526",
                "10530|0|526|10004 S1 10530+0-526(0/526)=10004[A×2@2990:5681,B×1@4550:4323] CP-SHOP=526 积分按 "
                        + "10004[5681,4323]",
                "10500|0|525|9975 S1 10500+0-525(0/525)=9975[A×2@3000:5700,B×1@4500:4275] CP-SHOP=525 积分按 "
                        + "9975[5700,4275]");
        pin(OnlineSale.GROUP_PRICE, " 建议 +CP-SHOP=300",
                "4000|0|300|3700 S1 4000+0-300(0/300)=3700[A×2@2000:3700] CP-SHOP=300",
                "4000|0|300|3700 S1 4000+0-300(0/300)=3700[A×2@2000:3700] CP-SHOP=300");
        pin(OnlineSale.EVERYTHING, "S1{PLATFORM=999,CUT=500}→PLATFORM S2{STORE2=777,CUT=500}→STORE2 建议 "
                        + "S1:PLATFORM,S2:STORE2+CP-SHOP=2553",
                "23730|0|2553|21177 S1 14000+0-1648(399/1249)=12352[A×2@2450:4323:PRICE 1080,B×2@4550:8029] "
                        + "S2 3330+0-905(0/905)=2425[D×1@3330:2425] S3 6400+0-0(0/0)=6400[E×1@6400:6400] "
                        + "PLATFORM=999/399 STORE2=777/777 FLASH=0/1080 CP-SHOP=777",
                "23600|0|2547|21053 S1 13900+0-1644(399/1245)=12256[A×2@2450:4320:PRICE 1100,B×2@4500:7936] "
                        + "S2 3300+0-903(0/903)=2397[D×1@3300:2397] S3 6400+0-0(0/0)=6400[E×1@6400:6400] "
                        + "PLATFORM=999/399 STORE2=777/777 FLASH=0/1100 CP-SHOP=771");
    }

    @AfterEach
    void logout() {
        SecurityContextHolder.clearContext();
    }

    @ParameterizedTest
    @EnumSource
    void renminbi(OnlineSale sale) {
        check(sale, "CNY", 1);
    }

    /** 旧算法不认台币的整元：减额照样带角分 */
    @ParameterizedTest
    @EnumSource
    void taiwanDollars(OnlineSale sale) {
        check(sale, "TWD", 2);
    }

    private static void check(OnlineSale sale, String currency, int column) {
        var checkout = new OnlineCheckout(currency);
        var cmd = sale.cart.apply(checkout);
        var preview = checkout.orders.preview(cmd);
        String placed = checkout.placed(cmd);
        // 确认页显示的就是提交后要付的
        assertThat(placed).startsWith(preview.amount().goodsMinor() + "|" + preview.amount().freightMinor() + "|"
                + preview.amount().discountMinor() + "|" + preview.amount().payableMinor() + " ");
        var pinned = PINNED.get(sale);
        assertThat(placed).isEqualTo(pinned.get(column));
        if (column == 1) assertThat(offers(preview.offers())).isEqualTo(pinned.getFirst());
    }

    static String offers(OrderVO.Offers offers) {
        return offers == null ? "" : offers.merchants().stream().map(m -> m.storeNo() + "{" + m.options().stream()
                .map(o -> o.activityNo() + "=" + o.amountMinor()).collect(Collectors.joining(",")) + "}→" + m.chosen())
                .collect(Collectors.joining(" ")) + " 建议 " + offers.suggestedChoices().stream()
                        .map(c -> c.storeNo() + ":" + c.activityNo()).collect(Collectors.joining(",")) + "+"
                + offers.suggestedCouponNo() + "=" + offers.suggestedDiscountMinor();
    }
}
