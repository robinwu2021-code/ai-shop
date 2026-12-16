package ai.neargo.shop.trade.order.mapper;

import ai.neargo.shop.trade.order.projection.StoreOrderProjectionSql;

import ai.neargo.shop.common.config.TradeSqlMapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;

/** 刷新门店订单的投影列（{@link StoreOrderProjectionSql}）：按门店订单、按合并支付单、按最近改过的行。 */
@Mapper
public interface StoreOrderProjectionMapper extends TradeSqlMapper {

    @Update(StoreOrderProjectionSql.SET + " WHERE s.store_order_no = #{no}")
    int refreshStoreOrder(@Param("no") String storeOrderNo);

    @Update(StoreOrderProjectionSql.SET + " WHERE s.pay_group_no = #{no}")
    int refreshPayGroup(@Param("no") String payGroupNo);

    /** 兜底：门店订单本身或它的合并支付单在 since 之后改过 */
    @Update(StoreOrderProjectionSql.SET + " WHERE s.deleted = 0 AND (s.updated_at >= #{since} OR s.pay_group_no IN"
            + " (SELECT g2.pay_group_no FROM ord_pay_group g2 WHERE g2.updated_at >= #{since}))")
    int refreshChangedSince(@Param("since") LocalDateTime since);
}
