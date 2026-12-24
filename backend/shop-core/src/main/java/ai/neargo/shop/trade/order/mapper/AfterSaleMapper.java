package ai.neargo.shop.trade.order.mapper;

import ai.neargo.shop.common.config.TradeTableMapper;
import ai.neargo.shop.trade.entity.OrdAfterSale;
import ai.neargo.shop.trade.order.machine.aftersale.AfterSaleStatus;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/** 订单域持久化：沿用原表、平台工厂及SQL语义。 */
public interface AfterSaleMapper extends TradeTableMapper<OrdAfterSale> {

    /** After-sales cases of one store that are not finished (refunded, rejected or closed). */
    @Select("SELECT COUNT(*) FROM ord_after_sale a JOIN ord_store_order s ON s.store_order_no = a.store_order_no"
            + " WHERE s.store_no = #{storeNo} AND a.deleted = 0"
            + " AND a.status NOT IN " + AfterSaleStatus.ENDED_SQL + " AND " + OrdAfterSale.CUSTOMER_ONLY)
    long countOpenByStore(@Param("storeNo") String storeNo);

}
