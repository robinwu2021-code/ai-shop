package ai.neargo.shop.trade.mapper;

import static ai.neargo.shop.trade.payment.OrderPaymentCodes.Sql.CONFIRMED;
import static ai.neargo.shop.trade.payment.OrderPaymentCodes.Sql.PAY;
import static ai.neargo.shop.trade.payment.OrderPaymentCodes.Sql.REFUND;
import static ai.neargo.shop.trade.payment.OrderPaymentTimes.STORED_UTC;

import ai.neargo.shop.common.config.TradeSqlMapper;
import java.util.List;
import java.util.Map;
import org.apache.ibatis.annotations.Select;

/** 运营端门店订单详情的各段记录（订单领域 G4、G7、G8），都按订单号取；能不能看由调用方先按数据域查订单行判定 */
public interface OpsStoreOrderMapper extends TradeSqlMapper {

    record PaymentSummary(String storeOrderNo, String methods) {}

    /** 旧门店单可能没写 pay_summary。调用方已按门店限定当前页，不能用未成功的尝试代替实收。 */
    @Select("<script>"
            + " SELECT store_order_no, GROUP_CONCAT(DISTINCT method ORDER BY method SEPARATOR '+') AS methods"
            + " FROM ord_payment"
            + " WHERE tenant_no='MAIN' AND purpose=" + PAY + " AND status=" + CONFIRMED + " AND deleted=0"
            + " AND store_order_no IN"
            + " <foreach item=\"no\" collection=\"list\" open=\"(\" separator=\",\" close=\")\">#{no}</foreach>"
            + " GROUP BY store_order_no"
            + " </script> ")
    List<PaymentSummary> paymentSummaries(List<String> orders);

    /** 支付单号对应的订单号：正在收的在尝试表，已入账的在收款表 */
    @Select("""
            SELECT store_order_no FROM ord_terminal_payment WHERE tenant_no='MAIN' AND pay_order_no=#{no}
            UNION SELECT store_order_no FROM ord_payment WHERE tenant_no='MAIN' AND pay_order_no=#{no} AND store_order_no IS NOT NULL
            """)
    List<String> ordersOfPayment(String no);

    @Select("""
            SELECT line_no,title,sku_no,qty,price,amount,refunded_qty,refunded_minor FROM ord_item
            WHERE tenant_no='MAIN' AND store_order_no=#{no} AND deleted=0 ORDER BY id
            """)
    List<Map<String, Object>> items(String no);

    @Select("""
            SELECT attempt_no,entry,status,amount_minor,paid_minor,refunded_minor,currency,pay_order_no,terminal_no,pay_channel,
                payment_method,channel_trade_no,card_brand,RIGHT(card_masked,4) AS card_last4,fail_code,operator_no,
                created_at,paid_at,settled_at,expire_at
            FROM ord_terminal_payment WHERE tenant_no='MAIN' AND store_order_no=#{no} AND deleted=0 ORDER BY id
            """)
    List<Map<String, Object>> attempts(String no);

    @Select("SELECT record_no,purpose,source,method,pay_entry,amount_minor,currency,status,pay_order_no,pay_channel,"
            + " exception_reason,corrects_record_no,IF(purpose=" + REFUND + ",request_key,NULL) AS"
            + " refund_no,note,recorded_by,received_at,CASE WHEN " + STORED_UTC + " THEN 1 ELSE 0 END AS stored_utc"
            + " FROM ord_payment p WHERE tenant_no='MAIN' AND store_order_no=#{no} AND deleted=0 ORDER BY id ")
    List<Map<String, Object>> payments(String no);

    /** 退款过程：终端执行的在终端退款表；现金、原路退的在退款义务表（刷卡那一笔已由终端退款行表示，不重复列） */
    @Select("""
            SELECT * FROM (
                SELECT refund_attempt_no AS no,'CARD' AS kind,status,amount_minor,currency,reason,pay_order_no,refund_no,
                    operator_no,approver_no,fail_code,created_at,settled_at
                FROM ord_terminal_refund WHERE tenant_no='MAIN' AND store_order_no=#{no} AND deleted=0
                UNION ALL
                SELECT execution_no,kind,state,amount_minor,currency,NULL,payload_json,authority_proof,
                    created_by,NULL,error_code,created_at,FROM_UNIXTIME(finished_at/1000)
                FROM ord_refund_obligation WHERE tenant_no='MAIN' AND store_order_no=#{no} AND execution_no LIKE 'SRX%' AND deleted=0
                    AND (kind<>'CARD' OR authority_proof IS NULL)
            ) r ORDER BY created_at
            """)
    List<Map<String, Object>> refunds(String no);

    @Select("""
            SELECT event,from_status,status,label,operator_type,operator_no,at FROM ord_status_log
            WHERE sub_order_no=#{no} AND tenant_no='MAIN' ORDER BY id
            """)
    List<Map<String, Object>> timeline(String no);
}
