package ai.neargo.shop.trade.mapper;

import ai.neargo.shop.common.config.TradeSqlMapper;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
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
                payload_json,state,input_hash,created_by,next_attempt_at)
            VALUES('MAIN',#{executionNo},#{storeOrderNo},#{kind},#{sourceNo},#{currency},#{amountMinor},
                #{payOrderNo},'PENDING',#{inputHash},#{operator},#{nextAttemptAt})
            """)
    int insertLeg(String executionNo, String storeOrderNo, String kind, String sourceNo, String currency,
                  long amountMinor, String payOrderNo, String inputHash, String operator, long nextAttemptAt);

    /** 带原收款的付款方式、终端退款的状态（{@code terminal_status}，刷卡才有） */
    @Select("""
            SELECT o.id,o.execution_no,o.store_order_no,o.kind,o.source_no,o.currency,o.amount_minor,
                o.payload_json AS pay_order_no,o.state,o.authority_proof,o.error_code,o.input_hash,
                p.method,p.pay_channel,p.source AS pay_source,t.status AS terminal_status
            FROM ord_refund_obligation o
            LEFT JOIN ord_payment p ON p.tenant_no='MAIN' AND p.record_no=o.source_no
            LEFT JOIN ord_terminal_refund t ON o.kind='CARD' AND t.tenant_no='MAIN' AND t.refund_attempt_no=o.authority_proof
            WHERE o.tenant_no='MAIN' AND o.execution_no=#{executionNo} AND o.deleted=0 ORDER BY o.id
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
     * 订单列表的退款标记：每张订单最近一次退款里最要紧的一笔（待人工确认 → 处理中 → 失败），以及直接在终端发起、还没结束的退款
     * （走 {@code idx_otr_store_order}）。终端的结果不明排最前。
     */
    @Select("""
            <script>
            SELECT store_order_no, SUBSTRING(MIN(CONCAT(rnk, state)), 2) AS state FROM (
                SELECT l.store_order_no,
                    CASE WHEN l.state='FAILED' THEN 'FAILED' WHEN l.error_code='MANUAL_CONFIRM' THEN 'TO_CONFIRM'
                        WHEN l.kind='CARD' THEN 'TERMINAL_REQUIRED' ELSE 'PROCESSING' END AS state,
                    CASE WHEN l.state='FAILED' THEN 4 WHEN l.error_code='MANUAL_CONFIRM' THEN 1 ELSE 3 END AS rnk
                FROM ord_refund_obligation l
                WHERE l.tenant_no='MAIN' AND l.deleted=0 AND l.execution_no LIKE 'SRX%'
                    AND l.state IN ('PENDING','PROCESSING','FAILED')
                    AND l.store_order_no IN <foreach collection="nos" item="no" open="(" separator="," close=")">#{no}</foreach>
                    AND l.execution_no = (SELECT x.execution_no FROM ord_refund_obligation x WHERE x.tenant_no='MAIN'
                        AND x.store_order_no=l.store_order_no AND x.execution_no LIKE 'SRX%' AND x.deleted=0
                        ORDER BY x.id DESC LIMIT 1)
                UNION ALL
                SELECT t.store_order_no, CASE WHEN t.status='UNKNOWN' OR t.fail_code='MANUAL_CONFIRM' THEN 'TO_CONFIRM'
                    WHEN t.status='PREPARED' THEN 'TERMINAL_REQUIRED' ELSE 'PROCESSING' END,
                    CASE WHEN t.status='UNKNOWN' OR t.fail_code='MANUAL_CONFIRM' THEN 1 ELSE 2 END
                FROM ord_terminal_refund t
                WHERE t.tenant_no='MAIN' AND t.deleted=0 AND t.status IN ('PREPARING','UNKNOWN','PREPARED','PROCESSING')
                    AND t.store_order_no IN <foreach collection="nos" item="no" open="(" separator="," close=")">#{no}</foreach>
            ) s GROUP BY store_order_no
            </script>
            """)
    List<RefundState> states(@Param("nos") Collection<String> storeOrderNos);

    /**
     * 同一张门店订单走售后（{@code RF-}）原路退的线上款：{@code done} 为真只算已退成的，为假连处理中的一起算（占着额度）。
     * 售后不写负数收款行，统一退款要从这里把它扣掉。
     */
    @Select("""
            <script>
            SELECT COALESCE(SUM(amount_minor),0) FROM ord_refund_obligation
            WHERE tenant_no='MAIN' AND store_order_no=#{no} AND kind='CASH' AND execution_no LIKE 'RF-%' AND deleted=0
                <if test="done"> AND state='SUCCEEDED'</if>
                <if test="!done"> AND state&lt;&gt;'FAILED'</if>
            </script>
            """)
    long afterSaleRefunds(@Param("no") String storeOrderNo,
            @Param("done") boolean done);

    /** 别的退款还在途、占着这笔收款的金额 */
    @Select("""
            SELECT COALESCE(SUM(amount_minor),0) FROM ord_refund_obligation
            WHERE tenant_no='MAIN' AND source_no=#{sourceNo} AND execution_no LIKE 'SRX%'
                AND state IN ('PENDING','PROCESSING') AND deleted=0
            """)
    long inFlight(String sourceNo);

    @Update("""
            UPDATE ord_refund_obligation SET state=#{state},authority_proof=COALESCE(#{proof},authority_proof),
                error_code=#{errorCode},next_attempt_at=#{now}+LEAST(attempt_count+1,60)*60000,
                attempt_count=attempt_count+1,last_attempt_at=#{now},
                finished_at=CASE WHEN #{state} IN ('SUCCEEDED','FAILED') THEN #{now} END,version=version+1
            WHERE id=#{id} AND state<>'SUCCEEDED'
            """)
    int mark(long id, String state, String proof, String errorCode, long now);

    /** 这次没查到结果：只推后下次回查的时间（每多查一次多等一分钟，最多一小时） */
    @Update("""
            UPDATE ord_refund_obligation SET next_attempt_at=#{now}+LEAST(attempt_count+1,60)*60000,
                attempt_count=attempt_count+1,last_attempt_at=#{now}
            WHERE id=#{id} AND state IN ('PENDING','PROCESSING')
            """)
    int postpone(long id, long now);

    /**
     * 退款流水已经记上的，收掉对应那一笔：被退的收款行一致，且流水的退款号就是这一笔的退款号（刷卡经终端退款行对到 near-pay 退款单号）。
     * 先判过失败、后来才到成功的也改回已退。
     */
    @Update("""
            UPDATE ord_refund_obligation o
            JOIN ord_payment p ON p.tenant_no='MAIN' AND p.corrects_record_no=o.source_no AND p.purpose='REFUND' AND p.deleted=0
            LEFT JOIN ord_terminal_refund t ON o.kind='CARD' AND t.tenant_no='MAIN' AND t.refund_attempt_no=o.authority_proof
            SET o.state='SUCCEEDED',o.error_code=NULL,o.finished_at=#{now},o.version=o.version+1
            WHERE o.tenant_no='MAIN' AND o.store_order_no=#{storeOrderNo} AND o.execution_no LIKE 'SRX%' AND o.deleted=0
                AND o.state<>'SUCCEEDED' AND p.request_key=CASE WHEN o.kind='CARD' THEN t.refund_no ELSE o.authority_proof END
            """)
    int closeRecorded(String storeOrderNo, long now);

    record DueLeg(long id, String executionNo, String storeOrderNo, String entityNo, String storeNo, String operatorNo) { }

    /** 到时间该回查的（走 {@code idx_refund_obligation_recover}） */
    @Select("""
            SELECT o.id,o.execution_no,o.store_order_no,s.entity_no,s.store_no,o.created_by AS operator_no
            FROM ord_refund_obligation o
            JOIN ord_store_order s ON s.tenant_no='MAIN' AND s.store_order_no=o.store_order_no
            WHERE o.state IN ('PENDING','PROCESSING') AND o.next_attempt_at<=#{now} AND o.tenant_no='MAIN'
                AND o.execution_no LIKE 'SRX%' AND o.deleted=0
            ORDER BY o.next_attempt_at,o.id LIMIT #{limit}
            """)
    List<DueLeg> due(long now, int limit);
}
