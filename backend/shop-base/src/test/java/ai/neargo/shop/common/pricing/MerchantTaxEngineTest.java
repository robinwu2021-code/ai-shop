package ai.neargo.shop.common.pricing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static ai.neargo.shop.common.pricing.TaxTestData.line;
import static ai.neargo.shop.common.pricing.TaxTestData.portion;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;
import ai.neargo.shop.common.pricing.MerchantTaxSnapshot.Source;
import ai.neargo.shop.common.pricing.TaxEngine.Line;

class MerchantTaxEngineTest {
    private final TaxEngine engine = new TaxEngine();

    @Test
    void bothModesUseExactSharedArithmeticWithoutRegistrationOrRegionalProfile() {
        var exclusive = estimate(10000, 500, PriceTaxMode.EXCLUSIVE);
        assertThat(exclusive.invoiceNet().minor()).isEqualTo(10000);
        assertThat(exclusive.invoiceTax().minor()).isEqualTo(500);
        assertThat(exclusive.invoiceGross().minor()).isEqualTo(10500);
        var inclusive = estimate(10000, 500, PriceTaxMode.INCLUSIVE);
        assertThat(inclusive.invoiceNet().minor()).isEqualTo(9524);
        assertThat(inclusive.invoiceTax().minor()).isEqualTo(476);
        assertThat(inclusive.invoiceGross().minor()).isEqualTo(10000);
    }

    /** 没有写算法名的（以前的报价、台湾以外）：每个发票行各算一次，算到分。三件各 NT$50 是 7.14 元 */
    @Test
    void withoutAnAlgorithmEveryInvoiceLineIsRoundedToTheCent() {
        var result = engine.estimateConfigured(List.of(twd("A", 5_000), twd("B", 5_000), twd("C", 5_000)),
                snapshot(500, PriceTaxMode.INCLUSIVE), "a".repeat(64), 1);
        assertThat(result.invoiceTax().minor()).isEqualTo(714);
        assertThat(result.lines()).extracting(l -> l.tax().minor()).containsExactly(238L, 238L, 238L);
    }

    /** 台湾：整张单只算一次、算到元（TDD-试算与报价统一 §3.5）。三件各 NT$50 从 7.14 元变成 7 元 */
    @Test
    void taiwanTaxesTheWholeOrderOnceInDollars() {
        var result = taiwan(5_000, 5_000, 5_000);
        assertThat(result.invoiceTax().minor()).isEqualTo(700);
        assertThat(result.invoiceNet().minor()).isEqualTo(14_300);
        // 摊到行的只给统计与部分退款用，都是整元，余下的给前面的行
        assertThat(result.lines()).extracting(l -> l.tax().minor()).containsExactly(300L, 200L, 200L);
        assertThat(taiwan(110_000).invoiceTax().minor()).isEqualTo(5_200);
        assertThat(taiwan(9_500).invoiceTax().minor()).isEqualTo(500);
    }

    /** 免税行不进应税合计，也不分到税 */
    @Test
    void taiwanTaxesOnlyTheTaxableLines() {
        var exempt = new Line(twd("B", 20_000).source(), TaxClass.EXEMPT, PriceTaxMode.INCLUSIVE,
                new MoneyMinor("TWD", 20_000));
        var result = engine.estimateConfigured(List.of(twd("A", 10_500), exempt),
                snapshot(500, PriceTaxMode.INCLUSIVE).forTaiwan(), "a".repeat(64), 1);
        assertThat(result.lines()).extracting(l -> l.tax().minor()).containsExactly(500L, 0L);
    }

    /** 台湾的门店不能设未税、不能设别的税率；免用统一发票的小规模营业人是 0 */
    @Test
    void taiwanAlgorithmOnlyTakesLegalSettingsAndCurrency() {
        assertThatThrownBy(() -> snapshot(500, PriceTaxMode.EXCLUSIVE).forTaiwan())
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> snapshot(600, PriceTaxMode.INCLUSIVE).forTaiwan())
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(engine.estimateConfigured(List.of(twd("A", 10_500)),
                snapshot(0, PriceTaxMode.INCLUSIVE).forTaiwan(), "a".repeat(64), 1).invoiceTax().minor()).isZero();
        assertThatThrownBy(() -> engine.estimateConfigured(
                List.of(line("A", 10_500, TaxClass.STANDARD, PriceTaxMode.INCLUSIVE)),
                snapshot(500, PriceTaxMode.INCLUSIVE).forTaiwan(), "a".repeat(64), 1))
                .hasMessage("TAX_CURRENCY_MISMATCH");
    }

    /** 以前的报价没有算法名：读回来仍是旧算法，写出去还是原来那几个字段，指纹不变 */
    @Test
    void quotesFrozenBeforeTheAlgorithmNameStayAsTheyWere() {
        var old = snapshot(500, PriceTaxMode.INCLUSIVE);
        var json = new ObjectMapper();
        var written = json.writeValueAsString(old);
        assertThat(written).doesNotContain("algorithm");
        assertThat(json.readValue(written, MerchantTaxSnapshot.class)).isEqualTo(old);
        assertThat(PricingSnapshotHash.of(old)).isEqualTo(PricingSnapshotHash.of(json.readTree(written)));
        var taiwan = json.writeValueAsString(old.forTaiwan());
        assertThat(taiwan).contains("TW_INVOICE_HALF_UP_V1");
        assertThat(json.readValue(taiwan, MerchantTaxSnapshot.class)).isEqualTo(old.forTaiwan());
        assertThat(PricingSnapshotHash.of(old)).isNotEqualTo(PricingSnapshotHash.of(old.forTaiwan()));
    }

    /** 与原来开票用的「合计 − 四舍五入(合计 ÷ 1.05)」逐元相等，负数（折扣行）也一样 */
    @Test
    void sharedFormulaEqualsTheFormerInvoiceFormula() {
        for (long gross = -5_000; gross <= 5_000; gross++) {
            long net = BigDecimal.valueOf(gross).divide(new BigDecimal("1.05"), 0, RoundingMode.HALF_UP).longValue();
            assertThat(TwInvoiceTax.taxIn(gross, 500, 1)).as("%s 元", gross).isEqualTo(gross - net);
            assertThat(TwInvoiceTax.taxIn(gross * 100, 500, 100)).isEqualTo((gross - net) * 100);
        }
    }

    private TaxEngine.ConfiguredTaxResult taiwan(long... amounts) {
        var lines = new java.util.ArrayList<Line>();
        for (long amount : amounts) lines.add(twd("L" + lines.size(), amount));
        return engine.estimateConfigured(lines, snapshot(500, PriceTaxMode.INCLUSIVE).forTaiwan(), "a".repeat(64), 1);
    }

    private static Line twd(String ref, long amount) {
        var money = new MoneyMinor("TWD", amount);
        return new Line(new PricingUnit(ref, null, "G", "S", "R", ref, java.math.BigDecimal.ZERO,
                java.math.BigDecimal.ONE, money, money), TaxClass.STANDARD, PriceTaxMode.INCLUSIVE, money);
    }

    @Test
    void zeroAndMaximumRatesRemainExplicit() {
        assertThat(estimate(999, 0, PriceTaxMode.EXCLUSIVE).invoiceTax().minor()).isZero();
        assertThat(estimate(999, 10000, PriceTaxMode.EXCLUSIVE).invoiceGross().minor()).isEqualTo(1998);
        assertThat(estimate(999, 10000, PriceTaxMode.INCLUSIVE).invoiceTax().minor()).isEqualTo(500);
    }

    @Test
    void portionsKeepOriginalInvoiceRoundingAndPartialAaCannotBeRetaxed() {
        var first = portion("L1", "INV", 0, 1, 10, TaxClass.STANDARD, PriceTaxMode.EXCLUSIVE);
        var second = portion("L1", "INV", 1, 2, 10, TaxClass.STANDARD, PriceTaxMode.EXCLUSIVE);
        var full = new MoneyMinor("AED", 20);
        var lines = List.of(new Line(first.source(), first.taxClass(), first.priceMode(), full),
                new Line(second.source(), second.taxClass(), second.priceMode(), full));
        var result = engine.estimateConfigured(lines, snapshot(500, PriceTaxMode.EXCLUSIVE), "a".repeat(64), 1);
        assertThat(result.lines()).hasSize(1);
        assertThat(result.invoiceTax().minor()).isEqualTo(1);
        assertThatThrownBy(() -> engine.estimateConfigured(lines.subList(0, 1),
                snapshot(500, PriceTaxMode.EXCLUSIVE), "a".repeat(64), 1))
                .hasMessage("TAX_INVOICE_LINE_INCOMPLETE");
        var separate = List.of(line("A", 10, TaxClass.STANDARD, PriceTaxMode.EXCLUSIVE),
                line("B", 10, TaxClass.STANDARD, PriceTaxMode.EXCLUSIVE));
        assertThat(engine.estimateConfigured(separate, snapshot(500, PriceTaxMode.EXCLUSIVE),
                "a".repeat(64), 1).invoiceTax().minor()).isEqualTo(2);
    }

    @Test
    void malformedSnapshotsAndUnknownClassesCannotProducePartialResults() {
        var snapshot = snapshot(500, PriceTaxMode.EXCLUSIVE);
        assertThatThrownBy(() -> new MerchantTaxSnapshot("MAIN", "M1", "S1", 2, Source.MERCHANT_CUSTOM,
                "M1", 1, 500, PriceTaxMode.EXCLUSIVE, snapshot.contentHash()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new MerchantTaxSnapshot("MAIN", "M1", "S1", 1, Source.MERCHANT_CUSTOM,
                "M1", 1, 600, PriceTaxMode.EXCLUSIVE, snapshot.contentHash()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> engine.estimateConfigured(List.of(line("A", 10, TaxClass.UNKNOWN,
                PriceTaxMode.EXCLUSIVE)), snapshot, "a".repeat(64), 1)).hasMessage("TAX_CLASS_UNKNOWN");
        assertThatThrownBy(() -> engine.estimateConfigured(List.of(line("A", 10, TaxClass.STANDARD,
                PriceTaxMode.INCLUSIVE)), snapshot, "a".repeat(64), 1)).hasMessage("TAX_PRICE_MODE_MISMATCH");
    }

    @Test
    void unsafeGrossOverflowIsRejectedAndHistoricalResultDoesNotChange() {
        var previous = estimate(10000, 500, PriceTaxMode.EXCLUSIVE);
        estimate(10000, 700, PriceTaxMode.INCLUSIVE);
        assertThat(previous.invoiceGross().minor()).isEqualTo(10500);
        assertThat(previous.snapshot().rateBp()).isEqualTo(500);
        assertThatThrownBy(() -> estimate(9007199254740991L, 10000, PriceTaxMode.EXCLUSIVE))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private TaxEngine.ConfiguredTaxResult estimate(long amount, int rate, PriceTaxMode mode) {
        return engine.estimateConfigured(List.of(line("A", amount, TaxClass.STANDARD, mode)),
                snapshot(rate, mode), "a".repeat(64), 1);
    }

    private MerchantTaxSnapshot snapshot(int rate, PriceTaxMode mode) {
        return new MerchantTaxSnapshot("MAIN", "M1", "S1", 1, Source.MERCHANT_CUSTOM, "M1", 1, rate, mode,
                new TaxSettingDefinition(true, rate, mode).snapshotHash("MERCHANT_CUSTOM:M1", 1));
    }
}
