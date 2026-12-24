package ai.neargo.shop.trade;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.pricing.MerchantTaxSnapshot;
import ai.neargo.shop.common.pricing.PriceTaxMode;
import ai.neargo.shop.common.pricing.TaxSettingDefinition;
import ai.neargo.shop.spi.pay.MarketPort;
import ai.neargo.shop.spi.user.MerchantQueryPort;
import ai.neargo.shop.trade.policy.PricingMarketPolicy;

import org.junit.jupiter.api.Test;

import java.util.Optional;

/** 市场只看主体登记的那个；没登记、停用、小数位没核对过都拒绝，不退回大陆 */
class PricingMarketPolicyTest {
    private final MerchantQueryPort merchants = mock(MerchantQueryPort.class);
    private final MarketPort markets = mock(MarketPort.class);
    private final PricingMarketPolicy policy = new PricingMarketPolicy(merchants, markets);

    @Test
    void theEntitysOwnEnabledMarketIsUsed() {
        market("TW", "TWD", 2, true);
        assertThat(policy.require("E").currency()).isEqualTo("TWD");
    }

    @Test
    void missingDisabledOrUncheckedMarketsAreRejected() {
        assertRejected();
        when(merchants.marketOf("E")).thenReturn("TW");
        when(markets.find("TW")).thenReturn(Optional.empty());
        assertRejected();
        market("TW", "TWD", 2, false);
        assertRejected();
        market("JP", "JPY", 0, true);
        assertRejected();
    }

    @Test
    void taiwanStoresGetTheWholeOrderTaxAlgorithm() {
        market("TW", "TWD", 2, true);
        assertThat(policy.localTax("E", tax(500, PriceTaxMode.INCLUSIVE)).algorithm())
                .isEqualTo("TW_INVOICE_HALF_UP_V1");
        assertThat(policy.localTax("E", tax(0, PriceTaxMode.INCLUSIVE)).algorithm()).isNotNull();
        // 继承到的平台默认不合台湾规定：报不了价，不按别的口径猜一个
        for (var illegal : java.util.List.of(tax(500, PriceTaxMode.EXCLUSIVE), tax(600, PriceTaxMode.INCLUSIVE)))
            assertThatThrownBy(() -> policy.localTax("E", illegal)).isInstanceOfSatisfying(BizException.class,
                    e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.PRICING_OWNER_UNSUPPORTED));
    }

    @Test
    void otherMarketsKeepTheirTaxSettingUntouched() {
        market("CN", "CNY", 2, true);
        var tax = tax(600, PriceTaxMode.EXCLUSIVE);
        assertThat(policy.localTax("E", tax)).isSameAs(tax);
    }

    private static MerchantTaxSnapshot tax(int rate, PriceTaxMode mode) {
        return new MerchantTaxSnapshot("MAIN", "E", "A", 1, MerchantTaxSnapshot.Source.MERCHANT_CUSTOM, "E", 1, rate,
                mode, new TaxSettingDefinition(true, rate, mode).snapshotHash("MERCHANT_CUSTOM:E", 1));
    }

    private void market(String code, String currency, int scale, boolean enabled) {
        when(merchants.marketOf("E")).thenReturn(code);
        when(markets.find(code)).thenReturn(Optional.of(
                new MarketPort.MarketBrief(code, code, currency, scale, "Asia/Taipei", 1, enabled)));
    }

    private void assertRejected() {
        assertThatThrownBy(() -> policy.require("E")).isInstanceOfSatisfying(BizException.class,
                e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.PRICING_OWNER_UNSUPPORTED));
    }
}
