package ai.neargo.shop.trade.order.mapper;

import ai.neargo.shop.common.config.TradeSqlMapper;
import ai.neargo.shop.trade.entity.OrdOrder;

import org.apache.ibatis.annotations.*;

import java.util.List;
import java.util.Map;

@Mapper
public interface RefundObligationMapper extends TradeSqlMapper {
    /** 状态取值（零售域状态短值换值表）：只在这里写字面量，别处引用本常量。 */
    String NOT_REQUIRED = "NOT_REQUIRED";
    String SKIPPED = "SKIPPED";

    static boolean isTerminal(String state) {
        return "SUCCEEDED".equals(state) || NOT_REQUIRED.equals(state) || SKIPPED.equals(state);
    }
    @Insert("INSERT INTO ord_refund_coupon_scope(order_no,coupon_no,payload_json,input_hash) VALUES(#{order},#{coupon},#{payload},#{hash})")
    int freezeScope(@Param("order") String order,@Param("coupon") String coupon,@Param("payload") String payload,@Param("hash") String hash);
    @Select("SELECT a.pay_group_no,a.after_sale_no,a.store_order_no,a.status AS after_sale_status,e.closure_version,e.return_coupon,e.state, "
        + "e.net_cash_minor,e.cash_payment_no,b.preparation_json,b.phase FROM ord_points_refund_execution e"
        + " JOIN ord_after_sale a ON a.after_sale_no=e.after_sale_no AND a.deleted=0"
        + " JOIN ord_points_refund_binding b ON b.after_sale_no=e.after_sale_no"
        + " WHERE e.after_sale_no=#{as} AND e.deleted=0")
    Map<String,Object> pointsSource(String as);
    @Select("SELECT * FROM ord_refund_coupon_scope WHERE order_no=#{order}")
    Map<String,Object> scope(String order);
    @Select("SELECT *, pay_group_no AS order_no FROM ord_pay_group WHERE pay_group_no=#{order} AND deleted=0 FOR UPDATE")
    OrdOrder lockPayment(String order);
    @Select("SELECT status FROM ord_store_order WHERE store_order_no=#{sub} AND deleted=0")
    String childStatus(String sub);
    @Select("SELECT COUNT(*) FROM ord_item WHERE store_order_no=#{sub} AND deleted=0")
    int itemCount(String sub);
    @Select("SELECT COUNT(*) FROM ord_item WHERE store_order_no=#{sub} AND deleted=0 AND (refunded_qty IS NULL OR refunded_qty<qty)")
    int unrefundedItems(String sub);
    @Select("SELECT * FROM ord_refund_obligation WHERE execution_no=#{no} ORDER BY id FOR UPDATE")
    List<Map<String,Object>> lockRows(String no);
    @Select("SELECT * FROM ord_refund_obligation WHERE execution_no=#{no} ORDER BY id")
    List<Map<String,Object>> rows(String no);
    @Insert("INSERT INTO ord_refund_obligation(execution_no,kind,source_no,input_hash,payload_json,state,authority_proof)"
        + " VALUES(#{no},'COUPON',#{source},#{hash},#{payload},#{state},#{proof})")
    int create(@Param("no") String no,@Param("source") String source,@Param("hash") String hash,
        @Param("payload") String payload,@Param("state") String state,@Param("proof") String proof);
    @Insert("INSERT INTO ord_refund_obligation(execution_no,kind,source_no,input_hash,payload_json,state,authority_proof)"
        + " VALUES(#{no},'STOCK',#{source},#{hash},#{payload},#{state},#{proof})")
    int createStock(@Param("no") String no,@Param("source") String source,@Param("hash") String hash,
        @Param("payload") String payload,@Param("state") String state,@Param("proof") String proof);

    @Insert("INSERT INTO ord_refund_obligation(execution_no,after_sale_no,store_order_no,kind,source_no,"
            + "input_hash,payload_json,state,authority_proof)"
            + " VALUES(#{no},#{afterSale},#{subOrder},#{kind},#{source},#{hash},#{payload},#{state},#{proof})")
    int createCanonical(@Param("no") String no, @Param("afterSale") String afterSale,
            @Param("subOrder") String subOrder, @Param("kind") String kind, @Param("source") String source,
            @Param("hash") String hash, @Param("payload") String payload, @Param("state") String state,
            @Param("proof") String proof);

    @Select(
            "SELECT SUBSTRING(execution_no,5) FROM ord_refund_obligation WHERE kind='STOCK'"
                    + " AND state NOT IN ('SUCCEEDED','" + NOT_REQUIRED + "','" + SKIPPED + "')"
                    + " AND (error_code IS NULL OR error_code<>'REFUND_EXECUTION_CONFLICT')"
                    + " AND next_attempt_at<=#{now} ORDER BY next_attempt_at,id LIMIT #{limit}")
    List<String> pendingStock(@Param("now") long now, @Param("limit") int limit);

    @Update("UPDATE ord_after_sale SET stock_restored=1 WHERE after_sale_no=#{as} AND deleted=0")
    int stockRestored(String as);
    @Update("UPDATE ord_refund_obligation SET state=#{state},authority_proof=#{proof},error_code=#{error},"
        + "next_attempt_at=#{next},updated_at=CURRENT_TIMESTAMP WHERE id=#{id} AND input_hash=#{hash}"
        + " AND state NOT IN ('SUCCEEDED','" + NOT_REQUIRED + "','" + SKIPPED + "')")
    int update(@Param("id") long id,@Param("hash") String hash,@Param("state") String state,
        @Param("proof") String proof,@Param("error") String error,@Param("next") long next);
}
