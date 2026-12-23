package ai.neargo.shop.trade.order.mapper;

import ai.neargo.shop.trade.order.projection.StoreOrderProjectionSql;

import ai.neargo.shop.common.config.TradeSqlMapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;
import java.util.List;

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

    /** 付过钱的结帐单（堂食整桌、后付外带）：渠道与履约方式就认得出来，不用看是哪个行业建的 */
    @Select("SELECT COUNT(*) > 0 FROM ord_store_order WHERE store_order_no = #{no}"
            + " AND order_kind = 'NORMAL' AND order_channel = 'STORE' AND fulfillment IN ('DINE_IN','STORE_PICKUP')"
            + " AND pay_state IN ('PAID','PARTIAL_REFUNDED','REFUNDED')")
    boolean isPaidBill(@Param("no") String storeOrderNo);

    /** 结帐单收的那几次点菜里还记着未付的，外带的点菜单算线上渠道（餐饮下单以批次号为幂等键，结帐单的行记着批次号） */
    @Select("SELECT DISTINCT s.store_order_no FROM ord_store_order b"
            + " JOIN ord_store_order s ON s.tenant_no = b.tenant_no AND s.store_no = b.store_no"
            + " AND s.order_channel IN ('STORE','ONLINE')"
            + " AND s.pay_state = 'UNPAID' AND s.order_kind = 'DINE_BATCH'"
            + " JOIN ord_create_intent c ON c.pay_no = s.pay_group_no"
            + " JOIN ord_item i ON i.store_order_no = b.store_order_no AND i.source_batch_no = c.idem_key"
            + " WHERE b.store_order_no = #{no}")
    List<String> unpaidBatchesOf(@Param("no") String billNo);

    @Update("UPDATE ord_store_order SET pay_state = 'PAID' WHERE store_order_no = #{no} AND order_kind = 'DINE_BATCH'")
    int markPaid(@Param("no") String batchOrderNo);
}
