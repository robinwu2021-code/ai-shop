package ai.neargo.shop.invoicebridge;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.common.pricing.MerchantTaxSnapshot;
import ai.neargo.shop.common.pricing.MoneyMinor;
import ai.neargo.shop.common.pricing.PriceTaxMode;
import ai.neargo.shop.common.pricing.PricingFacts;
import ai.neargo.shop.common.pricing.PricingFeeEngine;
import ai.neargo.shop.common.pricing.PricingFeeTaxEngine;
import ai.neargo.shop.common.pricing.PricingSnapshotHash;
import ai.neargo.shop.common.pricing.PricingUnit;
import ai.neargo.shop.common.pricing.TaxClass;
import ai.neargo.shop.common.pricing.TaxEngine;
import ai.neargo.shop.common.pricing.TaxSettingDefinition;
import ai.neargo.shop.invoice.regime.tw.TwEguiRegime;
import ai.neargo.shop.spi.invoice.InvoicePort.Buyer;
import ai.neargo.shop.spi.invoice.InvoiceSourcePort;
import ai.neargo.shop.spi.trade.PricingFeeFacts;
import ai.neargo.shop.spi.trade.PricingSourceFactsPort.Scope;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.Test;

/** 台湾门店：报价上的税额就是发票上的税额（TDD-试算与报价统一 §3.5）。 */
class QuoteTaxMatchesInvoiceTest {
    private static final Buyer COMPANY = new Buyer("50765634", "創勢科技", null, null, null);

    @Test
    void examplesInTheDesign() {
        assertSame(List.of(5_000L, 5_000L, 5_000L), 0, 700);
        assertSame(List.of(100_000L), 10_000, 5_200);
        assertSame(List.of(9_500L), 0, 500);
    }

    @Test
    void anyMixOfTaxableExemptAndServiceFee() {
        var random = new Random(20261223);
        for (int round = 0; round < 2_000; round++) {
            var amounts = new ArrayList<Long>();
            for (int i = random.nextInt(1, 9); i > 0; i--) amounts.add(random.nextInt(1, 2_000) * 100L);
            assertSame(amounts, random.nextInt(0, 300) * 100L, null);
        }
    }

    /** 单数行应税、每第三行免税；费用是应税的服务费，发票上单独一行 */
    private static void assertSame(List<Long> amounts, long fee, Integer expected) {
        var lines = new ArrayList<TaxEngine.Line>();
        var invoice = new ArrayList<InvoiceSourcePort.Line>();
        for (long amount : amounts) {
            boolean exempt = expected == null && lines.size() % 3 == 2;
            var money = new MoneyMinor("TWD", amount);
            var unit = new PricingUnit("L" + lines.size(), null, "G", "S", "V", "I" + lines.size(), BigDecimal.ZERO,
                    BigDecimal.ONE, money, money);
            lines.add(new TaxEngine.Line(unit, exempt ? TaxClass.EXEMPT : TaxClass.STANDARD, PriceTaxMode.INCLUSIVE,
                    money));
            invoice.add(line("商品", amount, exempt ? InvoiceSourcePort.Line.EXEMPT : InvoiceSourcePort.Line.TAXABLE));
        }
        PricingFeeFacts.Plan plan = null;
        if (fee > 0) {
            var scope = new Scope("MAIN", "E", "S");
            var resolved = new PricingFeeEngine().calculate(
                    new PricingFacts("TWD", "a".repeat(64), 1, lines.stream().map(TaxEngine.Line::source).toList()),
                    new PricingFeeFacts.Source("RULE", "REV", "CART", PricingFeeFacts.Kind.SERVICE, BigDecimal.ONE,
                            "ORDER", lines.stream().map(l -> l.source().sourceLineNo()).toList(), null),
                    new PricingFeeFacts.Rule(scope, "RULE", "REV", 0, "ACTIVE", new PricingFeeFacts.Definition(
                            PricingFeeFacts.Kind.SERVICE, PricingFeeFacts.Method.FIXED, "ORDER", "TWD", fee, null,
                            TaxClass.STANDARD)),
                    new PricingFeeFacts.ScopeBasis("CART", "RULE", "TWD", 0, 0, -1), List.of());
            plan = new PricingFeeFacts.Plan(List.of(resolved), PricingSnapshotHash.of(List.of(resolved)));
            invoice.add(line("服務費", fee, InvoiceSourcePort.Line.TAXABLE));
        }
        var tax = new MerchantTaxSnapshot("MAIN", "E", "S", 1, MerchantTaxSnapshot.Source.MERCHANT_CUSTOM, "E", 1, 500,
                PriceTaxMode.INCLUSIVE, new TaxSettingDefinition(true, 500, PriceTaxMode.INCLUSIVE)
                        .snapshotHash("MERCHANT_CUSTOM:E", 1)).forTaiwan();
        var quoted = new PricingFeeTaxEngine().calculate(lines, plan, tax, "a".repeat(64), 1);
        long quoteTax = quoted.taxes().values().stream().mapToLong(Long::longValue).sum();
        assertThat(quoteTax).as("%s 费用 %s", amounts, fee)
                .isEqualTo(new TwEguiRegime().amounts(invoice, COMPANY).taxMinor());
        assertThat(quoted.taxes().values()).allMatch(t -> t % 100 == 0);
        if (expected != null) assertThat(quoteTax).isEqualTo(expected.longValue());
    }

    private static InvoiceSourcePort.Line line(String name, long amount, String taxType) {
        return new InvoiceSourcePort.Line(null, name, BigDecimal.ONE, null, amount, amount, taxType);
    }
}
