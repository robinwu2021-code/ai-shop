package ai.neargo.shop.trade.order.mapper;

import ai.neargo.shop.common.config.TradeSqlMapper;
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

    record Row(long id, String afterSaleNo, String storeOrderNo, String payload, String state, int attempts,
            String errorCode, long nextAttemptAt, Long finishedAt) {
    }

    record Leg(String executionNo, String state, long amountMinor, String refundNo, String errorCode,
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
            SELECT execution_no,state,amount_minor,authority_proof AS refund_no,error_code,finished_at,next_attempt_at
            FROM ord_refund_obligation
            WHERE tenant_no='MAIN' AND deleted=0 AND execution_no IN
                <foreach collection="nos" item="no" open="(" separator="," close=")">#{no}</foreach>
            ORDER BY id
            </script>
            """)
    List<Leg> legs(@Param("nos") Collection<String> refundNos);
}
