package ai.neargo.shop.store.mapper;

import ai.neargo.shop.common.config.TradeTableMapper;
import ai.neargo.shop.store.entity.OrdAfterSale;
import ai.neargo.shop.store.entity.OrdAfterSaleItem;
import ai.neargo.shop.store.entity.OrdRefundObligation;

/**
 * 售后与退款：售后单、售后行、退款义务。
 *
 * <p>一表一个实体 Mapper，句柄标记 {@link TradeTableMapper}（.81 指向 n_trade_full）。
 * 由 {@code backend/scripts/gen-trade-entities.py} 从设计 DDL 生成，不要手改；跨表读另写 {@code TradeSqlMapper}。
 */
public final class AfterSaleMappers {

    private AfterSaleMappers() {
    }

    /** {@code ord_after_sale} */
    public interface AfterSaleMapper extends TradeTableMapper<OrdAfterSale> {
    }

    /** {@code ord_after_sale_item} */
    public interface AfterSaleItemMapper extends TradeTableMapper<OrdAfterSaleItem> {
    }

    /** {@code ord_refund_obligation} */
    public interface RefundObligationMapper extends TradeTableMapper<OrdRefundObligation> {
    }
}
