package ai.neargo.shop.trade.mapper;

import static ai.neargo.shop.trade.payment.OrderPaymentCodes.Sql.CONFIRMED;
import static ai.neargo.shop.trade.payment.OrderPaymentCodes.Sql.OFFLINE;
import static ai.neargo.shop.trade.payment.OrderPaymentCodes.Sql.PAY;
import static ai.neargo.shop.trade.payment.OrderPaymentCodes.Sql.REFUND;
import static ai.neargo.shop.trade.payment.OrderPaymentCodes.Sql.RETURN;
import static ai.neargo.shop.trade.payment.OrderPaymentCodes.Sql.STORE_COLLECT;

import ai.neargo.shop.common.config.TradeSqlMapper;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/**
 * 门店订单收过的每一笔，作废的、异常的都在。订单详情（TDD-Pocket只读数据补充 §7.3）与
 * 查谁收的款（零售-门店订单收款与取消记录只读接口）共用，各自挑要的
 */
public interface StoreOrderReceiptMapper extends TradeSqlMapper {

    /**
     * @param recordNo       没挂进流水的异常收款为空
     * @param entered        店员在端上记的，1 是
     * @param refundedMinor  这一笔已退多少；{@code returnedMinor} 是当异常收款退回的，不算订单的退款
     * @param attemptPaidAt  与 {@code createdAt} 同是服务端本地时间；{@code receivedAt} 是 UTC
     */
    record ReceiptRow(String storeOrderNo, String recordNo, String source, String method, String payChannel, String payEntry, String payOrderNo,
                      long amountMinor, String currency, String status, String exceptionReason, String attemptStatus,
                      String operatorNo, LocalDateTime attemptPaidAt, LocalDateTime receivedAt, LocalDateTime createdAt,
                      long version, int entered, long refundedMinor, long returnedMinor) { }

    String PAID_BACK = "(SELECT COALESCE(SUM(-r.amount_minor),0) FROM ord_payment r WHERE r.tenant_no='MAIN'"
            + " AND r.store_order_no=p.store_order_no AND r.corrects_record_no=p.record_no AND r.purpose=" + REFUND
            + " AND r.deleted=0 AND COALESCE(r.note,'')";

    String ORDERS = " IN <foreach collection='storeOrderNos' item='no' open='(' separator=',' close=')'>#{no}</foreach>";

    @Select("<script>SELECT p.store_order_no,p.record_no,p.source,COALESCE(t.payment_method,p.method) AS method,p.pay_channel,"
            + " CASE WHEN p.pay_entry='SCAN_CUSTOMER' THEN p.pay_entry ELSE COALESCE(t.entry,p.pay_entry) END AS pay_entry,"
            + " p.pay_order_no,p.amount_minor,p.currency,p.status,p.exception_reason,t.status AS attempt_status,"
            + " COALESCE(p.recorded_by,t.operator_no) AS operator_no,t.paid_at AS attempt_paid_at,p.received_at,p.created_at,"
            + " p.version,CASE WHEN p.offline_request_hash IS NULL THEN 0 ELSE 1 END AS entered,"
            + PAID_BACK + "&lt;>" + RETURN + ") AS refunded_minor," + PAID_BACK + "=" + RETURN + ") AS returned_minor"
            + " FROM ord_payment p"
            + " LEFT JOIN ord_terminal_payment t ON t.tenant_no=p.tenant_no AND t.pay_order_no=p.pay_order_no"
            + " WHERE p.tenant_no='MAIN' AND p.entity_no=#{entityNo} AND p.store_no=#{storeNo}"
            + " AND p.store_order_no" + ORDERS + " AND p.purpose=" + PAY + " AND p.amount_minor>0 AND p.deleted=0"
            + " UNION ALL SELECT t.store_order_no,NULL," + STORE_COLLECT + ",t.payment_method,t.pay_channel,t.entry,t.pay_order_no,"
            + " t.paid_minor,t.currency," + CONFIRMED + ",t.fail_code,t.status,t.operator_no,t.paid_at,NULL,t.created_at,"
            + " t.version,0,0,CASE WHEN t.status='RETURNED' THEN t.paid_minor ELSE 0 END"
            + " FROM ord_terminal_payment t"
            + " WHERE t.tenant_no='MAIN' AND t.entity_no=#{entityNo} AND t.store_no=#{storeNo}"
            + " AND t.store_order_no" + ORDERS + " AND t.status IN ('EXCEPTION','RETURNED') AND t.paid_minor>0"
            + " AND t.pay_order_no IS NOT NULL AND NOT EXISTS (SELECT 1 FROM ord_payment p WHERE p.tenant_no='MAIN'"
            + " AND p.source=" + STORE_COLLECT + " AND p.pay_order_no=t.pay_order_no)</script>")
    List<ReceiptRow> receipts(@Param("entityNo") String entityNo, @Param("storeNo") String storeNo,
            @Param("storeOrderNos") Collection<String> storeOrderNos);

    /**
     * 线上单由店员确认当面收款的那一笔（{@link OfflinePaymentMapper#insertGroupOffline}）。整笔只记一行、挂在第一张单上，
     * 这里按盖住的每张单各回一行，金额是那张单自己的应付，加起来就是整笔。
     */
    @Select("<script>SELECT o.store_order_no,p.record_no,p.source,p.method,p.pay_channel,p.pay_entry,p.pay_order_no,"
            + " LEAST(p.amount_minor,o.pay_amount) AS amount_minor,p.currency,p.status,p.exception_reason,"
            + " NULL AS attempt_status,p.recorded_by AS operator_no,NULL AS attempt_paid_at,p.received_at,p.created_at,"
            + " p.version,1 AS entered,0 AS refunded_minor,0 AS returned_minor"
            + " FROM ord_store_order o JOIN ord_payment p ON p.tenant_no=o.tenant_no AND p.entity_no=o.entity_no"
            + " AND p.source=" + OFFLINE + " AND p.request_key=CONCAT('GROUP:',o.pay_group_no)"
            + " WHERE o.tenant_no='MAIN' AND o.entity_no=#{entityNo} AND o.store_no=#{storeNo}"
            + " AND o.store_order_no" + ORDERS + " AND o.pay_amount>0 AND p.purpose=" + PAY
            + " AND p.deleted=0</script>")
    List<ReceiptRow> groupReceipts(@Param("entityNo") String entityNo, @Param("storeNo") String storeNo,
            @Param("storeOrderNos") Collection<String> storeOrderNos);
}
