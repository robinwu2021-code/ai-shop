package ai.neargo.shop.promotion.service.impl;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import org.junit.jupiter.api.Test;

/** 今天该给哪些月日的人发生日券，以及算在哪一年。 */
class AutoCouponBirthdaysTest {

    @Test
    void leapDayBirthdayFallsOnFeb28InCommonYears() {
        assertThat(AutoCouponServiceImpl.birthdays(LocalDate.of(2027, 2, 28))).containsEntry("02-29", 2027);
        assertThat(AutoCouponServiceImpl.birthdays(LocalDate.of(2027, 2, 27))).doesNotContainKey("02-29");
        assertThat(AutoCouponServiceImpl.birthdays(LocalDate.of(2028, 2, 28))).doesNotContainKey("02-29");
        assertThat(AutoCouponServiceImpl.birthdays(LocalDate.of(2028, 2, 29))).containsEntry("02-29", 2028);
    }

    @Test
    void catchUpAcrossNewYearCountsForTheYearOfTheBirthday() {
        assertThat(AutoCouponServiceImpl.birthdays(LocalDate.of(2027, 1, 2))).containsOnlyKeys("01-02", "01-01",
                "12-31", "12-30").containsEntry("01-01", 2027).containsEntry("12-31", 2026);
    }
}
