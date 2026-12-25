package ai.neargo.shop.trade.mapper;

import static ai.neargo.shop.trade.order.mapper.AfterSaleRefundMapper.REFUND_IN_PAYMENTS;
import static ai.neargo.shop.trade.payment.OrderPaymentCodes.Sql.AMOUNT_MISMATCH;
import static ai.neargo.shop.trade.payment.OrderPaymentCodes.Sql.CONFIRMED;
import static ai.neargo.shop.trade.payment.OrderPaymentCodes.Sql.DEPOSIT;
import static ai.neargo.shop.trade.payment.OrderPaymentCodes.Sql.DUPLICATE;
import static ai.neargo.shop.trade.payment.OrderPaymentCodes.Sql.LATE;
import static ai.neargo.shop.trade.payment.OrderPaymentCodes.Sql.ONLINE;
import static ai.neargo.shop.trade.payment.OrderPaymentCodes.Sql.PAY;
import static ai.neargo.shop.trade.payment.OrderPaymentCodes.Sql.REFUND;
import static ai.neargo.shop.trade.payment.OrderPaymentCodes.Sql.RETURN;
import static ai.neargo.shop.trade.payment.OrderPaymentCodes.Sql.REVERSED;
import static ai.neargo.shop.trade.payment.OrderPaymentTimes.RECEIVED_IN_DAYS;
import static ai.neargo.shop.trade.service.MoneySummaryService.RECHARGE;

import ai.neargo.shop.spi.trade.StoreMoneyPort;
import ai.neargo.shop.trade.order.StoreOrderValues;
import ai.neargo.shop.trade.order.TransactedOrders;
import ai.neargo.shop.trade.service.MoneySummaryService.Money;
import ai.neargo.shop.trade.service.MoneySummaryService.Sold;
import ai.neargo.shop.common.config.TradeSqlMapper;
import ai.neargo.shop.common.time.DayRange;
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
    String METHOD = "CASE WHEN p.biz_type='" + RECHARGE + "' THEN '" + RECHARGE + "' WHEN p.source="
            + ONLINE + " THEN 'ONLINE' ELSE COALESCE(p.method,'OTHER') END";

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
     * 哪些收款记录算进这几天，收款表别名 {@code p}。现金整笔退会把原行改成 REVERSED 再记一行负数，所以两种状态都要；
     * CANCELLED 是记错作废的，没收过。
     * 收款码、刷卡旧行没写 {@code received_at}，用建行时间。不用小于号，在 {@code <script>} 内外都能拼。
     */
    String IN_DAYS = " p.tenant_no='MAIN' AND p.deleted=0 AND p.status IN (" + CONFIRMED + "," + REVERSED + ")"
            + " AND p.purpose IN (" + PAY + "," + DEPOSIT + "," + REFUND + ") AND (" + RECEIVED_IN_DAYS
            + " OR (p.received_at IS NULL AND p.created_at >= #{days.startLocal}"
            + " AND #{days.endLocal} > p.created_at))";

    /** 收款记录里进出的钱。储值充值单独一种方式：是预收，不属于订单 */
    @Select("<script>SELECT o.order_channel, o.order_kind, " + METHOD + " AS method, p.currency," + SUMS
            + " FROM ord_payment p LEFT JOIN ord_store_order o ON o.store_order_no=p.store_order_no"
            + " WHERE p.entity_no=#{entity} AND" + IN_DAYS
            + " <if test='stores != null'> AND p.store_no IN"
            + " <foreach collection='stores' item='s' open='(' separator=',' close=')'>#{s}</foreach></if>"
            + " GROUP BY 1,2,3,4 ORDER BY 1,2,3,4</script>")
    List<Money> payments(@Param("entity") String entity, @Param("stores") Collection<String> stores,
                         @Param("days") DayRange days);

    /** 线上单走售后旧执行、这几天退成的 */
    String OLD_ONLINE_REFUNDS = " FROM ord_after_sale JOIN ord_store_order o"
            + " ON o.store_order_no=ord_after_sale.store_order_no"
            + " WHERE o.tenant_no='MAIN' AND o.order_channel &lt;&gt; 'STORE'"
            + " AND ord_after_sale.deleted=0 AND ord_after_sale.refunded_at &gt;= #{days.startMillis}"
            + " AND ord_after_sale.refunded_at &lt; #{days.endMillis} AND NOT " + REFUND_IN_PAYMENTS;

    /** 线上单走售后旧执行的退款只记在售后单上；由统一退款单退的在 {@link #payments} 里，这里排除 */
    @Select("<script>SELECT o.order_channel, o.order_kind, 'ONLINE' AS method, o.currency, 0 AS collected_count,"
            + " 0 AS collected_minor, SUM(ord_after_sale.refund_minor) AS refunded_minor, 0 AS returned_minor,"
            + " COUNT(*) AS refunded_count" + OLD_ONLINE_REFUNDS + " AND o.entity_no=#{entity}"
            + " <if test='stores != null'> AND o.store_no IN"
            + " <foreach collection='stores' item='s' open='(' separator=',' close=')'>#{s}</foreach></if>"
            + " GROUP BY o.order_channel, o.order_kind, o.currency ORDER BY o.order_channel, o.order_kind, o.currency</script>")
    List<Money> onlineRefunds(@Param("entity") String entity, @Param("stores") Collection<String> stores,
                              @Param("days") DayRange days);

    /** 一家店这几天的收与退，不含储值充值 */
    record StoreMoney(String entityNo, String storeNo, long collectedCount, long collectedMinor, long refundedMinor,
                      long returnedMinor, long refundedCount) { }

    /** 全部门店各自的收与退（日报用），与 {@link #payments} 同一条件、同一组合计；线上单的旧执行同样不在里面 */
    @Select("SELECT p.entity_no, p.store_no," + SUMS + " FROM ord_payment p WHERE" + IN_DAYS
            + " AND p.store_no IS NOT NULL AND COALESCE(p.biz_type,'')<>'" + RECHARGE + "'"
            + " GROUP BY p.entity_no, p.store_no ORDER BY p.entity_no, p.store_no")
    List<StoreMoney> storeMoney(@Param("days") DayRange days);

    /** 不排除的行业；没写行业的旧单都是零售 */
    String CALLER_KEPT = "<if test='!q.excludedCallers.isEmpty()'> AND COALESCE(o.caller,'"
            + StoreOrderValues.Caller.RETAIL + "') NOT IN"
            + " <foreach collection='q.excludedCallers' item='c' open='(' separator=',' close=')'>#{c}</foreach></if>";

    /** 一笔收款里属于订单的部分，收款表别名 {@code p}：重复付、晚到的整笔不算，多付的只算到应付为止 */
    String KEPT = "CASE WHEN p.amount_minor > 0 AND COALESCE(p.exception_reason,'') NOT IN (" + DUPLICATE + "," + LATE
            + ") THEN p.amount_minor - CASE WHEN p.exception_reason=" + AMOUNT_MISMATCH + " THEN "
            + OfflinePaymentMapper.RETURN_DUE + " ELSE 0 END ELSE 0 END";

    /** @param orphanCount 写了单号却找不到那张单的收款笔数，前三个数都不含它 */
    record OrderMoney(long orderCount, long collectedMinor, long refundedMinor, long orphanCount) { }

    /** 挂在门店订单上的收与退（{@link StoreMoneyPort}）。线上单的旧执行退款另由 {@link #onlineRefunded} 算 */
    @Select("<script>SELECT COUNT(DISTINCT CASE WHEN x.has_order AND x.kept > 0 THEN x.store_order_no END)"
            + " AS order_count,"
            + " COALESCE(SUM(CASE WHEN x.has_order THEN x.kept ELSE 0 END),0) AS collected_minor,"
            + " COALESCE(SUM(CASE WHEN x.has_order THEN x.refunded ELSE 0 END),0) AS refunded_minor,"
            + " COALESCE(SUM(CASE WHEN x.has_order THEN 0 ELSE 1 END),0) AS orphan_count"
            + " FROM (SELECT p.store_order_no, o.id IS NOT NULL AS has_order, " + KEPT + " AS kept,"
            + " CASE WHEN " + IS_REFUND + " THEN -p.amount_minor ELSE 0 END AS refunded"
            + " FROM ord_payment p LEFT JOIN ord_store_order o ON o.store_order_no=p.store_order_no"
            + " WHERE p.entity_no=#{q.entityNo} AND p.store_no=#{q.storeNo} AND p.store_order_no IS NOT NULL"
            + " AND COALESCE(p.currency,o.currency)=#{q.currency} AND COALESCE(p.biz_type,'') != '" + RECHARGE + "'"
            + " AND" + IN_DAYS + CALLER_KEPT + ") x</script>")
    OrderMoney orderMoney(@Param("q") StoreMoneyPort.Query query, @Param("days") DayRange days);

    /** {@link #onlineRefunds} 的合计，按 {@link StoreMoneyPort} 的条件 */
    @Select("<script>SELECT COALESCE(SUM(ord_after_sale.refund_minor),0)" + OLD_ONLINE_REFUNDS
            + " AND o.entity_no=#{q.entityNo} AND o.store_no=#{q.storeNo} AND o.currency=#{q.currency}" + CALLER_KEPT
            + "</script>")
    long onlineRefunded(@Param("q") StoreMoneyPort.Query query, @Param("days") DayRange days);

    /** 主体有没有走支付系统收过钱：有支付单号的收款记录，或发起过的终端收款；大于 0 就是有。作废、删除的也算 */
    @Select("SELECT COUNT(*) FROM (SELECT 1 AS hit WHERE EXISTS(SELECT 1 FROM ord_payment WHERE tenant_no='MAIN'"
            + " AND entity_no=#{entity} AND pay_order_no IS NOT NULL) OR EXISTS(SELECT 1 FROM ord_terminal_payment"
            + " WHERE tenant_no='MAIN' AND entity_no=#{entity})) t")
    int collectedThroughPay(@Param("entity") String entity);
}
