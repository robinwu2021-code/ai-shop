package ai.neargo.shop.beauty.dto;

import java.util.List;

/**
 * 一位技师或一个房间在本店的每周班表。还没有资源行的技师 {@code resourceNo} 为空、{@code revision} 为 0。
 *
 * @param timezone 门店所在市场的时区，保存时按它解释
 */
public record WeeklyScheduleVO(String resourceNo, String personnelNo, long revision, String timezone,
        List<Rule> rules) {
    public WeeklyScheduleVO {
        rules = List.copyOf(rules);
    }

    /** {@code weekdays} 1 = 周一 … 7 = 周日；{@code end} 不晚于 {@code start} 表示到次日。{@code timezone} 是这条规则存的时区。 */
    public record Rule(List<Integer> weekdays, String start, String end, String timezone) {
        public Rule {
            weekdays = List.copyOf(weekdays);
        }
    }
}
