package ai.neargo.shop.beauty.dto;

import com.fasterxml.jackson.annotation.JsonIgnore;

import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.util.List;

/** 整组覆盖每周班表：{@code personnelNo} 与 {@code resourceNo} 只给一个；时间按门店当地，五分钟一格。 */
public record UpdateWeeklyScheduleReq(@Size(min = 1, max = 32) String personnelNo,
        @Size(min = 1, max = 32) String resourceNo, @Min(0) long expectedRevision,
        @NotNull @Size(max = 21) List<@NotNull @Valid Rule> rules) {
    /** 五分钟一格的 24 小时制时刻。 */
    public static final String TIME = "([01]\\d|2[0-3]):[0-5][05]";

    @JsonIgnore
    @AssertTrue
    public boolean isOneTarget() {
        return (personnelNo == null) != (resourceNo == null);
    }

    /** {@code end} 不晚于 {@code start} 表示到次日；都是 {@code 00:00} 表示全天。 */
    public record Rule(@NotEmpty @Size(max = 7) List<@NotNull @Min(1) @Max(7) Integer> weekdays,
            @NotNull @Pattern(regexp = TIME) String start, @NotNull @Pattern(regexp = TIME) String end) {}
}
