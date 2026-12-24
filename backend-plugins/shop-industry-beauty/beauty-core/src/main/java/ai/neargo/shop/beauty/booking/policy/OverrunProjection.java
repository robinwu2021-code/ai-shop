package ai.neargo.shop.beauty.booking.policy;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/**
 * 正在做的服务压到了谁（TDD-美业全店排程与超时）：只算，不读表。受影响的预约与延长前的读口共用。
 *
 * <p>只看直接压到的，不推后面的连锁：前一位还没定时，推出来的都不准。
 */
public final class OverrunProjection {
    private OverrunProjection() {
    }

    /** 一位客人在一个资源上占着的一段；{@code visit} 是预约编号，同一位客人的几项之间不算压到。 */
    public record Use(String visit, String resourceNo, int quantity, Instant from, Instant to) {
        private boolean covers(Instant at) {
            return !from.isAfter(at) && to.isAfter(at);
        }
    }

    /**
     * {@code running} 里任何一段压到的、别的客人还没开工的占用。开始得比那一段还早的不算：那是人还没来的旧预约。
     * 能同时接几位的房间，重叠时加起来超过容量才算。
     */
    public static List<Use> overlapped(Collection<Use> running, Collection<Use> booked,
            Map<String, Integer> capacities) {
        return booked.stream().filter(next -> running.stream().anyMatch(now ->
                now.resourceNo().equals(next.resourceNo()) && !now.visit().equals(next.visit())
                        && !next.from().isBefore(now.from()) && next.from().isBefore(now.to())
                        && exceeds(now, next, running, booked, capacities.get(next.resourceNo())))).toList();
    }

    /** 重叠的那段时间里有没有哪一刻超过容量；用量只在有人开始时变多，看这些时刻就够。 */
    private static boolean exceeds(Use now, Use next, Collection<Use> running, Collection<Use> booked, int capacity) {
        var all = Stream.concat(running.stream(), booked.stream().filter(use -> !use.visit().equals(now.visit())))
                .filter(use -> use.resourceNo().equals(next.resourceNo())).toList();
        Instant until = now.to().isBefore(next.to()) ? now.to() : next.to();
        return Stream.concat(Stream.of(next.from()), all.stream().map(Use::from)
                        .filter(at -> at.isAfter(next.from()) && at.isBefore(until)))
                .anyMatch(at -> all.stream().filter(use -> use.covers(at)).mapToLong(Use::quantity).sum() > capacity);
    }
}
