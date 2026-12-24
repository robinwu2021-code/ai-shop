package ai.neargo.shop.trade.order.mapper;

import ai.neargo.shop.common.config.TradeSqlMapper;
import ai.neargo.shop.trade.order.entity.OrdRefundExecution;
import java.util.Collection;
import java.util.List;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/**
 * 售后退款的方案（TDD-售后退款走统一退款单 §2.5）：{@code ord_refund_obligation} 里每张售后一行，{@code kind='AFTER_SALE'}，
 * {@code execution_no} 是 {@code ASR-} 加售后单号。记定下来的退哪几件、退多少、还不还库存，以及已经发起过几次退款。
 * 退款本身是统一退款单（{@code SRX…}），退款号由售后单号与第几次算出，所以这里按编号直接查，不扫表。
 *
 * <p>状态：PENDING 等钱退成，PROCESSING 钱已退、库存与券待归还，SUCCEEDED 都做完了。
 */
public interface AfterSaleRefundMapper extends TradeSqlMapper {

    String KIND = "AFTER_SALE";
    String WAITING_CASH = "PENDING";
    String WAITING_RESOURCES = "PROCESSING";
    String DONE = "SUCCEEDED";

    /**
     * 这张售后的钱由统一退款单退，每笔都有一行负数收款记录：报表已从收款记录算过，不要再从售后单算一遍。
     * 按方案行上的售后单号认，与开关现在开没开无关；零元的没有收款行，不算在内。外层直接查 {@code ord_after_sale}，不取别名。
     */
    String REFUND_IN_PAYMENTS = "EXISTS (SELECT 1 FROM ord_refund_obligation f WHERE f.tenant_no='MAIN'"
            + " AND f.store_order_no=ord_after_sale.store_order_no AND f.after_sale_no=ord_after_sale.after_sale_no"
            + " AND f.kind='" + KIND + "' AND f.amount_minor>0 AND f.deleted=0)";

    /**
     * 这张售后的钱没退成，要人处理：统一退款单等着退、却没有一笔在途；或旧执行（{@code RF-}）失败。
     * 与售后详情的退款进度同一口径。外层直接查 {@code ord_after_sale}，不取别名。
     */
    String REFUND_FAILED = "EXISTS (SELECT 1 FROM ord_refund_obligation f WHERE f.tenant_no='MAIN'"
            + " AND f.store_order_no=ord_after_sale.store_order_no AND f.after_sale_no=ord_after_sale.after_sale_no"
            + " AND f.deleted=0 AND ((f.kind='" + KIND + "' AND f.state='" + WAITING_CASH + "'"
            + " AND NOT EXISTS (SELECT 1 FROM ord_refund_obligation g WHERE g.tenant_no='MAIN'"
            + " AND g.store_order_no=f.store_order_no AND g.after_sale_no=f.after_sale_no AND g.id<>f.id"
            + " AND g.deleted=0 AND g.state IN ('" + OrdRefundExecution.PENDING + "','"
            + OrdRefundExecution.PROCESSING + "')))"
            + " OR (f.kind='" + OrdRefundExecution.CASH + "' AND f.execution_no LIKE 'RF-%' AND f.state='"
            + OrdRefundExecution.FAILED + "')))";

    record Row(long id, String afterSaleNo, String storeOrderNo, String payload, String state, int attempts,
            String errorCode, long nextAttemptAt, Long finishedAt) {
    }

    record Leg(String executionNo, String kind, String state, long amountMinor, String refundNo, String errorCode,
            Long finishedAt, long nextAttemptAt) {
    }

    String COLUMNS = "SELECT id,after_sale_no,store_order_no,payload_json AS payload,state,attempt_count AS attempts,"
            + "error_code,next_attempt_at,finished_at FROM ord_refund_obligation"
            + " WHERE tenant_no='MAIN' AND kind='" + KIND + "' AND deleted=0";

    @Insert("INSERT INTO ord_refund_obligation(tenant_no,execution_no,after_sale_no,store_order_no,kind,source_no,"
            + "currency,amount_minor,payload_json,state,created_by,next_attempt_at)"
            + " VALUES('MAIN',#{planNo},#{afterSaleNo},#{storeOrderNo},'" + KIND + "',#{afterSaleNo},#{currency},"
            + "#{amountMinor},#{payload},'" + WAITING_CASH + "',#{operator}," + Long.MAX_VALUE + ")")
    int insert(@Param("planNo") String planNo, @Param("afterSaleNo") String afterSaleNo,
            @Param("storeOrderNo") String storeOrderNo, @Param("currency") String currency,
            @Param("amountMinor") long amountMinor, @Param("payload") String payload,
            @Param("operator") String operator);

    @Select(COLUMNS + " AND execution_no=#{planNo}")
    Row find(@Param("planNo") String planNo);

    @Select(COLUMNS + " AND execution_no=#{planNo} FOR UPDATE")
    Row lock(@Param("planNo") String planNo);

    /** 又发起一次退款；次数变了说明别人先发起了，写 0 行 */
    @Update("UPDATE ord_refund_obligation SET attempt_count=#{attempt},last_attempt_at=#{now}"
            + " WHERE id=#{id} AND attempt_count=#{attempt}-1 AND state='" + WAITING_CASH + "'")
    int attempted(@Param("id") long id, @Param("attempt") int attempt, @Param("now") long now);

    @Update("UPDATE ord_refund_obligation SET state='" + WAITING_RESOURCES + "',next_attempt_at=#{now},"
            + "finished_at=#{now} WHERE id=#{id} AND state='" + WAITING_CASH + "'")
    int cashDone(@Param("id") long id, @Param("now") long now);

    @Update("UPDATE ord_refund_obligation SET state='" + DONE + "',error_code=NULL"
            + " WHERE id=#{id} AND state='" + WAITING_RESOURCES + "'")
    int resourcesDone(@Param("id") long id);

    @Update("UPDATE ord_refund_obligation SET error_code=#{error},next_attempt_at=#{next},last_attempt_at=#{now}"
            + " WHERE id=#{id} AND state='" + WAITING_RESOURCES + "'")
    int resourcesFailed(@Param("id") long id, @Param("error") String error, @Param("next") long next,
            @Param("now") long now);

    /** 钱已退、库存或券还没归还的（走 {@code idx_refund_obligation_recover}） */
    @Select(COLUMNS + " AND state='" + WAITING_RESOURCES + "' AND next_attempt_at<=#{now}"
            + " ORDER BY next_attempt_at,id LIMIT #{limit}")
    List<Row> resourcesDue(@Param("now") long now, @Param("limit") int limit);

    /** 这几次退款的每一笔 */
    @Select("""
            <script>
            SELECT execution_no,kind,state,amount_minor,authority_proof AS refund_no,error_code,finished_at,next_attempt_at
            FROM ord_refund_obligation
            WHERE tenant_no='MAIN' AND deleted=0 AND execution_no IN
                <foreach collection="nos" item="no" open="(" separator="," close=")">#{no}</foreach>
            ORDER BY id
            </script>
            """)
    List<Leg> legs(@Param("nos") Collection<String> refundNos);
}
