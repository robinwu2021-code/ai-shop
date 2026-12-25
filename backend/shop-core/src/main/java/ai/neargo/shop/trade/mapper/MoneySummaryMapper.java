package ai.neargo.shop.trade.mapper;

import static ai.neargo.shop.trade.order.mapper.AfterSaleRefundMapper.REFUND_IN_PAYMENTS;
import static ai.neargo.shop.trade.payment.OrderPaymentCodes.Sql.CONFIRMED;
import static ai.neargo.shop.trade.payment.OrderPaymentCodes.Sql.DEPOSIT;
import static ai.neargo.shop.trade.payment.OrderPaymentCodes.Sql.ONLINE;
import static ai.neargo.shop.trade.payment.OrderPaymentCodes.Sql.PAY;
import static ai.neargo.shop.trade.payment.OrderPaymentCodes.Sql.REFUND;
import static ai.neargo.shop.trade.payment.OrderPaymentCodes.Sql.RETURN;
import static ai.neargo.shop.trade.payment.OrderPaymentCodes.Sql.REVERSED;
import static ai.neargo.shop.trade.payment.OrderPaymentTimes.RECEIVED_IN_DAYS;

import ai.neargo.shop.trade.order.TransactedOrders;
import ai.neargo.shop.trade.service.MoneySummaryService.Money;
import ai.neargo.shop.trade.service.MoneySummaryService.Sold;
import ai.neargo.shop.common.config.TradeSqlMapper;
import ai.neargo.shop.common.time.BusinessCalendar;
import ai.neargo.shop.common.time.DayRange;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/** 金额统计的汇总查询（{@link ai.neargo.shop.trade.service.MoneySummaryService}） */
public interface MoneySummaryMapper extends TradeSqlMapper {

    @Select("<script>SELECT o.order_channel, o.order_kind, o.currency, COUNT(*) AS count, SUM(o.pay_amount) AS amount_minor,"
            + " SUM(o.discount_amount) AS discount_minor"
            + " FROM ord_store_order o WHERE o.tenant_no='MAIN' AND o.entity_no=#{entity} AND o.deleted=0"
            + " AND " + TransactedOrders.SQL_SCRIPT
            + " AND o.checkout_at &gt;= #{days.startLocal} AND o.checkout_at &lt; #{days.endLocal}"
            + " <if test='stores != null'> AND o.store_no IN"
            + " <foreach collection='stores' item='s' open='(' separator=',' close=')'>#{s}</foreach></if>"
            + " GROUP BY o.order_channel, o.order_kind, o.currency ORDER BY o.order_channel, o.order_kind, o.currency</script>")
    List<Sold> sold(@Param("entity") String entity, @Param("stores") Collection<String> stores,
                    @Param("days") DayRange days);

    /**
     * 一行收款记录算哪种方式。收款表别名 {@code p}；班次汇总也用它，两处不会说成两种方式。
     * 线上收款一律归 {@code ONLINE}，不看记下的方式：旧的线上收款没有记，走旧售后退的
     * （{@link #onlineRefunds}）也只能归这一行，拆开会收在一行、退在另一行。
     */
    String METHOD = "CASE WHEN p.biz_type='SV_RECHARGE' THEN 'SV_RECHARGE' WHEN p.source=" + ONLINE
            + " THEN 'ONLINE' ELSE COALESCE(p.method,'OTHER') END";

    /** 退出去的一行，不含退回的异常收款 */
    String IS_REFUND = "0 > p.amount_minor AND NOT (p.purpose=" + REFUND + " AND COALESCE(p.note,'')=" + RETURN + ")";

    /** 收与退的五个合计，列的先后就是 {@link Money} 的字段先后。不用小于号，在 {@code <script>} 内外都能拼 */
    String SUMS = " SUM(CASE WHEN p.amount_minor > 0 THEN 1 ELSE 0 END) AS collected_count,"
            + " SUM(CASE WHEN p.amount_minor > 0 THEN p.amount_minor ELSE 0 END) AS collected_minor,"
            + " SUM(CASE WHEN " + IS_REFUND + " THEN -p.amount_minor ELSE 0 END) AS refunded_minor,"
            + " SUM(CASE WHEN p.purpose=" + REFUND + " AND p.note=" + RETURN
            + " THEN -p.amount_minor ELSE 0 END) AS returned_minor,"
            + " SUM(CASE WHEN " + IS_REFUND + " THEN 1 ELSE 0 END) AS refunded_count";

    /**
     * 收款记录里进出的钱。现金整笔退会把原行改成 REVERSED 再记一行负数，所以两种状态都要；CANCELLED 是记错作废的，没收过。
     * 收款码、刷卡旧行没写 {@code received_at}，用建行时间。储值充值单独一种方式 {@code SV_RECHARGE}：是预收，不属于订单。
     */
    @Select("<script>SELECT o.order_channel, o.order_kind, " + METHOD + " AS method, p.currency," + SUMS
            + " FROM ord_payment p LEFT JOIN ord_store_order o ON o.store_order_no=p.store_order_no"
            + " WHERE p.tenant_no='MAIN' AND p.entity_no=#{entity} AND p.deleted=0"
            + " AND p.status IN (" + CONFIRMED + "," + REVERSED + ")"
            + " AND p.purpose IN (" + PAY + "," + DEPOSIT + "," + REFUND + ") AND (" + RECEIVED_IN_DAYS
            + " OR (p.received_at IS NULL AND p.created_at &gt;= #{days.startLocal}"
            + " AND p.created_at &lt; #{days.endLocal}))"
            + " <if test='stores != null'> AND p.store_no IN"
            + " <foreach collection='stores' item='s' open='(' separator=',' close=')'>#{s}</foreach></if>"
            + " GROUP BY 1,2,3,4 ORDER BY 1,2,3,4</script>")
    List<Money> payments(@Param("entity") String entity, @Param("stores") Collection<String> stores,
                         @Param("days") DayRange days);

    /** 线上单走售后旧执行的退款只记在售后单上；由统一退款单退的在 {@link #payments} 里，这里排除 */
    @Select("<script>SELECT o.order_channel, o.order_kind, 'ONLINE' AS method, o.currency, 0 AS collected_count,"
            + " 0 AS collected_minor, SUM(ord_after_sale.refund_minor) AS refunded_minor, 0 AS returned_minor,"
            + " COUNT(*) AS refunded_count"
            + " FROM ord_after_sale JOIN ord_store_order o ON o.store_order_no=ord_after_sale.store_order_no"
            + " WHERE o.tenant_no='MAIN' AND o.entity_no=#{entity} AND o.order_channel &lt;&gt; 'STORE'"
            + " AND ord_after_sale.deleted=0 AND ord_after_sale.refunded_at &gt;= #{days.startMillis}"
            + " AND ord_after_sale.refunded_at &lt; #{days.endMillis} AND NOT " + REFUND_IN_PAYMENTS
            + " <if test='stores != null'> AND o.store_no IN"
            + " <foreach collection='stores' item='s' open='(' separator=',' close=')'>#{s}</foreach></if>"
            + " GROUP BY o.order_channel, o.order_kind, o.currency ORDER BY o.order_channel, o.order_kind, o.currency</script>")
    List<Money> onlineRefunds(@Param("entity") String entity, @Param("stores") Collection<String> stores,
                              @Param("days") DayRange days);

    /** @param refundedAt UTC，见 {@link ai.neargo.shop.trade.payment.OrderPaymentTimes} */
    record StoreRefund(String entityNo, String storeNo, LocalDateTime refundedAt, long amountMinor) {
        /** 这笔退款算在哪一天 */
        public LocalDate day(BusinessCalendar calendar) {
            return calendar.dateOfUtc(refundedAt);
        }
    }

    /** 门店单的退款逐笔（日报用）：与 {@link #payments} 的 refunded 同一条件，退回异常收款不算 */
    @Select("SELECT p.entity_no, p.store_no, p.received_at AS refunded_at, -p.amount_minor AS amount_minor"
            + " FROM ord_payment p"
            + " WHERE p.tenant_no='MAIN' AND p.deleted=0 AND p.status=" + CONFIRMED + " AND p.amount_minor < 0"
            + " AND p.purpose IN (" + PAY + "," + REFUND + ")"
            + " AND COALESCE(p.biz_type,'')<>'SV_RECHARGE'"
            + " AND NOT (p.purpose=" + REFUND + " AND COALESCE(p.note,'')=" + RETURN + ") AND " + RECEIVED_IN_DAYS)
    List<StoreRefund> storeRefunds(@Param("days") DayRange days);

    /** 主体有没有走支付系统收过钱：有支付单号的收款记录，或发起过的终端收款；大于 0 就是有。作废、删除的也算 */
    @Select("SELECT COUNT(*) FROM (SELECT 1 AS hit WHERE EXISTS(SELECT 1 FROM ord_payment WHERE tenant_no='MAIN'"
            + " AND entity_no=#{entity} AND pay_order_no IS NOT NULL) OR EXISTS(SELECT 1 FROM ord_terminal_payment"
            + " WHERE tenant_no='MAIN' AND entity_no=#{entity})) t")
    int collectedThroughPay(@Param("entity") String entity);
}
