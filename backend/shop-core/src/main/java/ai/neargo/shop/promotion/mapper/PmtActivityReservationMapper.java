package ai.neargo.shop.promotion.mapper;

import ai.neargo.shop.common.config.MemberMarketingTableMapper;
import ai.neargo.shop.promotion.entity.PmtActivityReservation;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/** The reservation state transition, budget and participant deltas share the same core transaction. */
public interface PmtActivityReservationMapper extends MemberMarketingTableMapper<PmtActivityReservation> {
    @Select("SELECT * FROM pmt_reservation WHERE reservation_type='ACTIVITY' AND deleted=0 AND status='RESERVED' "
            + "AND deadline<=CURRENT_TIMESTAMP(3) ORDER BY deadline,id LIMIT #{limit}")
    java.util.List<PmtActivityReservation> pending(@Param("limit") int limit);

    @Update("UPDATE pmt_reservation SET deadline=#{retryAfter},updated_at=CURRENT_TIMESTAMP(3) "
            + "WHERE reservation_type='ACTIVITY' AND tenant_no=#{tenant} AND reservation_no=#{no} AND deleted=0 AND status='RESERVED'")
    int defer(@Param("tenant") String tenant, @Param("no") String no,
              @Param("retryAfter") java.time.LocalDateTime retryAfter);


    @Select("SELECT * FROM pmt_reservation WHERE reservation_type='ACTIVITY' AND tenant_no=#{tenant} AND source_key=#{source} "
            + "AND deleted=0 FOR UPDATE")
    PmtActivityReservation lockSource(@Param("tenant") String tenant, @Param("source") String source);

    @Select("SELECT * FROM pmt_reservation WHERE reservation_type='ACTIVITY' AND tenant_no=#{tenant} AND reservation_no=#{no} "
            + "AND deleted=0 FOR UPDATE")
    PmtActivityReservation lock(@Param("tenant") String tenant, @Param("no") String no);

    @Update("UPDATE pmt_reservation SET status=#{status},pay_fact_no=#{fact},version=version+1,"
            + "updated_at=CURRENT_TIMESTAMP(3) WHERE reservation_type='ACTIVITY' AND tenant_no=#{tenant} AND reservation_no=#{no} "
            + "AND deleted=0 AND status='RESERVED' AND #{status} IN ('COMMITTED','RELEASED')")
    int settle(@Param("tenant") String tenant, @Param("no") String no,
               @Param("status") String status, @Param("fact") String fact);

    /** A reservation whose caller rolled back never became part of any fact; remove it so the source can retry. */
    @Delete("DELETE FROM pmt_reservation WHERE reservation_type='ACTIVITY' AND tenant_no=#{tenant} "
            + "AND reservation_no=#{no} AND status='RESERVED'")
    int discard(@Param("tenant") String tenant, @Param("no") String no);

    /** Order-side activity capacity ledger (type ORDER_ACT), keyed by sub-order and activity. */
    @Select("SELECT * FROM pmt_reservation WHERE reservation_type='ORDER_ACT' AND tenant_no=#{tenant} AND source_key=#{source} "
            + "AND deleted=0 FOR UPDATE")
    PmtActivityReservation lockOrder(@Param("tenant") String tenant, @Param("source") String source);

    @Update("UPDATE pmt_reservation SET status=#{to},version=version+1,updated_at=CURRENT_TIMESTAMP(3) "
            + "WHERE reservation_type='ORDER_ACT' AND tenant_no=#{tenant} AND source_key=#{source} AND deleted=0 AND status=#{from}")
    int moveOrder(@Param("tenant") String tenant, @Param("source") String source,
                  @Param("from") String from, @Param("to") String to);

    /** 订单没成，这次占用从没成立过：真删，同一张单才能再占 */
    @Delete("DELETE FROM pmt_reservation WHERE reservation_type='ORDER_ACT' AND tenant_no=#{tenant} "
            + "AND source_key=#{source} AND deleted=0 AND status='RESERVED'")
    int discardOrder(@Param("tenant") String tenant, @Param("source") String source);

    @Select("SELECT * FROM pmt_reservation WHERE reservation_type='ORDER_ACT' AND deleted=0 AND status='RESERVED' "
            + "AND deadline<=#{now} ORDER BY deadline,id LIMIT #{limit}")
    java.util.List<PmtActivityReservation> pendingOrder(@Param("now") java.time.LocalDateTime now, @Param("limit") int limit);

    @Update("UPDATE pmt_reservation SET deadline=#{retryAfter},updated_at=CURRENT_TIMESTAMP(3) "
            + "WHERE reservation_type='ORDER_ACT' AND tenant_no=#{tenant} AND source_key=#{source} AND deleted=0 AND status='RESERVED'")
    int deferOrder(@Param("tenant") String tenant, @Param("source") String source,
                   @Param("retryAfter") java.time.LocalDateTime retryAfter);

    /** 次卡一个订单行占的名额；没占过返回空 */
    @Select("SELECT * FROM pmt_reservation WHERE reservation_type='ENT_SALE' AND tenant_no=#{tenant} AND source_key=#{source} "
            + "AND deleted=0")
    PmtActivityReservation findCard(@Param("tenant") String tenant, @Param("source") String source);

    /** @param grant 转给哪一次发放；释放时为空 */
    @Update("UPDATE pmt_reservation SET status=#{to},grant_no=#{grant},version=version+1,updated_at=CURRENT_TIMESTAMP(3) "
            + "WHERE reservation_type='ENT_SALE' AND tenant_no=#{tenant} AND source_key=#{source} AND deleted=0 AND status='RESERVED'")
    int moveCard(@Param("tenant") String tenant, @Param("source") String source, @Param("to") String to,
                 @Param("grant") String grant);

    @Select("SELECT * FROM pmt_reservation WHERE reservation_type='ENT_SALE' AND tenant_no=#{tenant} AND deleted=0 "
            + "AND status='RESERVED' AND deadline<=#{now} ORDER BY deadline,id LIMIT #{limit}")
    java.util.List<PmtActivityReservation> pendingCards(@Param("tenant") String tenant,
            @Param("now") java.time.LocalDateTime now, @Param("limit") int limit);

    @Update("UPDATE pmt_reservation SET deadline=#{retryAfter},updated_at=CURRENT_TIMESTAMP(3) "
            + "WHERE reservation_type='ENT_SALE' AND tenant_no=#{tenant} AND source_key=#{source} AND deleted=0 AND status='RESERVED'")
    int deferCard(@Param("tenant") String tenant, @Param("source") String source,
                  @Param("retryAfter") java.time.LocalDateTime retryAfter);
}
