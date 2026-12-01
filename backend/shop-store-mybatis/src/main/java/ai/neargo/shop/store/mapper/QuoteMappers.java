package ai.neargo.shop.store.mapper;

import ai.neargo.shop.common.config.TradeTableMapper;
import ai.neargo.shop.store.entity.OrdPricingDefinition;
import ai.neargo.shop.store.entity.OrdPriceQuote;
import ai.neargo.shop.store.entity.OrdPriceQuoteLine;
import ai.neargo.shop.store.entity.OrdPriceQuoteAllocation;

/**
 * 计价与报价：计价定义、报价、报价行、报价分摊。
 *
 * <p>一表一个实体 Mapper，句柄标记 {@link TradeTableMapper}（.81 指向 n_trade_full）。
 * 由 {@code backend/scripts/gen-trade-entities.py} 从设计 DDL 生成，不要手改；跨表读另写 {@code TradeSqlMapper}。
 */
public final class QuoteMappers {

    private QuoteMappers() {
    }

    /** {@code ord_pricing_definition} */
    public interface PricingDefinitionMapper extends TradeTableMapper<OrdPricingDefinition> {
    }

    /** {@code ord_price_quote} */
    public interface PriceQuoteMapper extends TradeTableMapper<OrdPriceQuote> {
    }

    /** {@code ord_price_quote_line} */
    public interface PriceQuoteLineMapper extends TradeTableMapper<OrdPriceQuoteLine> {
    }

    /** {@code ord_price_quote_allocation} */
    public interface PriceQuoteAllocationMapper extends TradeTableMapper<OrdPriceQuoteAllocation> {
    }
}
