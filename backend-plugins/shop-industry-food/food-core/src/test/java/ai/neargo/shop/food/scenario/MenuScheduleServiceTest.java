package ai.neargo.shop.food.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.food.dto.ExceptionInput;
import ai.neargo.shop.food.dto.ReplaceMenuScheduleReq;
import ai.neargo.shop.food.dto.WeekScheduleInput;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;

class MenuScheduleServiceTest {
    static ReplaceMenuScheduleReq req(long version) {
        return new ReplaceMenuScheduleReq("SCHEDULE", version,
                List.of(new WeekScheduleInput(1, "22:00", "02:00", 1)),
                List.of(new ExceptionInput("2026-10-19", "CLOSED", null, null, 0)), "2026-10-01", "2026-10-31");
    }
    @Test void replaceReadAndClearWorkingRulesKeepOldPublicationAndAllCounters() {
        new MenuServiceTest().run(m -> {
            var s = m.service(); var sql = m.fixture().sql();
            var id = s.createMenu("E", "A", "actor", MenuServiceTest.input("夜宵"), "create").configNo();
            sql.update("UPDATE prd_store_catalog SET published_at=CURRENT_TIMESTAMP");
            var result = s.replaceSchedule("E", "A", id, "actor", req(0), "schedule");
            assertThat(result.menu().version()).isEqualTo(1); assertThat(result.menu().configVersion()).isEqualTo(1);
            assertThat(result.menu().status()).isEqualTo("DRAFT");
            assertThat(s.getMenu("E", "A", id).schedule()).isEqualTo(result.schedule());
            assertThat(sql.queryForObject("SELECT end_day_offset FROM prd_catalog_schedule WHERE schedule_type='WEEKLY'", Integer.class)).isEqualTo(1);
            var clear = new ReplaceMenuScheduleReq("SCHEDULE", 1L, List.of(), List.of(), null, null);
            var empty = s.replaceSchedule("E", "A", id, "actor", clear, "clear");
            assertThat(empty.schedule().weekSchedules()).isEmpty(); assertThat(empty.schedule().validFrom()).isNull();
            assertThat(sql.queryForObject("SELECT COUNT(*) FROM prd_catalog_schedule", Integer.class)).isZero();
            assertThat(sql.queryForObject("SELECT valid_from FROM prd_store_catalog", LocalDate.class)).isNull();
        });
    }
    @Test void completedReceiptSurvivesLaterEditsAndTimezoneChangesButNewWritesUseCas() {
        new MenuServiceTest().run(m -> {
            var s = m.service(); var sql = m.fixture().sql();
            var id = s.createMenu("E", "A", "actor", MenuServiceTest.input("早餐"), "create").configNo();
            var result = s.replaceSchedule("E", "A", id, "actor", req(0), "schedule");
            sql.update("UPDATE ind_store_policy SET timezone='Asia/Tokyo'");
            assertThat(s.replaceSchedule("E", "A", id, "actor", req(0), "schedule")).isEqualTo(result);
            MenuServiceTest.code(() -> s.replaceSchedule("E", "A", id, "actor", req(1), "new"), ErrorCode.CONFLICT);
            sql.update("UPDATE ind_store_policy SET timezone='Asia/Shanghai'");
            MenuServiceTest.code(() -> s.replaceSchedule("E", "A", id, "actor", req(0), "stale"), ErrorCode.CONFLICT);
            s.replaceSchedule("E", "A", id, "actor", req(1), "next");
            assertThat(s.replaceSchedule("E", "A", id, "actor", req(0), "schedule")).isEqualTo(result);
        });
    }
    @Test void outboxFailureRestoresAllOldRowsDatesCountersAndKeyIsRetryable() {
        new MenuServiceTest().run(m -> {
            var s = m.service();
            var id = s.createMenu("E", "A", "actor", MenuServiceTest.input("早餐"), "create").configNo();
            var first = s.replaceSchedule("E", "A", id, "actor", req(0), "first");
            var clear = new ReplaceMenuScheduleReq("SCHEDULE", 1L, List.of(), List.of(), null, null);
            m.fail().set(true);
            assertThatThrownBy(() -> s.replaceSchedule("E", "A", id, "actor", clear, "clear"))
                    .isInstanceOf(IllegalStateException.class);
            assertThat(s.getMenu("E", "A", id).schedule()).isEqualTo(first.schedule());
            assertThat(s.getMenu("E", "A", id).config().version()).isEqualTo(1);
            m.fail().set(false);
            assertThat(s.replaceSchedule("E", "A", id, "actor", clear, "clear").menu().version()).isEqualTo(2);
        });
    }
    @Test void foreignStoreNeverMutateAnything() {
        new MenuServiceTest().run(m -> {
            var s = m.service();
            var id = s.createMenu("E", "A", "actor", MenuServiceTest.input("早餐"), "create").configNo();
            MenuServiceTest.code(() -> s.replaceSchedule("E", "B", id, "actor", req(0), "foreign"),
                    ErrorCode.NOT_FOUND);
            assertThat(m.fixture().sql().queryForObject("SELECT COUNT(*) FROM prd_catalog_schedule", Integer.class))
                    .isZero();
        });
    }
}
