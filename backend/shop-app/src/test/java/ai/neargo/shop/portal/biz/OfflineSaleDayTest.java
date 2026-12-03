package ai.neargo.shop.portal.biz;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;

/** TDD-进销存独立服务与多业态 §2.26 AC-61：线下卖出列表不带日期时，「今天」按市场时区算。 */
class OfflineSaleDayTest {

    /** UTC 12-03 23:30 = 台北 12-04 07:30 */
    private static final Clock LATE_UTC = Clock.fixed(Instant.parse("2026-12-03T23:30:00Z"), ZoneOffset.UTC);

    @Test
    @DisplayName("★★★ 不带日期：按市场时区的今天；时区取不到或不认得用台北")
    void defaultDayFollowsMarketZone() {
        assertThat(BizOfflineSaleController.dayOf(null, "Asia/Taipei", LATE_UTC)).isEqualTo(LocalDate.of(2026, 12, 4));
        assertThat(BizOfflineSaleController.dayOf(null, null, LATE_UTC)).isEqualTo(LocalDate.of(2026, 12, 4));
        assertThat(BizOfflineSaleController.dayOf(null, "Not/AZone", LATE_UTC)).isEqualTo(LocalDate.of(2026, 12, 4));
        assertThat(BizOfflineSaleController.dayOf(null, "Europe/London", LATE_UTC)).isEqualTo(LocalDate.of(2026, 12, 3));
    }

    @Test
    @DisplayName("★★ 带了日期就用带的")
    void explicitDateWins() {
        assertThat(BizOfflineSaleController.dayOf(LocalDate.of(2026, 1, 2), "Asia/Taipei", LATE_UTC))
                .isEqualTo(LocalDate.of(2026, 1, 2));
    }
}
