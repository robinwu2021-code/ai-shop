package ai.neargo.shop.store.mapper;

import ai.neargo.shop.common.config.TradeTableMapper;
import ai.neargo.shop.store.entity.OrdCart;
import ai.neargo.shop.store.entity.OrdCartItem;
import ai.neargo.shop.store.entity.OrdOrder;
import ai.neargo.shop.store.entity.OrdSubOrder;
import ai.neargo.shop.store.entity.OrdItem;
import ai.neargo.shop.store.entity.OrdItemComponent;
import ai.neargo.shop.store.entity.OrdBusinessDay;
import ai.neargo.shop.store.entity.OrdOfflineDraft;

/**
 * 购物车与订单：购物车、支付单、商家订单、订单行与组成、营业日、离线草稿。
 *
 * <p>一表一个实体 Mapper，句柄标记 {@link TradeTableMapper}（.81 指向 n_trade_full）。
 * 由 {@code backend/scripts/gen-trade-entities.py} 从设计 DDL 生成，不要手改；跨表读另写 {@code TradeSqlMapper}。
 */
public final class OrderMappers {

    private OrderMappers() {
    }

    /** {@code ord_cart} */
    public interface CartMapper extends TradeTableMapper<OrdCart> {
    }

    /** {@code ord_cart_item} */
    public interface CartItemMapper extends TradeTableMapper<OrdCartItem> {
    }

    /** {@code ord_order} */
    public interface OrderMapper extends TradeTableMapper<OrdOrder> {
    }

    /** {@code ord_sub_order} */
    public interface SubOrderMapper extends TradeTableMapper<OrdSubOrder> {
    }

    /** {@code ord_item} */
    public interface ItemMapper extends TradeTableMapper<OrdItem> {
    }

    /** {@code ord_item_component} */
    public interface ItemComponentMapper extends TradeTableMapper<OrdItemComponent> {
    }

    /** {@code ord_business_day} */
    public interface BusinessDayMapper extends TradeTableMapper<OrdBusinessDay> {
    }

    /** {@code ord_offline_draft} */
    public interface OfflineDraftMapper extends TradeTableMapper<OrdOfflineDraft> {
    }
}
