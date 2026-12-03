package ai.neargo.inventory.domain.support;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** TDD-进销存独立服务与多业态 §2.26 AC-61 / TDD-统一业务时区 §2.3：服务端按 shop.business-zone 算业务日。 */
class InvBusinessDayTest {

    /** UTC 12-03 23:30 = +08:00 的 12-04 07:30 */
    private static final Clock LATE_UTC = Clock.fixed(Instant.parse("2026-12-03T23:30:00Z"), ZoneOffset.UTC);

    @Test
    @DisplayName("★★★ 今天按业务时区；按日查询是该业务日的半开区间（换到库的时区，生产即 UTC）")
    void todayAndRange() {
        var days = new InvBusinessDay(InvBusinessDay.parse("+08:00"), LATE_UTC, ZoneOffset.UTC);
        assertThat(days.today()).isEqualTo(LocalDate.of(2026, 12, 4));
        assertThat(days.start(LocalDate.of(2026, 12, 4))).isEqualTo(LocalDateTime.of(2026, 12, 3, 16, 0));
        assertThat(days.end(LocalDate.of(2026, 12, 4))).isEqualTo(LocalDateTime.of(2026, 12, 4, 16, 0));
        // 库按 +04:00 写（非 UTC 的测试 JVM）：区间跟着换，仍是同一段时刻
        assertThat(new InvBusinessDay(ZoneOffset.ofHours(8), LATE_UTC, ZoneOffset.ofHours(4)).start(LocalDate.of(2026, 12, 4)))
                .isEqualTo(LocalDateTime.of(2026, 12, 3, 20, 0));
        assertThat(new InvBusinessDay(InvBusinessDay.parse("Z"), LATE_UTC, ZoneOffset.UTC).today()).isEqualTo(LocalDate.of(2026, 12, 3));
    }

    @Test
    @DisplayName("★★ 只认固定偏移：UTC+8 / GMT+05:30 可以，地区名启动即拒")
    void onlyFixedOffsets() {
        assertThat(InvBusinessDay.parse("UTC+8")).isEqualTo(ZoneOffset.ofHours(8));
        assertThat(InvBusinessDay.parse("GMT+05:30")).isEqualTo(ZoneOffset.ofHoursMinutes(5, 30));
        assertThatThrownBy(() -> InvBusinessDay.parse("Asia/Taipei")).isInstanceOf(IllegalArgumentException.class);
    }
}
