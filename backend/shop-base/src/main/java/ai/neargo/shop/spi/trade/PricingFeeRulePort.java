package ai.neargo.shop.spi.trade;

import ai.neargo.shop.spi.trade.PricingFeeFacts.Plan;
import ai.neargo.shop.spi.trade.PricingSourceFactsPort.Snapshot;

public interface PricingFeeRulePort {
    Plan resolve(Snapshot source);

    /** 这张报价冻结的费用；没有报价或报价里没有费用返回空 */
    Plan ofQuote(PricingSourceFactsPort.Scope scope, String quoteNo);

    /**
     * Original quote evidence, same-primary order creation transaction; no network revalidation.
     */
    void applyPlan(
            PricingSourceFactsPort.Scope scope,
            String actor,
            String orderNo,
            String subOrderNo,
            String quoteNo,
            Plan plan);
}
