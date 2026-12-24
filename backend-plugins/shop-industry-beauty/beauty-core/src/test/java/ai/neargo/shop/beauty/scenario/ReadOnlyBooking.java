package ai.neargo.shop.beauty.scenario;

import ai.neargo.shop.beauty.booking.BeautyBooking;
import ai.neargo.shop.beauty.dto.AssigneeUnavailableReason;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

/** 匹配单元测试用的只读引擎：候选、窗口、容量由测试给出，写操作一律不该发生。 */
final class ReadOnlyBooking implements BeautyBooking {
    private final Supplier<List<BeautyBooking.Fact>> resources;
    private final Supplier<List<BeautyBooking.Window>> windows;
    private final Supplier<List<BeautyBooking.Capacity>> capacities;

    ReadOnlyBooking(Supplier<List<BeautyBooking.Fact>> resources,
            Supplier<List<BeautyBooking.Window>> windows,
            Supplier<List<BeautyBooking.Capacity>> capacities) {
        this.resources = resources;
        this.windows = windows;
        this.capacities = capacities;
    }

    @Override public List<Fact> candidates(Scope scope, boolean publicOnly, Instant at, int limit) {
        return resources.get().stream().limit(limit).toList();
    }
    @Override public List<Fact> facts(Scope scope, Set<String> resourceNos, Instant at) {
        return resources.get().stream().filter(r -> resourceNos.contains(r.resourceNo()))
                .toList();
    }
    @Override public List<Capacity> capacity(Scope scope, Set<String> resourceNos, Instant from, Instant to,
            Target credited) {
        return capacities.get();
    }
    @Override public List<Window> windows(Scope scope, Set<String> resourceNos, Instant from, Instant to) {
        return windows.get().stream().filter(w -> resourceNos.contains(w.resourceNo())).toList();
    }
    @Override public List<Window> rosterWindows(Scope scope, Set<String> resourceNos, Instant from, Instant to) {
        return windows(scope, resourceNos, from, to);
    }

    /** 匹配单元测试：每个人员都持有本店技能 G（不限规格）。 */
    @Override public List<Skill> skills(Scope scope, Set<String> personnelNos, Instant at) {
        return personnelNos.stream().sorted().map(p -> new Skill(p, scope.storeNo(), "G", null, Instant.EPOCH, null))
                .toList();
    }

    @Override public Outcome reserve(Scope scope, Source source, String holdNo, String frozenPlan) { throw write(); }
    @Override public Outcome confirm(Scope scope, Source source, Target target, String frozenPlan) { throw write(); }
    @Override public Outcome replace(Scope scope, Source source, Target previous, String holdNo, String frozenPlan) {
        throw write();
    }
    @Override public Outcome release(Scope scope, Source source, Target target, String reason) { throw write(); }
    @Override public Outcome extend(Scope scope, Source source, Target target, String addedPlan) { throw write(); }
    @Override public Outcome releaseItem(Scope scope, Source source, Target target, String itemNo) { throw write(); }
    @Override public Outcome expire(Scope scope, Source source, Target target) { throw write(); }
    @Override public Outcome start(Scope scope, Source source, Target target, String frozenPlan, String itemNo) {
        throw write();
    }
    @Override public Outcome end(Scope scope, Source source, Target target, String frozenPlan, String itemNo) {
        throw write();
    }
    @Override public Outcome handOver(Scope scope, Source source, Target target, String frozenPlan, String itemNo,
            HandOver change) {
        throw write();
    }
    @Override public Outcome reassignItem(Scope scope, Source source, Target target, String frozenPlan,
            String nextPlan, String itemNo) {
        throw write();
    }
    @Override public AssigneeUnavailableReason handOverObstacle(Scope scope, String holdNo, String frozenPlan,
            String itemNo, HandOver change) {
        throw write();
    }
    @Override public AssigneeUnavailableReason reassignObstacle(Scope scope, String holdNo, String frozenPlan,
            String nextPlan, String itemNo, String to) {
        throw write();
    }
    @Override public Outcome prolong(Scope scope, Source source, Target target, String frozenPlan, String itemNo,
            java.time.Instant endAt, boolean allowOverlap) {
        throw write();
    }
    @Override public java.util.List<InUse> inUse(Scope scope, String holdNo) { throw write(); }
    @Override public Outcome finish(Scope scope, Source source, Target target) { throw write(); }
    @Override public Optional<Hold> hold(Scope scope, String holdNo) { throw write(); }

    private static AssertionError write() {
        return new AssertionError("matching never writes or reads holds");
    }
}
