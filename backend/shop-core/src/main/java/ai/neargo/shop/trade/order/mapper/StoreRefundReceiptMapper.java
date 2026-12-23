package ai.neargo.shop.trade.order.mapper;

import ai.neargo.shop.common.config.TradeSqlMapper;
import ai.neargo.shop.trade.payment.OrderPaymentCodes.Sql;
import ai.neargo.shop.trade.payment.OrderPaymentTimes;
import java.time.LocalDateTime;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/** 退款小票事实用的只读查询：门店订单收款流水 {@code ord_payment} 上的退款行与被退的收款行。 */
public interface StoreRefundReceiptMapper extends TradeSqlMapper {

    record PaymentRow(String recordNo, String method, String payChannel, String payOrderNo, String correctsRecordNo,
                      String note, String recordedBy, String currency, LocalDateTime receivedAt, boolean storedUtc) { }

    String ROW = """
            SELECT record_no,method,pay_channel,pay_order_no,corrects_record_no,note,recorded_by,currency,received_at,
            """ + OrderPaymentTimes.STORED_UTC + """
             AS stored_utc FROM ord_payment p
            WHERE tenant_no=#{tenant} AND entity_no=#{entity} AND store_order_no=#{order} AND deleted=0
            """;

    /** 这个退款单号落帐的那一行；终端退款的单号在 {@code refund_no}，其余在 {@code request_key}。 */
    @Select(ROW + " AND purpose=" + Sql.REFUND + " AND (request_key=#{refundNo} OR refund_no=#{refundNo})"
            + " ORDER BY id LIMIT 1")
    PaymentRow refundRow(@Param("tenant") String tenant, @Param("entity") String entity, @Param("order") String order,
                         @Param("refundNo") String refundNo);

    /** 按收款记录号取一行：整单现金退款不写退款行，事件里的退款单号就是原现金收款的记录号。 */
    @Select(ROW + " AND record_no=#{recordNo}")
    PaymentRow paymentRow(@Param("tenant") String tenant, @Param("entity") String entity, @Param("order") String order,
                          @Param("recordNo") String recordNo);
}
