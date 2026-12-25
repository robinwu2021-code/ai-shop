package ai.neargo.shop.common.time;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** 一段时刻，左闭右开。空段由调用方先滤掉；这段时间能不能卖、能不能约也由调用方判断 */
public record TimeSpan(Instant from, Instant to) {

    /** 首尾相接或重叠的并成一段，按开始时刻排好 */
    public static List<TimeSpan> union(List<TimeSpan> spans) {
        List<TimeSpan> merged = new ArrayList<>();
        for (TimeSpan next : spans.stream().sorted(Comparator.comparing(TimeSpan::from)).toList()) {
            if (merged.isEmpty() || next.from().isAfter(merged.getLast().to())) {
                merged.add(next);
            } else if (next.to().isAfter(merged.getLast().to())) {
                merged.add(new TimeSpan(merged.removeLast().from(), next.to()));
            }
        }
        return List.copyOf(merged);
    }
}
