package ai.neargo.shop.trade;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.neargo.shop.CashStepsFixture;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.pricing.MerchantTaxSnapshot;
import ai.neargo.shop.common.pricing.MoneyMinor;
import ai.neargo.shop.common.pricing.PriceTaxMode;
import ai.neargo.shop.common.pricing.PricingSnapshotHash;
import ai.neargo.shop.common.pricing.PricingUnit;
import ai.neargo.shop.common.pricing.TaxClass;
import ai.neargo.shop.common.pricing.TaxSettingDefinition;
import ai.neargo.shop.promotion.port.OrderBenefitPortImpl;
import ai.neargo.shop.promotion.service.OrderActivityService;
import ai.neargo.shop.spi.marketing.CouponPort;
import ai.neargo.shop.spi.member.MemberQueryPort;
import ai.neargo.shop.spi.member.PosSaleMemberPort;
import ai.neargo.shop.spi.product.GoodsPricingPolicyFacts;
import ai.neargo.shop.spi.product.GoodsPricingPolicyPort;
import ai.neargo.shop.spi.product.GoodsQueryPort;
import ai.neargo.shop.spi.trade.IndustryStoreOrderPort.Discount;
import ai.neargo.shop.spi.trade.PricingCheckoutPort.Activities;
import ai.neargo.shop.spi.trade.PricingCheckoutPort.Manual;
import ai.neargo.shop.spi.trade.PricingCheckoutPort.QuoteVO;
import ai.neargo.shop.spi.trade.PricingCheckoutPort.Selection;
import ai.neargo.shop.spi.trade.PricingFeeFacts;
import ai.neargo.shop.spi.trade.PricingSourceFacts;
import ai.neargo.shop.spi.trade.PricingSourceFactsPort.Component;
import ai.neargo.shop.spi.trade.PricingSourceFactsPort.Credentials;
import ai.neargo.shop.spi.trade.PricingSourceFactsPort.Kind;
import ai.neargo.shop.spi.trade.PricingSourceFactsPort.Scope;
import ai.neargo.shop.spi.trade.PricingSourceRef;
import ai.neargo.shop.trade.assembler.PricingQuoteAssembler;
import ai.neargo.shop.trade.dto.PricingPreparation.Prepared;
import ai.neargo.shop.trade.dto.PricingPreparation.RuntimeConfig;
import ai.neargo.shop.trade.dto.PricingQuoteCommands;
import ai.neargo.shop.common.pricing.PricingFeeEngine;
import ai.neargo.shop.trade.policy.PricingRuntimeConfigPolicy;
import ai.neargo.shop.trade.service.PriceQuoteService;
import ai.neargo.shop.trade.service.PricingPreparationService;
import ai.neargo.shop.trade.service.impl.PricingCheckoutServiceImpl;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/**
 * 先付单报价带优惠（零售-先付单用活动券与整单折扣 §7）：菜 200 元（120 + 80）、服务费一成 20 元，含税 5%；
 * A1 是满 100 减 20 的整单活动，CP-1 是 30 元券，会员 M1 的顾客号是 USER-1。
 */
class PrepaidBenefitQuoteTest {
    private static final Instant NOW = Instant.parse("2026-10-23T08:00:00Z");
    private static final Scope SCOPE = new Scope("MAIN", "E", "A");
    private static final PricingSourceRef CART = new PricingSourceRef("FOOD", "CART", "C", 4, null, null);
    private static final Activities A1 = new Activities(null, List.of("A1"));
    private static final Manual NINETY = new Manual("PERCENT", null, 9_000, "熟客");

    private final PricingPreparationService preparations = mock(PricingPreparationService.class);
    private final PriceQuoteService quotes = mock(PriceQuoteService.class);
    private final PricingQuoteAssembler assembler = new PricingQuoteAssembler();
    private final OrderActivityService activities = mock(OrderActivityService.class);
    private final CouponPort coupons = mock(CouponPort.class);
    private final PosSaleMemberPort members = mock(PosSaleMemberPort.class);
    private final GoodsQueryPort goods = mock(GoodsQueryPort.class);
    private PricingCheckoutServiceImpl service;
    private PricingQuoteCommands.QuoteVO stored;

    @BeforeEach
    void wire() throws Exception {
        service = new PricingCheckoutServiceImpl(preparations, quotes, assembler, goods,
                new OrderBenefitPortImpl(activities, coupons, CashStepsFixture.taiwan(), mock(MemberQueryPort.class)),
                members, CashStepsFixture.taiwan(), Clock.fixed(NOW, ZoneOffset.UTC));
        when(goods.snapshot(anyList(), anyMap())).thenReturn(Map.of());
        when(members.requireUser("MAIN", "E", "A", "M1")).thenReturn("USER-1");
        activity(2_000);
        when(coupons.allocate(eq("USER-1"), eq("CP-1"), anyList())).thenReturn(new CouponPort.Allocation(3_000, true,
                List.of(new CouponPort.MerchantDiscount("E", 3_000, "A")), "三十元券"));
        source(prepared(null, 12_000, 8_000, true));
    }

    @Test
    void activityAndCouponComeOffTheDishesAndLeaveTheServiceChargeAlone() {
        var quote = staff(select(A1, "CP-1", "M1", null));

        assertThat(quote.totals().receivableMinor()).as("200 − 20 − 30 + 20").isEqualTo(17_000);
        assertThat(quote.totals().discountMinor()).isEqualTo(5_000);
        assertThat(quote.totals().feeMinor()).isEqualTo(2_000);
        assertThat(quote.discounts()).containsExactly(new Discount("ACTIVITY", "A1", "满百减二十", 2_000),
                new Discount("COUPON", "CP-1", "三十元券", 3_000));
        assertThat(quote.manual()).isNull();
        adds(quote);
        // 券按活动之后的菜钱算，服务费不进门槛
        verify(coupons, atLeastOnce()).allocate("USER-1", "CP-1",
                List.of(new CouponPort.MerchantAmount("E", 18_000, "A")));
        assertThat(columns()).containsExactly(2_000L, 3_000L, 0L);
        // 新版整单活动按整车算，服务费不能交给它
        verify(activities, atLeastOnce()).evaluate("MAIN", "E", "A", "USER-1", "TWD", "A1", List.of(
                new OrderActivityService.Line("G1", null, 1, 12_000),
                new OrderActivityService.Line("G2", null, 1, 8_000)));
    }

    @Test
    void ninetyPercentIsTakenAfterTheActivityAndOnlyFromTheDishes() {
        var quote = staff(select(A1, null, null, NINETY));

        assertThat(quote.totals().receivableMinor()).as("180 × 0.9 + 20").isEqualTo(18_200);
        assertThat(quote.discounts()).containsExactly(new Discount("ACTIVITY", "A1", "满百减二十", 2_000),
                new Discount("MANUAL", null, "熟客", 1_800));
        assertThat(quote.manual()).isEqualTo(NINETY);
        adds(quote);
        assertThat(columns()).containsExactly(2_000L, 0L, 1_800L);
        assertThat(service.getStaff(SCOPE, "U", CART, "PQ")).isEqualTo(quote);
        assertThat(service.revalidateStaff(SCOPE, "U", CART, "PQ", quote.confirmationDigest())).isEqualTo(quote);
    }

    @Test
    void quotesWithoutBenefitsAreTheSameAsBefore() {
        var plain = staff(Selection.none());
        String facts = stored.factsHash() + stored.requestHash() + stored.economicsHash();
        assertThat(plain.totals().receivableMinor()).isEqualTo(22_000);
        assertThat(stored.resultSnapshot()).doesNotContain("benefits");
        var json = JsonMapper.builder().build();
        assertThat(json.writeValueAsString(plain)).doesNotContain("discounts", "manual");
        assertThat(json.writeValueAsString(Selection.none()))
                .isEqualTo("{\"couponNos\":[],\"storedValueAccountNo\":null,\"pointsToUse\":null}");
        assertThat(json.readValue(json.writeValueAsString(select(A1, "CP-1", "M1", null)), Selection.class))
                .isEqualTo(select(A1, "CP-1", "M1", null));

        // 明说不用活动、只带会员号：价钱不变，会员号留给建单核对
        for (var same : List.of(select(new Activities("NONE", null), null, null, null),
                select(null, null, "M1", null))) {
            var quote = staff(same);
            assertThat(quote.totals()).isEqualTo(plain.totals());
            assertThat(quote.discounts()).isNull();
            assertThat(stored.factsHash() + stored.requestHash() + stored.economicsHash()).isNotEqualTo(facts);
        }
        verify(activities, never()).evaluate(any(), any(), any(), any(), any(), any(), anyList());
    }

    @Test
    void aRequestThatGotNothingOffSaysSo() throws Exception {
        when(activities.running("MAIN", "E", "A")).thenReturn(List.of());
        assertThat(staff(select(new Activities("AUTO", null), null, null, null)).discounts()).isEmpty();

        // 标价带零头：抹掉的记成「取整」，但店员没有打折，不要授权
        source(prepared(null, 12_050, 8_000, false));
        var quote = staff(select(new Activities("AUTO", null), null, null, null));
        assertThat(quote.discounts()).containsExactly(new Discount("MANUAL", null, "取整", 50));
        assertThat(quote.manual()).isNull();
        adds(quote);
    }

    @Test
    void whatCannotBeUsedTogetherOrByThisPersonIsRefused() throws Exception {
        refused(ErrorCode.BAD_REQUEST, () -> staff(select(null, "CP-1", "M1", NINETY)));
        refused(ErrorCode.BAD_REQUEST, () -> staff(select(null, "CP-1", null, null)));
        refused(ErrorCode.BAD_REQUEST,
                () -> staff(new Selection(List.of("CP-1", "CP-2"), null, null, null, "M1", null)));
        refused(ErrorCode.BAD_REQUEST, () -> staff(select(new Activities("BEST", null), null, null, null)));
        refused(ErrorCode.PRICING_OWNER_UNSUPPORTED, () -> staff(new Selection(List.of(), "SV", null, A1, null, null)));
        verify(quotes, never()).save(any(), any(), any());
    }

    @Test
    void atLeastOneDollarIsLeftAndADiscountTakesSomethingOff() {
        refused(ErrorCode.STORE_ORDER_TOTAL_INVALID,
                () -> staff(select(null, null, null, new Manual("AMOUNT", 20_100L, null, "超过菜钱"))));
        refused(ErrorCode.STORE_ORDER_TOTAL_INVALID,
                () -> staff(select(null, null, null, new Manual("AMOUNT", 99L, null, "不到一元"))));
        // 菜减光了还有服务费，收得到
        assertThat(staff(select(null, null, null, new Manual("AMOUNT", 20_000L, null, "菜免单"))).totals()
                .receivableMinor()).isEqualTo(2_000);
    }

    /** 有角分的币种：折到五毛也不行，与整桌结帐同一个下限 */
    @Test
    void aCurrencyWithCentsAlsoKeepsOneWholeUnit() throws Exception {
        source(prepared(null, 12_000, 8_000, false, "CNY"));
        refused(ErrorCode.STORE_ORDER_TOTAL_INVALID,
                () -> staff(select(null, null, null, new Manual("AMOUNT", 19_950L, null, "剩五毛"))));
        assertThat(staff(select(null, null, null, new Manual("AMOUNT", 19_900L, null, "剩一元"))).totals()
                .receivableMinor()).isEqualTo(100);
    }

    @Test
    void nothingLeftToCollectIsRefused() throws Exception {
        source(prepared(null, 12_000, 8_000, false));
        refused(ErrorCode.STORE_ORDER_TOTAL_INVALID,
                () -> staff(select(null, null, null, new Manual("AMOUNT", 20_000L, null, "全免"))));
        activity(20_000);
        refused(ErrorCode.STORE_ORDER_TOTAL_INVALID, () -> staff(select(A1, null, null, null)));
    }

    @Test
    void customersUseTheirOwnCouponsAndNeverGiveThemselvesADiscount() throws Exception {
        var guest = new Credentials("H5", "secret", null);
        var member = new Credentials("H5", "secret", "USER-1");
        var prepared = prepared("H5", 12_000, 8_000, true);
        for (var who : List.of(guest, member)) {
            when(preparations.customer(CART, who)).thenReturn(prepared);
            when(preparations.confirmCustomer(CART, who, prepared.preparationHash())).thenReturn(prepared);
        }
        refused(ErrorCode.BAD_REQUEST, () -> customer(member, select(null, null, null, NINETY)));
        refused(ErrorCode.BAD_REQUEST, () -> customer(member, select(null, null, "M1", null)));
        refused(ErrorCode.BAD_REQUEST, () -> customer(guest, select(null, "CP-1", null, null)));

        assertThat(customer(guest, select(A1, null, null, null)).totals().receivableMinor()).isEqualTo(20_000);
        var quote = customer(member, select(A1, "CP-1", null, null));
        assertThat(quote.totals().receivableMinor()).isEqualTo(17_000);
        assertThat(service.revalidateCustomer(CART, member, "PQ", quote.confirmationDigest())).isEqualTo(quote);
    }

    @Test
    void benefitsThatChangedAfterTheQuoteStopTheOrder() {
        var quote = staff(select(A1, "CP-1", "M1", null));
        activity(1_000);
        refused(ErrorCode.CONFLICT, () -> service.revalidateStaff(SCOPE, "U", CART, "PQ", quote.confirmationDigest()));
        when(activities.evaluate(any(), any(), any(), any(), any(), eq("A1"), anyList())).thenReturn(null);
        refused(ErrorCode.CONFLICT, () -> service.revalidateStaff(SCOPE, "U", CART, "PQ", quote.confirmationDigest()));
        activity(2_000);
        when(coupons.allocate(any(), any(), anyList())).thenThrow(BizException.of(ErrorCode.COUPON_NOT_APPLICABLE));
        refused(ErrorCode.COUPON_NOT_APPLICABLE,
                () -> service.revalidateStaff(SCOPE, "U", CART, "PQ", quote.confirmationDigest()));
    }

    // ------------------------------------------------------------------

    private void activity(long minor) {
        when(activities.evaluate(any(), any(), any(), any(), any(), eq("A1"), anyList())).thenAnswer(call -> {
            List<OrderActivityService.Line> lines = call.getArgument(6);
            return new OrderActivityService.Offer("A1", "满百减二十", minor, lines.stream().mapToLong(
                    l -> l.quantity() * l.unitPriceMinor()).toArray(), true, "V1");
        });
    }

    private static Selection select(Activities activities, String coupon, String member, Manual manual) {
        return new Selection(coupon == null ? List.of() : List.of(coupon), null, null, activities, member, manual);
    }

    private QuoteVO staff(Selection selection) {
        return service.quoteStaff(SCOPE, "U", CART, selection, "KEY");
    }

    private QuoteVO customer(Credentials who, Selection selection) {
        return service.quoteCustomer(CART, who, selection, "KEY");
    }

    /** 每行实付加起来等于应收；税按每行折后的金额算，与照应收开的发票一样 */
    private static void adds(QuoteVO quote) {
        assertThat(quote.lines().stream().mapToLong(l -> l.receivableMinor()).sum())
                .isEqualTo(quote.totals().receivableMinor());
        long tax = quote.lines().stream().mapToLong(l -> l.taxMinor()).sum();
        assertThat(tax).isEqualTo(quote.totals().taxMinor());
        assertThat(tax).isCloseTo(Math.round(quote.totals().receivableMinor() * 5 / 105d),
                within(2L));
    }

    /** 报价头上活动、券、人工三列 */
    private List<Long> columns() {
        var amounts = JsonMapper.builder().build().readTree(stored.resultSnapshot()).path("amounts");
        return List.of(amounts.path("activityDiscountMinor").asLong(), amounts.path("couponDiscountMinor").asLong(),
                amounts.path("manualDiscountMinor").asLong());
    }

    private static void refused(ErrorCode code, ThrowingCallable action) {
        assertThatThrownBy(action).isInstanceOfSatisfying(BizException.class,
                e -> assertThat(e.errorCode()).isEqualTo(code));
    }

    private void source(Prepared prepared) {
        when(preparations.staff(SCOPE, CART)).thenReturn(prepared);
        when(preparations.confirmStaff(SCOPE, CART, prepared.preparationHash())).thenReturn(prepared);
        when(quotes.save(any(), any(), eq("KEY"))).thenAnswer(call -> {
            PricingQuoteCommands.Context context = call.getArgument(0);
            var evidence = assembler.prepare(context, call.getArgument(1), prepared.rules().config().canonicalJson());
            stored = new PricingQuoteCommands.QuoteVO("PQ", "READY", NOW.plusSeconds(120).toString(),
                    evidence.factsHash(), evidence.requestHash(), evidence.economicsHash(), evidence.factsSnapshot(),
                    evidence.configSnapshot(), evidence.planSnapshot(), evidence.resultSnapshot(), null);
            return stored;
        });
        when(quotes.get(any(), eq("PQ"))).thenAnswer(call -> stored);
    }

    private static Prepared prepared(String subject, long first, long second, boolean charged) throws Exception {
        return prepared(subject, first, second, charged, "TWD");
    }

    private static Prepared prepared(String subject, long first, long second, boolean charged, String currency)
            throws Exception {
        var snapshot = PricingSourceFacts.freeze(SCOPE, subject, CART, "POS", "a".repeat(64), List.of(
                new Component(Kind.MAIN, unit("L1", "1", first, currency)),
                new Component(Kind.MAIN, unit("L2", "2", second, currency))));
        var row = PricingRuntimeFixture.revision();
        var config = PricingRuntimeConfigPolicy.verify(row, PricingRuntimeFixture.CAPS);
        var runtime = new RuntimeConfig(SCOPE, "FOOD", "CONF", "R", 1, "TR", "PRICING_RULE_SPEC_V5",
                row.ruleCatalogVersion(), config, null, "b".repeat(64));
        // 第一道没有标「可参加促销」：活动与券都不看这个标记，与整桌结帐相同
        var policies = GoodsPricingPolicyFacts.freeze(new GoodsPricingPolicyPort.Scope("MAIN", "E", "A"),
                List.of(new GoodsPricingPolicyPort.Policy("P1", "G1", "S1", 1, false, TaxClass.STANDARD),
                        new GoodsPricingPolicyPort.Policy("P2", "G2", "S2", 1, true, TaxClass.STANDARD)));
        var tax = new MerchantTaxSnapshot("MAIN", "E", "A", 1, MerchantTaxSnapshot.Source.PLATFORM_DEFAULT, "PLATFORM",
                1, 500, PriceTaxMode.INCLUSIVE, new TaxSettingDefinition(true, 500, PriceTaxMode.INCLUSIVE)
                        .snapshotHash("PLATFORM_DEFAULT:PLATFORM", 1));
        if (!charged) return new Prepared(snapshot, runtime, tax, policies, NOW.plusSeconds(180), "d".repeat(64));
        var fee = new PricingFeeEngine().calculate(snapshot.prices(),
                new PricingFeeFacts.Source("FEE", "FR1", "T1", PricingFeeFacts.Kind.SERVICE, BigDecimal.ONE, "TABLE",
                        List.of("L1", "L2"), null),
                new PricingFeeFacts.Rule(SCOPE, "FEE", "FR1", 0, "ACTIVE", new PricingFeeFacts.Definition(
                        PricingFeeFacts.Kind.SERVICE, PricingFeeFacts.Method.PERCENT, "TABLE", "TWD", 0, 1_000,
                        TaxClass.STANDARD)),
                new PricingFeeFacts.ScopeBasis("T1", "FEE", "TWD", 0, 0, 0), List.of(), 100);
        var plan = new PricingFeeFacts.Plan(List.of(fee), PricingSnapshotHash.of(List.of(fee)));
        return new Prepared(snapshot, runtime, tax, policies, NOW.plusSeconds(180), "e".repeat(64), plan);
    }

    private static PricingUnit unit(String line, String no, long minor, String currency) {
        return new PricingUnit(line, no.repeat(64), "G" + no, "S" + no, "V", "I" + no, BigDecimal.ZERO, BigDecimal.ONE,
                new MoneyMinor(currency, minor), new MoneyMinor(currency, minor));
    }
}
