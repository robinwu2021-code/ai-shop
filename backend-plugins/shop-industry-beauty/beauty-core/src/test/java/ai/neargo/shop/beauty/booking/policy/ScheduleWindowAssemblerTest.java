package ai.neargo.shop.beauty.booking.policy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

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

    private static ScheduleRuleFactRow row(String rule, String store, int start, int end, String assignment) {
        return new ScheduleRuleFactRow(rule, "R", store, "S", "Asia/Shanghai", 127, start, end, 0,
                LocalDate.parse("2026-01-01"), null, true, assignment, LocalDateTime.parse("2026-01-01T00:00:00"),
                null);
    }
}
