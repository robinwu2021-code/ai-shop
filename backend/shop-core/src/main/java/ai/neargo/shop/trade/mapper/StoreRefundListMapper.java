package ai.neargo.shop.trade.mapper;

import static ai.neargo.shop.trade.payment.OrderPaymentCodes.Sql.CONFIRMED;
import static ai.neargo.shop.trade.payment.OrderPaymentCodes.Sql.DEPOSIT;
import static ai.neargo.shop.trade.payment.OrderPaymentCodes.Sql.OFFLINE;
import static ai.neargo.shop.trade.payment.OrderPaymentCodes.Sql.ONLINE;
import static ai.neargo.shop.trade.payment.OrderPaymentCodes.Sql.PAY;
import static ai.neargo.shop.trade.payment.OrderPaymentCodes.Sql.REFUND;
import static ai.neargo.shop.trade.payment.OrderPaymentCodes.Sql.RETURN;
import static ai.neargo.shop.trade.payment.OrderPaymentCodes.Sql.STORE_COLLECT;

import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.common.config.TradeSqlMapper;
import ai.neargo.shop.common.time.DayRange;
import ai.neargo.shop.trade.order.entity.OrdRefundExecution;
import ai.neargo.shop.trade.order.mapper.RefundObligationMapper;
import ai.neargo.shop.trade.payment.StoreRefundCodes;
import ai.neargo.shop.trade.payment.StoreRefundCodes.Sql;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.springframework.transaction.annotation.Transactional;

/**
 * 门店退款单列表（TDD-Pocket只读数据补充 §7.2）。一家店退出去的钱记在三处，拼成一份，同一笔只出现一次：
 * 统一退款单、直接在收款终端发起的、只有退款流水的。异常收款的退回不是退款，不在内。
 */
public interface StoreRefundListMapper extends TradeSqlMapper {

    /** 收款终端退款的状态（{@code t}）换成列表的词 */
    String TERMINAL_STATE = "CASE WHEN t.status='SUCCEEDED' THEN " + Sql.SUCCEEDED
            + " WHEN t.status IN ('FAILED','EXPIRED') THEN " + Sql.FAILED
            + " WHEN t.status='UNKNOWN' OR t.fail_code='" + StoreRefundCodes.MANUAL_CONFIRM + "' THEN " + Sql.TO_CONFIRM
            + " WHEN t.status='PREPARED' THEN " + Sql.TERMINAL_REQUIRED + " ELSE " + Sql.PROCESSING + " END";

    String IN_NOS = " IN <foreach collection='nos' item='no' open='(' separator=',' close=')'>#{no}</foreach>";
    String FROM_DAY = "created_at &gt;= #{days.startLocal}";
    String TO_DAY = "created_at &lt; #{days.endLocal}</if>";

    /** 没有计划、也不是终端退的流水，用退款号认 */
    String RECORD_NO = "COALESCE(p.request_key,p.record_no)";

    /** 已由后一次接手的失败（{@link #retried}）不列 */
    String NOT_TAKEN_OVER = " <if test='takenOver != null and !takenOver.isEmpty()'> AND o.id NOT IN"
            + " <foreach collection='takenOver' item='id' open='(' separator=',' close=')'>#{id}</foreach></if>";

    /** 这次退款退哪几行：记在它的第一笔上（{@code ServiceLineRefunds}），没按行退的为空 */
    String LINES_OF = "(SELECT MAX(f.result_json) FROM ord_refund_obligation f WHERE f.tenant_no='MAIN' AND f.deleted=0"
            + " AND f.execution_no=";

    /** @param afterSaleNo 两次都是替它退的；空 = 都是柜台自己发起的，这时才看退哪几行 */
    record Retried(long id, String afterSaleNo, String refundLines, String laterLines) { }

    /**
     * 退款单里失败、之后又退过的那些笔，每有一次后来的退款一行。同一张售后的：后来又发起过就算，再退的就是没退成的那部分；
     * 柜台自己发起的：两次之间没有记关联，后来那笔退的是同一笔收款、同样金额，而且已经退成。
     */
    @Select("SELECT o.id, o.after_sale_no, " + LINES_OF + "o.execution_no) AS refund_lines, "
            + LINES_OF + "n.execution_no) AS later_lines"
            + " FROM ord_refund_obligation o"
            + " JOIN ord_store_order s ON s.tenant_no='MAIN' AND s.store_order_no=o.store_order_no"
            + " JOIN ord_refund_obligation n ON n.tenant_no='MAIN' AND n.store_order_no=o.store_order_no AND n.id>o.id"
            + " AND n.execution_no<>o.execution_no AND n.deleted=0"
            + " AND n.execution_no LIKE '" + StoreOrderRefundMapper.PREFIX + "%'"
            + " AND (n.after_sale_no=o.after_sale_no OR n.after_sale_no IS NULL AND o.after_sale_no IS NULL"
            + " AND n.source_no=o.source_no AND n.amount_minor=o.amount_minor"
            + " AND n.state='" + OrdRefundExecution.SUCCEEDED + "')"
            + " WHERE o.tenant_no='MAIN' AND s.entity_no=#{entityNo} AND s.store_no=#{storeNo} AND o.deleted=0"
            + " AND o.execution_no LIKE '" + StoreOrderRefundMapper.PREFIX + "%'"
            + " AND o.state='" + OrdRefundExecution.FAILED + "'"
            + " AND o.created_at>=#{days.startLocal} AND o.created_at<#{days.endLocal}")
    List<Retried> retried(@Param("entityNo") String entityNo, @Param("storeNo") String storeNo,
            @Param("days") DayRange days);

    // 只缓存本次范围内的退款义务主键。先限定主体、门店，再与另外两种来源一起分组和翻页。
    @Select("<script>SELECT o.id FROM ord_refund_obligation o"
            + " JOIN ord_store_order s ON s.tenant_no='MAIN' AND s.store_order_no=o.store_order_no"
            + " WHERE o.tenant_no='MAIN' AND s.entity_no=#{entityNo} AND s.store_no=#{storeNo} AND o.deleted=0"
            + " AND o.execution_no LIKE '" + StoreOrderRefundMapper.PREFIX + "%' AND o.state&lt;&gt;'"
            + RefundObligationMapper.SKIPPED + "'" + NOT_TAKEN_OVER + " <if test='days != null'> AND o." + FROM_DAY + " AND o." + TO_DAY
            + " <if test='nos != null'> AND o.execution_no" + IN_NOS + "</if>"
            + "</script>")
    List<Long> scopedIds(@Param("entityNo") String entityNo, @Param("storeNo") String storeNo,
            @Param("days") DayRange days, @Param("nos") Collection<String> nos, @Param("takenOver") Collection<Long> takenOver);

    /** 每笔一行，三段的列一一对应 */
    String LEGS = "SELECT o.execution_no AS refund_no, " + Sql.ORDER + " AS origin, o.id AS seq, o.store_order_no,"
            + " o.after_sale_no, o.kind, p.method, p.pay_channel, NULLIF(o.payload_json,'') AS pay_order_no,"
            + " o.amount_minor, o.currency, CASE WHEN o.state='SUCCEEDED' THEN " + Sql.SUCCEEDED
            + " WHEN o.state='FAILED' THEN " + Sql.FAILED + " WHEN o.error_code='" + StoreRefundCodes.MANUAL_CONFIRM
            + "' THEN " + Sql.TO_CONFIRM + " WHEN t.id IS NOT NULL THEN " + TERMINAL_STATE + " ELSE " + Sql.PROCESSING
            + " END AS state, o.error_code AS fail_code, o.created_by AS operator_no, o.created_at AS requested_at,"
            + " o.finished_at AS finished_millis, NULL AS settled_at, NULL AS received_at"
            + " FROM ord_refund_obligation o"
            + " LEFT JOIN ord_payment p ON p.tenant_no='MAIN' AND p.record_no=o.source_no"
            + " LEFT JOIN ord_terminal_refund t ON o.kind='CARD' AND t.tenant_no='MAIN'"
            + " AND t.refund_attempt_no=o.authority_proof"
            + " WHERE o.tenant_no='MAIN' AND o.deleted=0"
            + " <choose><when test='ids != null and !ids.isEmpty()'> AND o.id IN"
            + " <foreach collection='ids' item='id' open='(' separator=',' close=')'>#{id}</foreach>"
            + " </when><otherwise> AND 1=0</otherwise></choose>"
            + " UNION ALL SELECT t.refund_attempt_no, " + Sql.TERMINAL + ", t.id, t.store_order_no, NULL, 'CARD', p.method,"
            + " p.pay_channel, t.pay_order_no, t.amount_minor, t.currency, " + TERMINAL_STATE + ", t.fail_code,"
            + " t.operator_no, t.created_at, NULL, t.settled_at, NULL"
            + " FROM ord_terminal_refund t"
            + " LEFT JOIN ord_payment p ON p.tenant_no='MAIN' AND p.pay_order_no=t.pay_order_no"
            + " AND p.store_order_no=t.store_order_no"
            + " WHERE t.tenant_no='MAIN' AND t.entity_no=#{entityNo} AND t.store_no=#{storeNo} AND t.deleted=0"
            + " AND t.kind_requested&lt;&gt;" + RETURN
            + " AND NOT EXISTS (SELECT 1 FROM ord_refund_obligation x WHERE x.store_order_no=t.store_order_no"
            + " AND x.kind='CARD' AND x.authority_proof=t.refund_attempt_no AND x.deleted=0)"
            + " <if test='days != null'> AND t." + FROM_DAY + " AND t." + TO_DAY
            + " <if test='nos != null'> AND t.refund_attempt_no" + IN_NOS + "</if>"
            + " UNION ALL SELECT " + RECORD_NO + ", " + Sql.RECORD + ", p.id, p.store_order_no, NULL,"
            + " CASE WHEN p.method='STORED_VALUE' THEN 'STORED_VALUE' WHEN p.source&lt;&gt;" + OFFLINE + " THEN 'COLLECT'"
            + " WHEN p.method='CASH' THEN 'CASH' ELSE 'EXTERNAL' END,"
            + " p.method, p.pay_channel, q.pay_order_no, -p.amount_minor, p.currency, " + Sql.SUCCEEDED + ", NULL,"
            + " p.recorded_by, p.created_at, NULL, NULL, p.received_at"
            + " FROM ord_payment p"
            + " LEFT JOIN ord_payment q ON q.tenant_no='MAIN' AND q.record_no=p.corrects_record_no"
            + " WHERE p.tenant_no='MAIN' AND p.entity_no=#{entityNo} AND p.store_no=#{storeNo} AND p.deleted=0"
            + " AND p.status=" + CONFIRMED + " AND p.purpose IN (" + PAY + "," + DEPOSIT + "," + REFUND + ")"
            + " AND " + MoneySummaryMapper.IS_REFUND
            + " AND NOT EXISTS (SELECT 1 FROM ord_refund_obligation x WHERE x.store_order_no=p.store_order_no"
            + " AND x.authority_proof=p.request_key AND x.deleted=0)"
            + " AND NOT EXISTS (SELECT 1 FROM ord_terminal_refund y WHERE y.tenant_no='MAIN'"
            + " AND y.refund_no=p.request_key)" + " <if test='days != null'> AND p." + FROM_DAY + " AND p." + TO_DAY
            + " <if test='nos != null'> AND " + RECORD_NO + IN_NOS + "</if>";

    /** 整次的状态：几笔里最要紧的，先后同 {@code StoreRefundCodes.State#URGENT_FIRST} */
    String STATE = "SUBSTRING(MIN(CONCAT(CASE l.state WHEN " + Sql.TO_CONFIRM + " THEN 1 WHEN " + Sql.TERMINAL_REQUIRED
            + " THEN 2 WHEN " + Sql.PROCESSING + " THEN 3 WHEN " + Sql.FAILED + " THEN 4 ELSE 5 END, l.state)),2)";

    record Head(String refundNo, LocalDateTime requestedAt, String state) { }

    /** 一页退款单号，新的在前；{@code at}、{@code after} 是上一页最后一条 */
    @Select("<script>SELECT * FROM (SELECT l.refund_no, MIN(l.requested_at) AS requested_at, " + STATE + " AS state"
            + " FROM (" + LEGS + ") l GROUP BY l.refund_no) r"
            + " <where><if test='states != null'> r.state IN"
            + " <foreach collection='states' item='s' open='(' separator=',' close=')'>#{s}</foreach></if>"
            + " <if test='at != null'> AND (r.requested_at &lt; #{at}"
            + " OR (r.requested_at=#{at} AND r.refund_no &lt; #{after}))</if></where>"
            + " ORDER BY r.requested_at DESC, r.refund_no DESC LIMIT #{limit}</script>")
    List<Head> pageForIds(@Param("entityNo") String entityNo, @Param("storeNo") String storeNo, @Param("days") DayRange days,
            @Param("nos") Collection<String> nos, @Param("ids") Collection<Long> ids,
            @Param("states") Collection<String> states,
            @Param("at") LocalDateTime at, @Param("after") String after, @Param("limit") int limit);

    @Transactional(transactionManager = ModuleDataSources.TRADE_TX_MANAGER, readOnly = true)
    default List<Head> page(String entityNo, String storeNo, DayRange days, Collection<String> nos,
            Collection<Long> takenOver, Collection<String> states, LocalDateTime at, String after, int limit) {
        return pageForIds(entityNo, storeNo, days, nos, scopedIds(entityNo, storeNo, days, nos, takenOver),
                states, at, after, limit);
    }

    /** @param settledAt 与建行时间同一存法；{@code receivedAt} 是 UTC，见 {@link ai.neargo.shop.trade.payment.OrderPaymentTimes} */
    record Leg(String refundNo, String origin, long seq, String storeOrderNo, String afterSaleNo, String kind, String method,
               String payChannel, String payOrderNo, long amountMinor, String currency, String state, String failCode,
               String operatorNo, LocalDateTime requestedAt, Long finishedMillis, LocalDateTime settledAt,
               LocalDateTime receivedAt) { }

    @Select("<script>" + LEGS + " ORDER BY refund_no, seq</script>")
    List<Leg> legsForIds(@Param("entityNo") String entityNo, @Param("storeNo") String storeNo, @Param("days") DayRange days,
            @Param("nos") Collection<String> nos, @Param("ids") Collection<Long> ids);

    @Transactional(transactionManager = ModuleDataSources.TRADE_TX_MANAGER, readOnly = true)
    default List<Leg> legs(String entityNo, String storeNo, DayRange days, Collection<String> nos, Collection<Long> takenOver) {
        return legsForIds(entityNo, storeNo, days, nos, scopedIds(entityNo, storeNo, days, nos, takenOver));
    }

    record PayRefund(String refundNo, String storeOrderNo, String payOrderNo) { }

    /** near-pay 的退款单号属于哪张门店订单、退的是哪笔支付：退成的看流水，在途与失败的看退款单，刷卡的看终端退款 */
    @Select("<script>SELECT p.request_key AS refund_no, p.store_order_no, q.pay_order_no FROM ord_payment p"
            + " LEFT JOIN ord_payment q ON q.tenant_no='MAIN' AND q.record_no=p.corrects_record_no"
            + " WHERE p.entity_no=#{entityNo} AND p.source IN (" + STORE_COLLECT + "," + ONLINE + ") AND p.request_key" + IN_NOS
            + " AND p.purpose=" + REFUND + " AND p.deleted=0"
            + " UNION SELECT t.refund_no, t.store_order_no, t.pay_order_no FROM ord_terminal_refund t"
            + " WHERE t.tenant_no='MAIN' AND t.entity_no=#{entityNo} AND t.refund_no" + IN_NOS
            + "</script>")
    List<PayRefund> recorded(@Param("entityNo") String entityNo, @Param("nos") Collection<String> refundNos);

    @Select("<script>SELECT DISTINCT o.authority_proof, o.store_order_no, o.payload_json FROM ord_refund_obligation o"
            + " JOIN ord_store_order s ON s.tenant_no='MAIN' AND s.store_order_no=o.store_order_no AND s.entity_no=#{entityNo}"
            + " WHERE o.tenant_no='MAIN' AND o.state IN ('PROCESSING','FAILED') AND o.kind='COLLECT' AND o.deleted=0"
            + " AND o.authority_proof" + IN_NOS + "</script>")
    List<PayRefund> pendingOrFailed(@Param("entityNo") String entityNo, @Param("nos") Collection<String> refundNos);

    @Transactional(transactionManager = ModuleDataSources.TRADE_TX_MANAGER, readOnly = true)
    default List<PayRefund> payRefunds(String entityNo, Collection<String> refundNos) {
        if (refundNos.isEmpty()) return List.of();
        var sources = new LinkedHashSet<>(recorded(entityNo, refundNos));
        sources.addAll(pendingOrFailed(entityNo, refundNos));
        return List.copyOf(sources);
    }
}
