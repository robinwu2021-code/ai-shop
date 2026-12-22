package ai.neargo.shop.trade;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.neargo.shop.spi.trade.PricingSourceRef;
import ai.neargo.shop.trade.entity.OrdPriceQuote;
import ai.neargo.shop.trade.policy.PricingFundingSourcePolicy;

import org.junit.jupiter.api.Test;

import java.util.List;

/** 资金来源从试算单原样还原；来源收不收由随后的试算准备按登记处判断，这里不认行业 */
class PricingFundingSourcePolicyTest {
    @Test
    void theQuotesOwnSourceIsRestoredWhateverIndustryItBelongsTo() {
        for (var source : List.of(IndustrySourceFixture.DEMO_SOURCE, new PricingSourceRef("FOOD", "CART", "C1", 4, null, null),
                new PricingSourceRef("FOOD", "CHECK", "C1", 4, null, null))) {
            assertThat(PricingFundingSourcePolicy.source(quote(source))).isEqualTo(source);
        }
    }

    @Test
    void draftQuotesAndQuotesWhoseSnapshotDisagreesAreRejected() {
        var draft = quote(IndustrySourceFixture.DEMO_SOURCE);
        draft.setQuotePhase("DRAFT");
        assertThatThrownBy(() -> PricingFundingSourcePolicy.source(draft)).isInstanceOf(IllegalArgumentException.class);
        var relabelled = quote(IndustrySourceFixture.DEMO_SOURCE);
        relabelled.setSourceSystem("FOOD");
        assertThatThrownBy(() -> PricingFundingSourcePolicy.source(relabelled))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static OrdPriceQuote quote(PricingSourceRef source) {
        var quote = new OrdPriceQuote();
        quote.setSourceSystem(source.sourceSystem());
        quote.setSourceType(source.sourceType());
        quote.setSourceNo(source.sourceNo());
        quote.setSourceVersion(source.sourceVersion());
        quote.setQuotePhase("LIVE");
        quote.setFactsSnapshot(("{\"source\":{\"sourceSystem\":\"%s\",\"sourceType\":\"%s\",\"sourceNo\":\"%s\","
                + "\"sourceVersion\":%d,\"scopeNo\":null,\"scopeVersion\":null}}").formatted(source.sourceSystem(),
                source.sourceType(), source.sourceNo(), source.sourceVersion()));
        return quote;
    }
}
