package ai.neargo.shop.beauty.booking.policy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.neargo.shop.beauty.booking.BeautyBooking.Window;
import ai.neargo.shop.beauty.booking.entity.RsvScheduleRule;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.Test;

/** 周规则展开：本地时间换 UTC、同任职相邻合并、跨店重叠拒绝、只输出本店窗口。 */
class ScheduleWindowAssemblerTest {
    private static final Instant FROM = Instant.parse("2026-12-07T00:00:00Z"); // 周一
    private static final Instant TO = Instant.parse("2026-12-08T00:00:00Z");

    @Test
    void expandsLocalRuleToUtcAndMergesAdjacentRulesOfOneAssignment() {
        var windows = ScheduleWindowAssembler.expand(List.of(
                row("W1", "S", 600, 720, "A1"), row("W2", "S", 720, 900, "A1")), FROM, TO);
        // Asia/Shanghai 10:00-15:00 = UTC 02:00-07:00
        assertThat(windows).hasSize(1);
        assertThat(windows.getFirst().startAt()).isEqualTo(Instant.parse("2026-12-07T02:00:00Z"));
        assertThat(windows.getFirst().endAt()).isEqualTo(Instant.parse("2026-12-07T07:00:00Z"));
        assertThat(windows.getFirst().ruleNos()).containsExactly("W1", "W2");
    }

    @Test
    void crossStoreOverlapFailsAndOtherStoresAreNotExposed() {
        assertThatThrownBy(() -> ScheduleWindowAssembler.expand(List.of(
                row("W1", "S", 600, 720, "A1"), row("W2", "T", 700, 800, "A2")), FROM, TO))
                .isInstanceOf(IllegalStateException.class);
        assertThat(ScheduleWindowAssembler.expand(List.of(
                row("W1", "S", 600, 720, "A1"), row("W2", "T", 720, 800, "A2")), FROM, TO))
                .extracting(w -> w.storeNo()).containsExactly("S");
    }

    @Test
    void staffWindowsAreClippedToEmployment() {
        var clipped = new ScheduleRuleFactRow("W1", "R", "S", "S", "Asia/Shanghai", 127, 600, 720, 0,
                LocalDate.parse("2026-01-01"), null, true, "A1", LocalDateTime.parse("2026-12-07T03:00:00"), null);
        assertThat(ScheduleWindowAssembler.expand(List.of(clipped), FROM, TO).getFirst().startAt())
                .isEqualTo(Instant.parse("2026-12-07T03:00:00Z"));
    }

    @Test
    void leaveSplitsOnlyThatPersonsWindowAndClosureSplitsEveryones() {
        var open = List.of(window("R1", "02:00", "07:00"), window("R2", "02:00", "07:00"));
        // Asia/Shanghai 11:00-12:00 = UTC 03:00-04:00
        assertThat(ScheduleWindowAssembler.subtract(open, List.of(exception("R1", "2026-12-07", 660, 720, 0)), FROM,
                TO)).containsExactly(window("R1", "02:00", "03:00"), window("R1", "04:00", "07:00"), open.get(1));
        assertThat(ScheduleWindowAssembler.subtract(open, List.of(exception(null, "2026-12-07", 0, 0, 1),
                exception("R1", "2026-12-07", 660, 720, 0)), FROM, TO)).isEmpty();
        assertThat(ScheduleWindowAssembler.subtract(open, List.of(exception("R1", "2026-12-07", 600, 660, 0),
                exception("R1", "2026-12-07", 840, 900, 0)), FROM, TO).getFirst())
                .isEqualTo(window("R1", "03:00", "06:00"));
        assertThat(ScheduleWindowAssembler.subtract(open, List.of(), FROM, TO)).isEqualTo(open);
    }

    @Test
    void wholeDaysInARowAreOneSpanAndPartsAreOnePerDay() {
        var until = Instant.parse("2026-12-20T00:00:00Z");
        assertThat(ScheduleWindowAssembler.blocked(exception("R1", "2026-12-09", 0, 0, 1), FROM, until))
                .singleElement().satisfies(span -> {
                    assertThat(span.startAt()).isEqualTo(FROM);
                    assertThat(span.endAt()).isEqualTo(Instant.parse("2026-12-09T16:00:00Z"));
                });
        assertThat(ScheduleWindowAssembler.blocked(exception("R1", "2026-12-09", 600, 660, 0), FROM, until))
                .hasSize(3);
    }

    /** 每周规则落在夏令时切换上直接拒绝；请假取较宽的一段，不报错。 */
    @Test
    void leaveOnADaylightSavingChangeTakesTheWiderSpan() {
        var leave = exception("R1", "2026-11-01", 90, 120, 0); // 01:30 这天有两个
        leave.setTimezone("America/New_York");
        leave.setValidFrom(LocalDate.parse("2026-11-01"));
        assertThat(ScheduleWindowAssembler.blocked(leave, Instant.parse("2026-11-01T00:00:00Z"),
                Instant.parse("2026-11-02T00:00:00Z"))).singleElement().satisfies(span -> {
                    assertThat(span.startAt()).isEqualTo(Instant.parse("2026-11-01T05:30:00Z"));
                    assertThat(span.endAt()).isEqualTo(Instant.parse("2026-11-01T07:00:00Z"));
                });
    }

    private static Window window(String resource, String from, String to) {
        return new Window(resource, "S", "A1", Instant.parse("2026-12-07T" + from + ":00Z"),
                Instant.parse("2026-12-07T" + to + ":00Z"), List.of("W1"));
    }

    /** 从周一起到 {@code lastDay} 每天的这一段；资源号为空是整店。 */
    private static RsvScheduleRule exception(String resource, String lastDay, int start, int end, int offset) {
        var rule = new RsvScheduleRule();
        rule.setResourceNo(resource);
        rule.setTimezone("Asia/Shanghai");
        rule.setValidFrom(LocalDate.parse("2026-12-07"));
        rule.setValidTo(LocalDate.parse(lastDay));
        rule.setStartMinute(start);
        rule.setEndMinute(end);
        rule.setEndDayOffset(offset);
        return rule;
    }

    private static ScheduleRuleFactRow row(String rule, String store, int start, int end, String assignment) {
        return new ScheduleRuleFactRow(rule, "R", store, "S", "Asia/Shanghai", 127, start, end, 0,
                LocalDate.parse("2026-01-01"), null, true, assignment, LocalDateTime.parse("2026-01-01T00:00:00"),
                null);
    }
}
