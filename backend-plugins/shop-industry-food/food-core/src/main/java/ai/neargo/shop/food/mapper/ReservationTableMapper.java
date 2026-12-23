package ai.neargo.shop.food.mapper;

import ai.neargo.shop.common.config.IndustryTableMapper;
import ai.neargo.shop.food.entity.FnbReservationTable;
import java.time.LocalDateTime;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Select;

/** Queries must run after the existing area/table lock, shared by every occupancy writer. */
public interface ReservationTableMapper extends IndustryTableMapper<FnbReservationTable> {
    @Delete("DELETE FROM fnb_reservation_table WHERE tenant_no='MAIN' AND entity_no=#{entity} "
            + "AND store_no=#{store} AND reservation_no=#{reservation}")
    int clear(@Param("entity") String entity,@Param("store") String store,@Param("reservation") String reservation);

    @Select("SELECT COUNT(*) FROM fnb_reservation_table t JOIN fnb_reservation r "
            + "ON r.tenant_no=t.tenant_no AND r.entity_no=t.entity_no AND r.store_no=t.store_no "
            + "AND r.reservation_no=t.reservation_no WHERE t.tenant_no='MAIN' AND t.entity_no=#{entity} "
            + "AND t.store_no=#{store} AND t.table_no=#{table} AND t.deleted=0 AND r.deleted=0 "
            + "AND r.status IN ('HELD','CONFIRMED') AND r.start_at < #{end} AND r.end_at > #{start} "
            + "AND (#{except} IS NULL OR r.reservation_no <> #{except})")
    long overlaps(@Param("entity") String entity,@Param("store") String store,@Param("table") String table,
            @Param("start") LocalDateTime start,@Param("end") LocalDateTime end,@Param("except") String except);

    @Select("SELECT COUNT(*) FROM fnb_reservation_table t JOIN fnb_reservation r "
            + "ON r.tenant_no=t.tenant_no AND r.entity_no=t.entity_no AND r.store_no=t.store_no "
            + "AND r.reservation_no=t.reservation_no WHERE t.tenant_no='MAIN' AND t.entity_no=#{entity} "
            + "AND t.store_no=#{store} AND t.table_no=#{table} AND t.deleted=0 AND r.deleted=0 "
            + "AND r.status IN ('HELD','CONFIRMED') AND r.end_at > #{now}")
    long pending(@Param("entity") String entity,@Param("store") String store,@Param("table") String table,
            @Param("now") LocalDateTime now);

    /** 这段时间里桌上还没到店的预约，最早一笔几点开始（UTC）；没有回空 */
    @Select("SELECT MIN(r.start_at) FROM fnb_reservation_table t JOIN fnb_reservation r "
            + "ON r.tenant_no=t.tenant_no AND r.entity_no=t.entity_no AND r.store_no=t.store_no "
            + "AND r.reservation_no=t.reservation_no WHERE t.tenant_no='MAIN' AND t.entity_no=#{entity} "
            + "AND t.store_no=#{store} AND t.table_no=#{table} AND t.deleted=0 AND r.deleted=0 "
            + "AND r.status IN ('HELD','CONFIRMED') AND r.start_at < #{end} AND r.end_at > #{start}")
    LocalDateTime nearest(@Param("entity") String entity,@Param("store") String store,@Param("table") String table,
            @Param("start") LocalDateTime start,@Param("end") LocalDateTime end);

    /** 门店时区与能力清单：预约前留桌多久、给店员看几点 */
    @Select("SELECT timezone,capabilities FROM ind_store_policy WHERE entity_no=#{entity} AND store_no=#{store} "
            + "AND industry_code='FNB' AND deleted=0 LIMIT 1")
    StoreRow store(@Param("entity") String entity,@Param("store") String store);

    record StoreRow(String timezone,String capabilities) { }
}
