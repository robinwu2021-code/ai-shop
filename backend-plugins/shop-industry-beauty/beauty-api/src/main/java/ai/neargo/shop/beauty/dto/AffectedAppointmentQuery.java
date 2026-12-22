package ai.neargo.shop.beauty.dto;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import org.springframework.format.annotation.DateTimeFormat;

import java.time.LocalDate;
import java.util.Objects;
import java.util.stream.Stream;

/**
 * 查哪些预约受影响。日期与时刻四个一起给：这一段里的（保存请假、停约之前看）；只给 {@code personnelNo}：他在本店今后所有的
 * （停用之前看）；都不给：现在就受影响、还没处理的。
 */
public record AffectedAppointmentQuery(@Size(min = 1, max = 32) String personnelNo,
        @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate startDate,
        @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate endDate,
        @Pattern(regexp = UpdateWeeklyScheduleReq.TIME) String start,
        @Pattern(regexp = UpdateWeeklyScheduleReq.TIME) String end) {

    @AssertTrue
    public boolean isPeriodComplete() {
        long given = Stream.of(startDate, endDate, start, end).filter(Objects::nonNull).count();
        return (given == 0 || given == 4) && CreateScheduleExceptionReq.dateRange(startDate, endDate);
    }
}
