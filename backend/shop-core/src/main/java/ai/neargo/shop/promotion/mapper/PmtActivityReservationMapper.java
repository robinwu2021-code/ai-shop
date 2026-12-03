package ai.neargo.shop.promotion.mapper;

import ai.neargo.shop.common.config.MemberMarketingTableMapper;
import ai.neargo.shop.promotion.entity.PmtActivityReservation;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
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
}
