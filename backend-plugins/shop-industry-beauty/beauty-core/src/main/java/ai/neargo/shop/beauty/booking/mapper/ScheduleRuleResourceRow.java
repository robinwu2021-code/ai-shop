package ai.neargo.shop.beauty.booking.mapper;

import java.time.LocalDate;

/** 一条在用周规则连同它的在用资源；平台侧条件由 RsvPlatformJoin 补上。列序即构造参数序。 */
public record ScheduleRuleResourceRow(String ruleNo, String resourceNo, String ruleStoreNo, String resourceType,
        String resourceStoreNo, String personnelNo, String timezone, int weekdayMask, int startMinute, int endMinute,
        int endDayOffset, LocalDate validFrom, LocalDate validTo) {
}
