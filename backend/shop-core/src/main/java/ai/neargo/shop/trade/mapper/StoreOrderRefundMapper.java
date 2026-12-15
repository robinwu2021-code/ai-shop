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
