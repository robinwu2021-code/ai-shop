package ai.neargo.shop.food.dto;

import java.time.LocalDate;
import java.util.List;

/** 公休与特殊日期：从今天（营业日）起，按日期排。没列出来的日子照平常营业。 */
public record ServiceCalendarDaysVO(LocalDate today, List<Day> days) {
    /** {@code mode} 是 CLOSED（公休，没有时段）或 OPEN（只在 {@code intervals} 里营业）。 */
    public record Day(LocalDate localDate, String mode, List<String> intervals, long version) { }
}
