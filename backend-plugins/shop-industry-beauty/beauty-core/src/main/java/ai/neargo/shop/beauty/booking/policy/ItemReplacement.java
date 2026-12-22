package ai.neargo.shop.beauty.booking.policy;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;

/**
 * 没开工的项目换一位技师之后的冻结计划（TDD-美业换人接手与提前结束 规则 2）：只动这个项目里他的那几条需求，已经过去的时间不再占。
 * 他的时段已经整段过去的，这个项目（房间也算）从此刻起按原时长重排。
 *
 * @param plan 换人之后的整份计划
 * @param now 此刻，取到分钟
 * @param shift 整个项目往后推多少；不用重排时为零
 */
public record ItemReplacement(String plan, Instant now, Duration shift) {

    /** 一份计划最多十个资源，换了之后超出时为空。 */
    public static ItemReplacement of(String frozenPlan, String itemNo, String from, String to, Instant at) {
        var frozen = ResourcePlanContract.decode(frozenPlan);
        var item = frozen.demands().stream().filter(d -> ResourcePlanCodec.ofItem(d.sourceLineRef(), itemNo)).toList();
        boolean elapsed = item.stream().filter(d -> from.equals(d.resourceNo())).flatMap(d -> d.intervals().stream())
                .anyMatch(span -> !span.endAt().isAfter(at));
        var now = at.truncatedTo(ChronoUnit.MINUTES);
        var shift = !elapsed ? Duration.ZERO : Duration.between(item.stream().flatMap(d -> d.intervals().stream())
                .map(ResourcePlanContract.Interval::startAt).min(Instant::compareTo).orElseThrow(), now);
        var next = new ItemReplacement(null, now, shift);
        var demands = frozen.demands().stream().map(d -> {
            if (!ResourcePlanCodec.ofItem(d.sourceLineRef(), itemNo)) return d;
            boolean replaced = from.equals(d.resourceNo());
            return new ResourcePlanContract.Demand(replaced ? to : d.resourceNo(), d.sourceLineRef(), d.quantity(),
                    d.intervals().stream().map(span -> new ResourcePlanContract.Interval(
                            next.start(span.startAt(), replaced), next.end(span.endAt()))).toList());
        }).toList();
        if (demands.stream().map(ResourcePlanContract.Demand::resourceNo).distinct().count() > 10) return null;
        var qualifications = frozen.qualifications().stream()
                .map(q -> !from.equals(q.resourceNo()) || !ResourcePlanCodec.ofItem(q.sourceLineRef(), itemNo) ? q
                        : new ResourcePlanContract.Qualification(to, q.sourceLineRef(), q.goodsNo(), q.skuNo(),
                                q.required())).toList();
        return new ItemReplacement(ResourcePlanContract.encode(demands, List.copyOf(qualifications)), now, shift);
    }

    /** 这个项目里一段时间的新起点；{@code replaced} 是换掉的那位的。 */
    public Instant start(Instant start, boolean replaced) {
        var moved = start.plus(shift);
        return replaced && moved.isBefore(now) ? now : moved;
    }

    public Instant end(Instant end) {
        return end.plus(shift);
    }
}
