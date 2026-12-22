package ai.neargo.shop.trade;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.neargo.shop.spi.trade.PricingSourceRef;
import ai.neargo.shop.trade.entity.OrdPriceQuote;
import ai.neargo.shop.trade.policy.PricingFundingSourcePolicy;

import java.util.List;
import org.junit.jupiter.api.Test;

/** 餐饮点餐 M9 步骤 1：资金来源核对认预点单（CHECK）来源的试算，购物车照旧，其余来源仍拒绝。 */
class FoodPricingSourcesTest {
    @Test
    void fundingSourceAdmitsCartAndCheckQuotesOnly() {
        for (var type : List.of("CART", "CHECK")) {
            assertThat(PricingFundingSourcePolicy.source(quote(type)))
                    .isEqualTo(new PricingSourceRef("FOOD", type, "C1", 4, null, null));
        }
        assertThatThrownBy(() -> PricingFundingSourcePolicy.source(quote("ORDER")))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static OrdPriceQuote quote(String type) {
        var quote = new OrdPriceQuote();
        quote.setIndustryCode("FOOD");
        quote.setSourceSystem("FOOD");
        quote.setSourceType(type);
        quote.setSourceNo("C1");
        quote.setSourceVersion(4L);
        quote.setQuotePhase("LIVE");
        quote.setFactsSnapshot("{\"source\":{\"sourceSystem\":\"FOOD\",\"sourceType\":\"" + type
                + "\",\"sourceNo\":\"C1\",\"sourceVersion\":4,\"scopeNo\":null,\"scopeVersion\":null}}");
        return quote;
    }
}
