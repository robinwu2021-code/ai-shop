package ai.neargo.shop.beauty.booking.policy;

import java.time.LocalDate;
import java.time.LocalDateTime;

/** 一条规则 × 一条任职；保留多重性与门店身份，跨店冲突才看得见。 */
public record ScheduleRuleFactRow(String ruleNo, String resourceNo, String storeNo, String requestedStoreNo,
        String timezone, int weekdayMask, int startMinute, int endMinute, int endDayOffset,
        LocalDate validFrom, LocalDate validTo, boolean staff, String assignmentNo,
        LocalDateTime employmentFrom, LocalDateTime employmentTo) {
}
