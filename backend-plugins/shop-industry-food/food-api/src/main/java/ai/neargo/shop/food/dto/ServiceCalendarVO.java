package ai.neargo.shop.food.dto;

import java.time.LocalDate;
import java.util.List;

/** 公休与特殊日期页：{@code openHours} 是门店平常的营业时间，门店还没上架目录或没填时为空。 */
public record ServiceCalendarVO(String openHours, LocalDate today, List<ServiceCalendarDaysVO.Day> days) { }
