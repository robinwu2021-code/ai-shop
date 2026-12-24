package ai.neargo.shop.common.pricing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.spi.trade.IndustryOrderCompositionFacts;
import ai.neargo.shop.spi.trade.IndustryOrderPort.Mode;
import ai.neargo.shop.spi.trade.PricingSourceFacts;
import ai.neargo.shop.spi.trade.PricingSourceFactsPort.Component;
import ai.neargo.shop.spi.trade.PricingSourceFactsPort.Kind;
import ai.neargo.shop.spi.trade.PricingSourceFactsPort.Scope;
import ai.neargo.shop.spi.trade.PricingSourceFactsPort.Snapshot;
import ai.neargo.shop.spi.trade.PricingSourceRef;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;

class IndustryOrderCompositionFactsTest {
    private static Component part(Kind kind, String ref, BigDecimal quantity) {
        // 含在套餐价里的那道是 0 元
        var price = kind == Kind.BUNDLE_INCLUDED ? BigDecimal.ZERO : new BigDecimal("100");
        return new Component(
                kind,
                new PricingUnit(
                        "ROOT",
                        ref.repeat(64),
                        "G",
                        kind == Kind.MAIN ? "MAIN" : "BOBA",
                        "REV",
                        "ROOT",
                        BigDecimal.ZERO,
                        quantity,
                        new MoneyMinor("CNY", price.longValueExact()),
                        new MoneyMinor(
                                "CNY", quantity.multiply(price).longValueExact())));
    }

    private static Snapshot facts(Component... parts) {
        return PricingSourceFacts.freeze(
                new Scope("MAIN", "E", "S"),
                null,
                new PricingSourceRef("FOOD", "CART", "C", 1, null, null),
                "POS",
                "a".repeat(64),
                List.of(parts));
    }

    @Test
    void mainAndMultipleAddonUnitsKeepIndependentQuantityAndSingleInvoiceRoot() {
        var source =
                facts(
                        part(Kind.MAIN, "b", BigDecimal.ONE),
                        part(Kind.ADDON, "c", new BigDecimal("2")));
        IndustryOrderCompositionFacts.require(source, Mode.POSTPAY);
        assertThat(source.prices().units()).hasSize(2);
        assertThat(source.prices().baseTotal().minor()).isEqualTo(300);
    }

    /** 先付单也收套餐与加料，数量仍要整数 */
    @Test
    void prepayTakesBundleChildrenAndAddonsUnderTheirMain() {
        for (var kind : new Kind[] {Kind.ADDON, Kind.BUNDLE_INCLUDED, Kind.BUNDLE_ADD, Kind.BUNDLE_DIFFERENCE}) {
            IndustryOrderCompositionFacts.require(
                    facts(part(Kind.MAIN, "b", BigDecimal.ONE), part(kind, "c", new BigDecimal("2"))), Mode.PREPAY);
            assertThatThrownBy(() -> IndustryOrderCompositionFacts.require(
                    facts(part(Kind.MAIN, "b", BigDecimal.ONE), part(kind, "c", new BigDecimal("0.5"))),
                    Mode.PREPAY)).isInstanceOf(BizException.class);
        }
    }

    @Test
    void orphanAddonIsRejected() {
        for (var mode : new Mode[] {Mode.PREPAY, Mode.POSTPAY})
            assertThatThrownBy(() -> IndustryOrderCompositionFacts.require(
                    facts(part(Kind.ADDON, "c", BigDecimal.ONE)), mode)).isInstanceOf(BizException.class);
    }

    @Test
    void exactPostpayFractionIsPreservedAndLegacyPrepayStillRejectsFractions() {
        var source = facts(part(Kind.MAIN, "b", new BigDecimal("0.5")));
        IndustryOrderCompositionFacts.require(source, Mode.POSTPAY);
        assertThat(source.composition().getFirst().unit().quantity()).isEqualByComparingTo("0.5");
        assertThat(source.prices().baseTotal().minor()).isEqualTo(50);
        assertThatThrownBy(() -> IndustryOrderCompositionFacts.require(source, Mode.PREPAY))
                .isInstanceOf(BizException.class);
    }
}
