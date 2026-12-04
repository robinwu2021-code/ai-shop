package ai.neargo.shop.scenario;

import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Native beauty ITs: seed one bookable technician directly in the industry database.
 *
 * <p>Since B5 the platform no longer maintains booking resources, schedules or skills (TDD Q5/G5); the industry
 * tables are the only source, so the fixture writes them the way the 81 config copy does.
 */
final class NativeBeautyStaff {
    private NativeBeautyStaff() {}

    /** STAFF resource for {@code personnelNo}, all-day weekly schedule in {@code store}, verified skill; returns resourceNo. */
    static String seed(DataSource industry, String entity, String store, String personnelNo, String goods, String sku) {
        var sql = new JdbcTemplate(industry);
        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        String resource = "RS" + suffix;
        sql.update("INSERT INTO rsv_resource (tenant_no,entity_no,resource_no,store_no,resource_type,personnel_no,"
                + "name,capacity,status) VALUES ('MAIN',?,?,NULL,'STAFF',?,'execution technician',1,'ACTIVE')",
                entity, resource, personnelNo);
        sql.update("INSERT INTO rsv_schedule_rule (tenant_no,entity_no,rule_no,rule_type,resource_no,store_no,"
                + "timezone,weekday_mask,start_minute,end_minute,end_day_offset,valid_from,status) VALUES "
                + "('MAIN',?,?,'WEEKLY',?,?,'UTC',127,0,0,1,'2020-01-01','ACTIVE')",
                entity, "RW" + suffix, resource, store);
        sql.update("INSERT INTO rsv_personnel_skill (tenant_no,entity_no,skill_no,personnel_no,store_no,goods_no,"
                + "sku_no,valid_from,status) VALUES ('MAIN',?,?,?,?,?,?,'2020-01-01 00:00:00','VERIFIED')",
                entity, "RK" + suffix, personnelNo, store, goods, sku);
        return resource;
    }

    static long appointmentVersion(DataSource industry, String appointmentNo) {
        return new JdbcTemplate(industry).queryForObject(
                "SELECT version FROM bty_appointment WHERE appointment_no=?", Long.class, appointmentNo);
    }
}
