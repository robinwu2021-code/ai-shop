package ai.neargo.shop.beauty.dto;

import java.time.LocalDate;

/**
 * 一条请假或停约，字段含义同 {@link CreateScheduleExceptionReq}。
 *
 * @param personnelNo 空表示整店停约
 * @param timezone    日期与时刻所按的时区
 */
public record ScheduleExceptionVO(String exceptionNo, String personnelNo, LocalDate startDate, LocalDate endDate,
        String start, String end, String timezone, String reason) {
}
