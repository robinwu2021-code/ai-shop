package ai.neargo.shop.trade.mapper;

import ai.neargo.shop.common.config.TradeSqlMapper;
import ai.neargo.shop.trade.service.PosHoldService.Counter;
import ai.neargo.shop.trade.service.PosHoldStatus;
import java.util.List;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

public interface PosHoldMapper extends TradeSqlMapper {
    /** 时刻都是毫秒时间戳：由写入它们的库换算，不受 JVM 时区影响。leaseEndMs 只在此刻有有效认领时才有 */
    record Row(String holdNo, String requestHash, String currency, long amountMinor, String items, String status,
               String cashierNo, String claimHash, String storeOrderNo, String recordNo, int live, int leased,
               long expiresAtMs, Long leaseEndMs, String createdBy, long createdAtMs) {}

    /** 状态值的 SQL 写法（带引号），取自 {@link PosHoldStatus}；下面的 SQL 只拼这几个，不写字面量 */
    String OPEN = "'" + PosHoldStatus.OPEN + "'", CLAIMED = "'" + PosHoldStatus.CLAIMED + "'",
            ORDERED = "'" + PosHoldStatus.ORDERED + "'", PAID = "'" + PosHoldStatus.PAID + "'";

    String SCOPE = " tenant_no='MAIN' AND entity_no=#{c.entity} AND store_no=#{c.store} ";
    String SELECT = """
            SELECT hold_no,request_hash,currency,amount_minor,items,
                   CASE WHEN status=""" + CLAIMED + " AND lease_end<=NOW(3) THEN " + OPEN + """
             ELSE status END AS status,
                   cashier_no,claim_hash,store_order_no,record_no,
                   IF(expires_at>NOW(3),1,0) AS live,IF(lease_end>NOW(3),1,0) AS leased,
                   CAST(ROUND(UNIX_TIMESTAMP(expires_at)*1000) AS SIGNED) AS expires_at_ms,
                   CASE WHEN status=""" + CLAIMED + """
             AND lease_end>NOW(3) THEN CAST(ROUND(UNIX_TIMESTAMP(lease_end)*1000) AS SIGNED) END AS lease_end_ms,
                   created_by,CAST(ROUND(UNIX_TIMESTAMP(created_at)*1000) AS SIGNED) AS created_at_ms
            FROM ord_pos_hold WHERE
            """ + SCOPE;

    @Insert("""
            INSERT INTO ord_pos_hold
              (tenant_no,entity_no,store_no,hold_no,request_hash,currency,amount_minor,items,status,expires_at,created_by)
            VALUES ('MAIN',#{c.entity},#{c.store},#{no},#{hash},#{currency},#{amount},#{items},
                    """ + OPEN + """
            ,DATE_ADD(NOW(3),INTERVAL 15 MINUTE),#{c.actor})
            ON DUPLICATE KEY UPDATE id=id
            """)
    int insert(@Param("c") Counter c, @Param("no") String no, @Param("hash") String hash,
               @Param("currency") String currency, @Param("amount") long amount, @Param("items") String items);

    @Select(SELECT + " AND hold_no=#{no} FOR UPDATE")
    Row lock(@Param("c") Counter c, @Param("no") String no);

    @Select(SELECT + " AND hold_no=#{no}")
    Row find(@Param("c") Counter c, @Param("no") String no);

    @Select(SELECT + " AND expires_at>NOW(3) AND (status=" + OPEN + " OR (status=" + CLAIMED
            + " AND (lease_end<=NOW(3) OR cashier_no=#{c.actor}))) ORDER BY id LIMIT 100")
    List<Row> list(@Param("c") Counter c);

    @Update("UPDATE ord_pos_hold SET status=" + CLAIMED + ",cashier_no=#{c.actor},claim_hash=#{hash},"
            + "lease_end=LEAST(expires_at,DATE_ADD(NOW(3),INTERVAL 3 MINUTE)) WHERE " + SCOPE
            + "AND hold_no=#{no} AND expires_at>NOW(3) AND (status=" + OPEN + " OR (status=" + CLAIMED
            + " AND lease_end<=NOW(3)))")
    int claim(@Param("c") Counter c, @Param("no") String no, @Param("hash") String hash);

    String LEASE = "AND hold_no=#{no} AND status=" + CLAIMED + " AND cashier_no=#{c.actor} AND claim_hash=#{hash} "
            + "AND lease_end>NOW(3) AND expires_at>NOW(3)";

    @Update("UPDATE ord_pos_hold SET status=" + OPEN + ",cashier_no=NULL,claim_hash=NULL,lease_end=NULL WHERE "
            + SCOPE + LEASE)
    int release(@Param("c") Counter c, @Param("no") String no, @Param("hash") String hash);

    @Update("UPDATE ord_pos_hold SET status=" + ORDERED + ",store_order_no=#{order} WHERE " + SCOPE + LEASE)
    int ordered(@Param("c") Counter c, @Param("no") String no, @Param("hash") String hash,
                @Param("order") String order);

    @Update("UPDATE ord_pos_hold SET status=" + PAID + ",store_order_no=#{order},record_no=#{record} WHERE "
            + SCOPE + LEASE)
    int finish(@Param("c") Counter c, @Param("no") String no, @Param("hash") String hash,
               @Param("order") String order, @Param("record") String record);
}
