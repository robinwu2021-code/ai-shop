package ai.neargo.shop.pay.funds;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import org.junit.jupiter.api.Test;

/** 多时区保留按市场切；认不出的市场（含空）按统一业务时区（默认 +08:00），台湾的单不再落到 UTC 的前一天 */
class BizDatesTest {

    /** UTC 12-03 16:30 = 台北 12-04 00:30 = 迪拜 12-03 20:30 */
    private static final Instant LATE_UTC = Instant.parse("2026-12-03T16:30:00Z");

    @Test
    void knownMarketsKeepTheirOwnZone() {
        assertThat(BizDates.of("TW", LATE_UTC)).isEqualTo(LocalDate.of(2026, 12, 4));
        assertThat(BizDates.of("CN", LATE_UTC)).isEqualTo(LocalDate.of(2026, 12, 4));
        assertThat(BizDates.of("AE", LATE_UTC)).isEqualTo(LocalDate.of(2026, 12, 3));
    }

    @Test
    void unknownOrMissingMarketFollowsTheBusinessZoneNotUtc() {
        assertThat(BizDates.of(null, LATE_UTC)).isEqualTo(LocalDate.of(2026, 12, 4));
        assertThat(BizDates.of("XX", LATE_UTC)).isEqualTo(LocalDate.of(2026, 12, 4));
        assertThat(BizDates.startUtc(null, LocalDate.of(2026, 12, 4))).isEqualTo(LocalDateTime.of(2026, 12, 3, 16, 0));
    }
}
