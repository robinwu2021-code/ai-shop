package ai.neargo.shop.trade.order.mapper;

import ai.neargo.shop.common.config.TradeTableMapper;
import ai.neargo.shop.trade.entity.OrdStatusLog;


/** 订单域持久化：与订单状态更新共用交易库及事务。 */
public interface OrderStatusLogMapper extends TradeTableMapper<OrdStatusLog> {

}
