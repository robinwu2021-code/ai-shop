package ai.neargo.shop.beauty.dto;

import com.fasterxml.jackson.annotation.JsonIgnore;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.time.LocalDate;

/**
 * 给一位技师设请假，或给整店设停约（TDD-美业请假与停用技师）。日期与时刻都按门店当地；首末日之间每天的
 * {@code start}～{@code end} 不接新的约，写法与每周班表相同：{@code end} 不晚于 {@code start} 表示到次日，都是
 * {@code 00:00} 表示全天。
 *
 * @param personnelNo 不给表示整店停约
 * @param reason      只给店里看
 */
public record CreateScheduleExceptionReq(@Size(min = 1, max = 32) String personnelNo, @NotNull LocalDate startDate,
        @NotNull LocalDate endDate, @NotNull @Pattern(regexp = UpdateWeeklyScheduleReq.TIME) String start,
        @NotNull @Pattern(regexp = UpdateWeeklyScheduleReq.TIME) String end,
        @NotBlank @Size(max = 100) String reason) {
    /** 首末日最多跨这么多天。 */
    private static final int MAX_DAYS = 366;

    @JsonIgnore
    @AssertTrue
    public boolean isDateRange() {
        return dateRange(startDate, endDate);
    }

    /** 首日不晚于末日，且不超过上限；缺一个的交给必填校验。 */
    static boolean dateRange(LocalDate startDate, LocalDate endDate) {
        return startDate == null || endDate == null
                || !endDate.isBefore(startDate) && endDate.isBefore(startDate.plusDays(MAX_DAYS));
    }
}
