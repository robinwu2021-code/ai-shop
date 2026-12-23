package ai.neargo.shop.trade.order.mapper;

import ai.neargo.shop.common.config.TradeSqlMapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.Collection;
import java.util.List;

/** 先吃后付的点菜单（{@code order_kind = DINE_BATCH}）与收它的结帐单。批次号是建点菜单时的幂等键。 */
@Mapper
public interface DineBatchMapper extends TradeSqlMapper {

    /** 点菜单的合并支付单号，与它的批次号 */
    record BatchRef(String payGroupNo, String batchNo) { }

    /** 这些合并支付单里，自己没收过钱的点菜单 */
    @Select("""
            <script>
            SELECT s.pay_group_no, c.idem_key AS batch_no
              FROM ord_store_order s
              JOIN ord_pay_group g ON g.pay_group_no = s.pay_group_no AND g.paid_at IS NULL
              JOIN ord_create_intent c ON c.pay_no = s.pay_group_no
             WHERE s.tenant_no = 'MAIN' AND s.entity_no = #{entity} AND s.store_no = #{store}
               AND s.order_kind = 'DINE_BATCH' AND s.deleted = 0
               AND s.pay_group_no IN <foreach collection="payGroupNos" item="no" open="(" separator="," close=")">#{no}</foreach>
            </script>
            """)
    List<BatchRef> unpaidBatches(@Param("entity") String entityNo, @Param("store") String storeNo,
            @Param("payGroupNos") Collection<String> payGroupNos);

    /** 这些门店订单里付清过的，退过款的也算 */
    @Select("""
            <script>
            SELECT store_order_no FROM ord_store_order
             WHERE pay_state IN ('PAID','PARTIAL_REFUNDED','REFUNDED')
               AND store_order_no IN <foreach collection="orderNos" item="no" open="(" separator="," close=")">#{no}</foreach>
            </script>
            """)
    List<String> paidOrders(@Param("orderNos") Collection<String> orderNos);
}
