package ai.neargo.shop.merchant.booking.impl;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.merchant.booking.entity.MchPersonnelSkill;
import ai.neargo.shop.merchant.booking.entity.MchResource;
import ai.neargo.shop.merchant.booking.entity.MchScheduleRule;
import java.time.LocalDate;
import java.time.LocalDateTime;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import static org.junit.jupiter.api.Assertions.*;

class RsvResourceCreateStoreTest {
    @Test
    void resourceAndReceiptCommitAndRollbackTogether() {
        var ds = new DriverManagerDataSource("jdbc:h2:mem:rsv_resource_create;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
        var jdbc = new JdbcTemplate(ds);
        jdbc.execute("CREATE SCHEMA trade_fixture");
        jdbc.execute("""
                CREATE TABLE trade_fixture.rsv_resource (
                    tenant_no VARCHAR(32), entity_no VARCHAR(32), resource_no VARCHAR(32) PRIMARY KEY,
                    store_no VARCHAR(32), resource_type VARCHAR(24), personnel_no VARCHAR(32), name VARCHAR(64), capacity INT,
                    status VARCHAR(10), version BIGINT, deleted INT, created_by VARCHAR(64), updated_by VARCHAR(64),
                    open_occupation_no VARCHAR(32)
                )
                """);
        jdbc.execute("CREATE TABLE receipt_fixture (receipt VARCHAR(32) PRIMARY KEY)");
        jdbc.execute("""
                CREATE TABLE trade_fixture.rsv_personnel_skill (tenant_no VARCHAR, entity_no VARCHAR,
                    skill_no VARCHAR, personnel_no VARCHAR, store_no VARCHAR, goods_no VARCHAR, sku_no VARCHAR,
                    level_code VARCHAR, valid_from TIMESTAMP, valid_to TIMESTAMP, status VARCHAR,
                    verified_by VARCHAR, deleted INT, version BIGINT, created_by VARCHAR, updated_by VARCHAR)
                """);
        var store = new RsvResourceCreateStore(ds, new DataSourceTransactionManager(ds), "trade_fixture", null);
        var row = new MchResource();
        row.setTenantNo("MAIN");
        row.setEntityNo("E");
        row.setStoreNo("S");
        row.setResourceNo("R");
        row.setResourceType("ROOM");
        row.setName("QA room");
        row.setStatus("ACTIVE");
        row.setCapacity(1);
        row.setVersion(1L);
        row.setCreatedBy("operator");
        row.setUpdatedBy("operator");

        assertThrows(IllegalStateException.class, () -> store.write(() -> {
            jdbc.update("INSERT INTO receipt_fixture VALUES ('key')");
            assertEquals(1, store.insert(row));
            throw new IllegalStateException("failed after resource insert");
        }));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM trade_fixture.rsv_resource", Integer.class));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM receipt_fixture", Integer.class));

        store.write(() -> {
            jdbc.update("INSERT INTO receipt_fixture VALUES ('key')");
            return store.insert(row);
        });
        assertEquals("QA room", jdbc.queryForObject("SELECT name FROM trade_fixture.rsv_resource WHERE store_no='S'", String.class));
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM receipt_fixture", Integer.class));

        row.setResourceNo("STAFF-R");
        row.setResourceType("STAFF");
        row.setStoreNo(null);
        row.setPersonnelNo("P");
        var skill = new MchPersonnelSkill();
        skill.setEntityNo("E");
        skill.setSkillNo("K");
        skill.setPersonnelNo("P");
        skill.setStoreNo("S");
        skill.setGoodsNo("G");
        skill.setSkuNo("SKU");
        skill.setStatus("VERIFIED");
        skill.setVerifiedBy("operator");
        skill.setValidFrom(LocalDateTime.of(2026, 11, 30, 0, 0));
        assertThrows(IllegalStateException.class, () -> store.write(() -> {
            jdbc.update("INSERT INTO receipt_fixture VALUES ('staff-key')");
            assertEquals(1, store.insert(row));
            assertEquals(1, store.insertSkill(skill));
            assertEquals("STAFF-R", store.lockStaff("E", "P").getResourceNo());
            assertEquals("SKU", store.currentSkills("E", "S", "P").getFirst().getSkuNo());
            assertTrue(store.currentSkills("E", "other-store", "P").isEmpty());
            throw new IllegalStateException("failed after staff assignment");
        }));
        assertEquals(0, jdbc.queryForObject(
                "SELECT COUNT(*) FROM trade_fixture.rsv_resource WHERE personnel_no='P'", Integer.class));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM trade_fixture.rsv_personnel_skill", Integer.class));
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM receipt_fixture", Integer.class));
    }

    @Test
    void roomMaintenanceIsScopedAndKeepsReservationsFenced() {
        var ds = new DriverManagerDataSource(
                "jdbc:h2:mem:rsv_room_edit;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
        var jdbc = new JdbcTemplate(ds);
        jdbc.execute("CREATE SCHEMA trade_fixture");
        jdbc.execute("""
                CREATE TABLE trade_fixture.rsv_resource (
                    tenant_no VARCHAR, entity_no VARCHAR, resource_no VARCHAR, store_no VARCHAR,
                    resource_type VARCHAR, personnel_no VARCHAR, name VARCHAR, capacity INT,
                    status VARCHAR, version BIGINT, deleted INT, open_occupation_no VARCHAR,
                    created_by VARCHAR, updated_by VARCHAR, updated_at TIMESTAMP
                )
                """);
        jdbc.execute("""
                INSERT INTO trade_fixture.rsv_resource
                VALUES ('MAIN','E','R','S','ROOM',NULL,'QA room',1,'ACTIVE',1,0,NULL,NULL,NULL,NULL)
                """);
        jdbc.execute("""
                CREATE TABLE trade_fixture.rsv_booking_unit (tenant_no VARCHAR, entity_no VARCHAR,
                    resource_no VARCHAR, status VARCHAR, released_at TIMESTAMP, deleted INT)
                """);
        jdbc.execute("""
                CREATE TABLE trade_fixture.rsv_booking_segment (tenant_no VARCHAR, entity_no VARCHAR,
                    resource_no VARCHAR, actual_end_at TIMESTAMP, cleaning_from TIMESTAMP,
                    cleaning_completed_at TIMESTAMP, deleted INT)
                """);
        jdbc.execute("""
                CREATE TABLE trade_fixture.rsv_resource_bucket (tenant_no VARCHAR, entity_no VARCHAR,
                    resource_no VARCHAR, held_qty INT, confirmed_qty INT, occupied_qty INT, cleaning_qty INT, deleted INT)
                """);
        jdbc.execute("""
                CREATE TABLE trade_fixture.ord_appointment_command
                    (tenant_no VARCHAR, entity_no VARCHAR, status VARCHAR, deleted INT)
                """);
        var store = new RsvResourceCreateStore(ds, new DataSourceTransactionManager(ds), "trade_fixture", null);
        store.write(() -> {
            assertNull(store.lockPhysical("E", "other-store", "R"));
            var row = store.lockPhysical("E", "S", "R");
            assertEquals(1, row.getCapacity());
            store.requireNoWork(row, true);
            assertEquals(1, store.updatePhysical(row, 1, "QA room", 2, "ACTIVE", "operator"));
            assertEquals(0, store.updatePhysical(row, 1, "QA room", 3, "ACTIVE", "operator"));
            jdbc.update("INSERT INTO trade_fixture.rsv_booking_unit VALUES ('MAIN','E','R','CONFIRMED',NULL,0)");
            assertThrows(BizException.class, () -> store.requireNoWork(row, false));
            jdbc.update("DELETE FROM trade_fixture.rsv_booking_unit");
            jdbc.update("INSERT INTO trade_fixture.ord_appointment_command VALUES ('MAIN','E','PERMITTED',0)");
            assertThrows(BizException.class, () -> store.requireNoWork(row, false));
            return null;
        });
        assertEquals(2, jdbc.queryForObject("SELECT capacity FROM trade_fixture.rsv_resource", Integer.class));
    }

    @Test
    void scheduleEditIgnoresEndedBookingsButStillSeesFutureOnesAndActualUse() {
        var ds = new DriverManagerDataSource(
                "jdbc:h2:mem:rsv_schedule_work;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
        var jdbc = new JdbcTemplate(ds);
        jdbc.execute("CREATE SCHEMA trade_fixture");
        jdbc.execute("""
                CREATE TABLE trade_fixture.rsv_booking_unit (tenant_no VARCHAR, entity_no VARCHAR, store_no VARCHAR,
                    resource_no VARCHAR, hold_no VARCHAR, start_at TIMESTAMP, end_at TIMESTAMP, status VARCHAR,
                    released_at TIMESTAMP, deleted INT)
                """);
        jdbc.execute("""
                CREATE TABLE trade_fixture.rsv_booking_segment (tenant_no VARCHAR, entity_no VARCHAR,
                    resource_no VARCHAR, actual_end_at TIMESTAMP, cleaning_from TIMESTAMP,
                    cleaning_completed_at TIMESTAMP, deleted INT)
                """);
        jdbc.execute("""
                CREATE TABLE trade_fixture.rsv_resource_bucket (tenant_no VARCHAR, entity_no VARCHAR,
                    resource_no VARCHAR, end_at TIMESTAMP, held_qty INT, confirmed_qty INT, occupied_qty INT,
                    cleaning_qty INT, deleted INT)
                """);
        jdbc.execute("""
                CREATE TABLE trade_fixture.ord_appointment_command
                    (tenant_no VARCHAR, entity_no VARCHAR, status VARCHAR, deleted INT)
                """);
        var now = LocalDateTime.of(2026, 12, 3, 8, 0);
        var past = now.minusDays(3);
        var future = now.plusDays(1);
        // 11-30 遗留：从未释放的 CONFIRMED 单元及其确认计数 —— 已结束，不再拦改班
        jdbc.update("INSERT INTO trade_fixture.rsv_booking_unit VALUES ('MAIN','E','S','R','H-OLD',?,?,'CONFIRMED',NULL,0)",
                past, past.plusMinutes(5));
        jdbc.update("INSERT INTO trade_fixture.rsv_resource_bucket VALUES ('MAIN','E','R',?,0,1,0,0,0)",
                past.plusMinutes(5));
        jdbc.update("INSERT INTO trade_fixture.rsv_booking_unit VALUES ('MAIN','E','S','R','H-GONE',?,?,'RELEASED',?,0)",
                future, future.plusMinutes(5), now);
        jdbc.update("INSERT INTO trade_fixture.rsv_booking_unit VALUES ('MAIN','E','OTHER','R','H-ELSE',?,?,'CONFIRMED',NULL,0)",
                future, future.plusMinutes(5));
        var store = new RsvResourceCreateStore(ds, new DataSourceTransactionManager(ds), "trade_fixture", null);
        var row = new MchResource();
        row.setEntityNo("E");
        row.setResourceNo("R");
        store.write(() -> {
            store.requireNoScheduleWork(row, now);
            assertTrue(store.futureBookingUnits(row, "S", now).isEmpty());
            jdbc.update("INSERT INTO trade_fixture.rsv_booking_unit VALUES ('MAIN','E','S','R','H-NEW',?,?,'CONFIRMED',NULL,0)",
                    future, future.plusMinutes(5));
            jdbc.update("INSERT INTO trade_fixture.rsv_resource_bucket VALUES ('MAIN','E','R',?,0,1,0,0,0)",
                    future.plusMinutes(5));
            store.requireNoScheduleWork(row, now);
            var units = store.futureBookingUnits(row, "S", now);
            assertEquals(1, units.size());
            assertEquals("H-NEW", units.getFirst().holdNo());
            assertEquals(future, units.getFirst().startAt());
            // 实际在用仍拦
            jdbc.update("INSERT INTO trade_fixture.rsv_resource_bucket VALUES ('MAIN','E','R',?,0,0,1,0,0)",
                    future.plusMinutes(5));
            assertThrows(BizException.class, () -> store.requireNoScheduleWork(row, now));
            jdbc.update("DELETE FROM trade_fixture.rsv_resource_bucket WHERE occupied_qty<>0");
            jdbc.update("INSERT INTO trade_fixture.rsv_booking_segment VALUES ('MAIN','E','R',NULL,NULL,NULL,0)");
            assertThrows(BizException.class, () -> store.requireNoScheduleWork(row, now));
            jdbc.update("DELETE FROM trade_fixture.rsv_booking_segment");
            jdbc.update("INSERT INTO trade_fixture.ord_appointment_command VALUES ('MAIN','E','SENT',0)");
            assertThrows(BizException.class, () -> store.requireNoScheduleWork(row, now));
            return null;
        });
    }

    @Test
    void weeklyRuleAndResourceRevisionRollBackTogether() {
        var ds = new DriverManagerDataSource(
                "jdbc:h2:mem:rsv_week_write;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
        var jdbc = new JdbcTemplate(ds);
        jdbc.execute("CREATE SCHEMA trade_fixture");
        jdbc.execute("""
                CREATE TABLE trade_fixture.rsv_resource (tenant_no VARCHAR, entity_no VARCHAR,
                    resource_no VARCHAR, version BIGINT, updated_by VARCHAR, updated_at TIMESTAMP, deleted INT)
                """);
        jdbc.execute("INSERT INTO trade_fixture.rsv_resource VALUES ('MAIN','E','R',1,NULL,NULL,0)");
        jdbc.execute("""
                CREATE TABLE trade_fixture.rsv_schedule_rule
                    (tenant_no VARCHAR,entity_no VARCHAR,store_no VARCHAR,resource_no VARCHAR,rule_no VARCHAR,
                     rule_type VARCHAR,timezone VARCHAR,weekday_mask INT,start_minute INT,end_minute INT,
                     end_day_offset INT,valid_from DATE,valid_to DATE,local_date DATE,status VARCHAR,reason VARCHAR,
                     deleted INT,version BIGINT,created_by VARCHAR,updated_by VARCHAR,updated_at TIMESTAMP)
                """);
        var row = new MchScheduleRule();
        row.setEntityNo("E");
        row.setStoreNo("S");
        row.setResourceNo("R");
        row.setRuleNo("W");
        row.setTimezone("Asia/Taipei");
        row.setWeekdayMask(2);
        row.setStartMinute(600);
        row.setEndMinute(900);
        row.setEndDayOffset(0);
        row.setValidFrom(LocalDate.of(2026, 11, 30));
        row.setValidTo(LocalDate.of(2026, 12, 31));
        row.setCreatedBy("operator");
        row.setUpdatedBy("operator");
        var store = new RsvResourceCreateStore(ds, new DataSourceTransactionManager(ds), "trade_fixture", null);
        assertThrows(IllegalStateException.class, () -> store.write(() -> {
            assertEquals(1, store.insertWeeklyRule(row, "QA"));
            assertEquals(0, store.retireWeeklyRule("E", "other", "R", "W", "QA", "operator"));
            assertEquals(1, store.retireWeeklyRule("E", "S", "R", "W", "QA", "operator"));
            assertEquals(1, store.advanceRevision("E", "R", 1, "operator"));
            assertEquals(0, store.advanceRevision("E", "R", 1, "operator"));
            throw new IllegalStateException("failed after rule change");
        }));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM trade_fixture.rsv_schedule_rule", Integer.class));
        assertEquals(1, jdbc.queryForObject("SELECT version FROM trade_fixture.rsv_resource", Long.class));
    }
}
