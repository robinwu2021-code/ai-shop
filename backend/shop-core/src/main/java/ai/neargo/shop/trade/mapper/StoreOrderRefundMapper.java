package ai.neargo.shop.trade.mapper;

import ai.neargo.shop.common.config.TradeSqlMapper;
import java.util.List;
import java.util.Map;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/**
 * 门店订单统一退款的计划（订单改造 C8）：借退款义务表 {@code ord_refund_obligation}，一次退款一个 {@code execution_no}（SRX…），
 * 每笔一行。{@code kind} CASH / CARD / COLLECT；{@code source_no} 是被退的收款行号；{@code payload_json} 只放支付单号（JSON 字符串）；
 * {@code authority_proof} 是执行方的单号。
 */
public interface StoreOrderRefundMapper extends TradeSqlMapper {

    String PREFIX = "SRX";

    @Insert("""
            INSERT INTO ord_refund_obligation(tenant_no,execution_no,store_order_no,kind,source_no,currency,amount_minor,
                payload_json,state,input_hash,created_by)
            VALUES('MAIN',#{executionNo},#{storeOrderNo},#{kind},#{sourceNo},#{currency},#{amountMinor},
                #{payOrderNo},'PENDING',#{inputHash},#{operator})
            """)
    int insertLeg(String executionNo, String storeOrderNo, String kind, String sourceNo, String currency,
                  long amountMinor, String payOrderNo, String inputHash, String operator);

    @Select("""
            SELECT id,execution_no,store_order_no,kind,source_no,currency,amount_minor,payload_json AS pay_order_no,state,
                authority_proof,error_code,input_hash
            FROM ord_refund_obligation WHERE tenant_no='MAIN' AND execution_no=#{executionNo} AND deleted=0 ORDER BY id
            """)
    List<Map<String, Object>> legs(String executionNo);

    @Select("""
            SELECT execution_no FROM ord_refund_obligation
            WHERE tenant_no='MAIN' AND store_order_no=#{storeOrderNo} AND execution_no LIKE 'SRX%' AND deleted=0
            ORDER BY id DESC LIMIT 1
            """)
    String latest(String storeOrderNo);

    record RefundState(String storeOrderNo, String state) { }

    /**
     * 订单列表的退款标记：每张订单最近一次退款里最要紧的一笔（待到终端执行 → 处理中 → 失败），以及直接在终端发起、还没结束的退款
     * （走 {@code idx_otr_store_order}）。终端的结果不明排最前。
     */
    @Select("""
            <script>
            SELECT store_order_no, SUBSTRING_INDEX(GROUP_CONCAT(state ORDER BY rnk), ',', 1) AS state FROM (
                SELECT l.store_order_no,
                    CASE WHEN l.state='FAILED' THEN 'FAILED' WHEN l.kind='CARD' THEN 'TERMINAL_REQUIRED' ELSE 'PROCESSING' END AS state,
                    CASE WHEN l.state='FAILED' THEN 4 WHEN l.kind='CARD' THEN 2 ELSE 3 END AS rnk
                FROM ord_refund_obligation l
                WHERE l.tenant_no='MAIN' AND l.deleted=0 AND l.execution_no LIKE 'SRX%'
                    AND l.state IN ('PENDING','PROCESSING','FAILED')
                    AND l.store_order_no IN <foreach collection="nos" item="no" open="(" separator="," close=")">#{no}</foreach>
                    AND l.execution_no = (SELECT x.execution_no FROM ord_refund_obligation x WHERE x.tenant_no='MAIN'
                        AND x.store_order_no=l.store_order_no AND x.execution_no LIKE 'SRX%' AND x.deleted=0
                        ORDER BY x.id DESC LIMIT 1)
                UNION ALL
                SELECT t.store_order_no, CASE WHEN t.status='UNKNOWN' THEN 'TO_CONFIRM' WHEN t.status='PREPARED'
                    THEN 'TERMINAL_REQUIRED' ELSE 'PROCESSING' END, CASE WHEN t.status='UNKNOWN' THEN 1 ELSE 2 END
                FROM ord_terminal_refund t
                WHERE t.tenant_no='MAIN' AND t.deleted=0 AND t.status IN ('PREPARING','UNKNOWN','PREPARED','PROCESSING')
                    AND t.store_order_no IN <foreach collection="nos" item="no" open="(" separator="," close=")">#{no}</foreach>
            ) s GROUP BY store_order_no
            </script>
            """)
    List<RefundState> states(@org.apache.ibatis.annotations.Param("nos") java.util.Collection<String> storeOrderNos);

    /** 别的退款还在途、占着这笔收款的金额 */
    @Select("""
            SELECT COALESCE(SUM(amount_minor),0) FROM ord_refund_obligation
            WHERE tenant_no='MAIN' AND source_no=#{sourceNo} AND execution_no LIKE 'SRX%'
                AND state IN ('PENDING','PROCESSING') AND deleted=0
            """)
    long inFlight(String sourceNo);

    @Update("""
            UPDATE ord_refund_obligation SET state=#{state},authority_proof=COALESCE(#{proof},authority_proof),
                error_code=#{errorCode},attempt_count=attempt_count+1,last_attempt_at=#{now},
                finished_at=CASE WHEN #{state} IN ('SUCCEEDED','FAILED') THEN #{now} END,version=version+1
            WHERE id=#{id}
            """)
    int mark(long id, String state, String proof, String errorCode, long now);
}
