package ai.neargo.shop.store.mapper;

import ai.neargo.shop.common.config.TradeTableMapper;
import ai.neargo.shop.store.entity.RfqRequest;
import ai.neargo.shop.store.entity.RfqRequestInterest;
import ai.neargo.shop.store.entity.RfqQuote;
import ai.neargo.shop.store.entity.RfqQuoteRevision;

/**
 * 求购报价：求购、意向、报价、报价修订。
 *
 * <p>一表一个实体 Mapper，句柄标记 {@link TradeTableMapper}（.81 指向 n_trade_full）。
 * 由 {@code backend/scripts/gen-trade-entities.py} 从设计 DDL 生成，不要手改；跨表读另写 {@code TradeSqlMapper}。
 */
public final class RfqMappers {

    private RfqMappers() {
    }

    /** {@code rfq_request} */
    public interface RequestMapper extends TradeTableMapper<RfqRequest> {
    }

    /** {@code rfq_request_interest} */
    public interface RequestInterestMapper extends TradeTableMapper<RfqRequestInterest> {
    }

    /** {@code rfq_quote} */
    public interface QuoteMapper extends TradeTableMapper<RfqQuote> {
    }

    /** {@code rfq_quote_revision} */
    public interface QuoteRevisionMapper extends TradeTableMapper<RfqQuoteRevision> {
    }
}
