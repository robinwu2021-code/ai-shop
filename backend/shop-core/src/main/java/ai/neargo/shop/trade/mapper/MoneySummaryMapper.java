package ai.neargo.shop.trade.mapper;

import static ai.neargo.shop.trade.payment.OrderPaymentCodes.Sql.CONFIRMED;
import static ai.neargo.shop.trade.payment.OrderPaymentCodes.Sql.DEPOSIT;
import static ai.neargo.shop.trade.payment.OrderPaymentCodes.Sql.ONLINE;
import static ai.neargo.shop.trade.payment.OrderPaymentCodes.Sql.PAY;
import static ai.neargo.shop.trade.payment.OrderPaymentCodes.Sql.REFUND;
import static ai.neargo.shop.trade.payment.OrderPaymentCodes.Sql.RETURN;
import static ai.neargo.shop.trade.payment.OrderPaymentCodes.Sql.REVERSED;

import ai.neargo.shop.trade.order.TransactedOrders;
import ai.neargo.shop.trade.service.MoneySummaryService.Money;
import ai.neargo.shop.trade.service.MoneySummaryService.Sold;
import ai.neargo.shop.common.config.TradeSqlMapper;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/** 金额统计的汇总查询（{@link ai.neargo.shop.trade.service.MoneySummaryService}） */
public interface MoneySummaryMapper extends TradeSqlMapper {

    @Select("<script>SELECT o.order_channel, o.order_kind, o.currency, COUNT(*) AS count, SUM(o.pay_amount) AS amount_minor"
            + " FROM ord_store_order o WHERE o.tenant_no='MAIN' AND o.entity_no=#{entity} AND o.deleted=0"
            + " AND " + TransactedOrders.SQL_SCRIPT
            + " AND o.checkout_at &gt;= #{from} AND o.checkout_at &lt; #{to} <if test='stores != null'> AND o.store_no IN"
            + " <foreach collection='stores' item='s' open='(' separator=',' close=')'>#{s}</foreach></if>"
            + " GROUP BY o.order_channel, o.order_kind, o.currency ORDER BY o.order_channel, o.order_kind, o.currency</script>")
    List<Sold> sold(@Param("entity") String entity, @Param("stores") Collection<String> stores,
                    @Param("from") LocalDateTime from, @Param("to") LocalDateTime to);

    /**
     * 收款记录里进出的钱。现金整笔退会把原行改成 REVERSED 再记一行负数，所以两种状态都要；CANCELLED 是记错作废的，没收过。
     * 收款码、刷卡旧行没写 {@code received_at}，用建行时间。储值充值单独一种方式 {@code SV_RECHARGE}：是预收，不属于订单。
     */
    @Select("<script>SELECT o.order_channel, o.order_kind, CASE WHEN p.biz_type='SV_RECHARGE' THEN 'SV_RECHARGE'"
            + " ELSE COALESCE(p.method, CASE p.source WHEN " + ONLINE
            + " THEN 'ONLINE' ELSE 'OTHER' END) END AS method,"
            + " p.currency, SUM(CASE WHEN p.amount_minor &gt; 0 THEN 1 ELSE 0 END) AS collected_count,"
            + " SUM(CASE WHEN p.amount_minor &gt; 0 THEN p.amount_minor ELSE 0 END) AS collected_minor,"
            + " SUM(CASE WHEN p.amount_minor &lt; 0 AND NOT (p.purpose=" + REFUND
            + " AND COALESCE(p.note,'')=" + RETURN + ")"
            + " THEN -p.amount_minor ELSE 0 END) AS refunded_minor,"
            + " SUM(CASE WHEN p.purpose=" + REFUND + " AND p.note=" + RETURN + " THEN -p.amount_minor"
            + " ELSE 0 END) AS returned_minor"
            + " FROM ord_payment p LEFT JOIN ord_store_order o ON o.store_order_no=p.store_order_no"
            + " WHERE p.tenant_no='MAIN' AND p.entity_no=#{entity} AND p.deleted=0"
            + " AND p.status IN (" + CONFIRMED + "," + REVERSED + ")"
            + " AND p.purpose IN (" + PAY + "," + DEPOSIT + "," + REFUND + ") AND ((p.received_at &gt;= #{from}"
            + " AND p.received_at &lt; #{to})"
            + " OR (p.received_at IS NULL AND p.created_at &gt;= #{from} AND p.created_at &lt; #{to}))"
            + " <if test='stores != null'> AND p.store_no IN"
            + " <foreach collection='stores' item='s' open='(' separator=',' close=')'>#{s}</foreach></if>"
            + " GROUP BY 1,2,3,4 ORDER BY 1,2,3,4</script>")
    List<Money> payments(@Param("entity") String entity, @Param("stores") Collection<String> stores,
                         @Param("from") LocalDateTime from, @Param("to") LocalDateTime to);

    /** 线上单的退款记在售后单上，不在收款记录里 */
    @Select("<script>SELECT o.order_channel, o.order_kind, 'ONLINE' AS method, o.currency, 0 AS collected_count,"
            + " 0 AS collected_minor, SUM(a.refund_minor) AS refunded_minor, 0 AS returned_minor"
            + " FROM ord_after_sale a JOIN ord_store_order o ON o.store_order_no=a.store_order_no"
            + " WHERE o.tenant_no='MAIN' AND o.entity_no=#{entity} AND o.order_channel &lt;&gt; 'STORE' AND a.deleted=0"
            + " AND a.refunded_at &gt;= #{from} AND a.refunded_at &lt; #{to} <if test='stores != null'> AND o.store_no IN"
            + " <foreach collection='stores' item='s' open='(' separator=',' close=')'>#{s}</foreach></if>"
            + " GROUP BY o.order_channel, o.order_kind, o.currency ORDER BY o.order_channel, o.order_kind, o.currency</script>")
    List<Money> onlineRefunds(@Param("entity") String entity, @Param("stores") Collection<String> stores,
                              @Param("from") long fromMillis, @Param("to") long toMillis);

    record StoreRefund(String entityNo, String storeNo, LocalDateTime refundedAt, long amountMinor) { }

    /** 门店单的退款逐笔（日报用）：与 {@link #payments} 的 refunded 同一条件，退回异常收款不算 */
    @Select("SELECT entity_no, store_no, received_at AS refunded_at, -amount_minor AS amount_minor FROM ord_payment"
            + " WHERE tenant_no='MAIN' AND deleted=0 AND status=" + CONFIRMED + " AND amount_minor < 0"
            + " AND purpose IN (" + PAY + "," + REFUND + ")"
            + " AND COALESCE(biz_type,'')<>'SV_RECHARGE'"
            + " AND NOT (purpose=" + REFUND + " AND COALESCE(note,'')=" + RETURN + ") AND received_at >= #{from}"
            + " AND received_at < #{to} ")
    List<StoreRefund> storeRefunds(@Param("from") LocalDateTime from, @Param("to") LocalDateTime to);
}
