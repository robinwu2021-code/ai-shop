package ai.neargo.shop.beauty.scenario;

import ai.neargo.shop.beauty.booking.BeautyBooking;
import ai.neargo.shop.spi.resource.ResourceCandidatesPort;
import ai.neargo.shop.spi.resource.ResourceFactsPort;
import ai.neargo.shop.spi.schedule.ScheduleWindowsPort;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

/** 匹配单元测试用的只读引擎：候选、窗口、容量由测试给出，写操作一律不该发生。 */
final class ReadOnlyBooking implements BeautyBooking {
    private final Supplier<List<ResourceFactsPort.ResourceFact>> resources;
    private final Supplier<List<ScheduleWindowsPort.Window>> windows;
    private final Supplier<List<ResourceCandidatesPort.Capacity>> capacities;

    ReadOnlyBooking(Supplier<List<ResourceFactsPort.ResourceFact>> resources,
            Supplier<List<ScheduleWindowsPort.Window>> windows,
            Supplier<List<ResourceCandidatesPort.Capacity>> capacities) {
        this.resources = resources;
        this.windows = windows;
        this.capacities = capacities;
    }

    private static Fact fact(ResourceFactsPort.ResourceFact r) {
        return new Fact(r.resourceNo(), Type.valueOf(r.resourceType().name()), r.storeNo(), r.personnelNo(), r.name(),
                r.capacity(), r.openOccupied(), r.actualUsed());
    }

    @Override public List<Fact> candidates(Scope scope, boolean publicOnly, Instant at, int limit) {
        return resources.get().stream().map(ReadOnlyBooking::fact).limit(limit).toList();
    }
    @Override public List<Fact> facts(Scope scope, Set<String> resourceNos, Instant at) {
        return resources.get().stream().filter(r -> resourceNos.contains(r.resourceNo())).map(ReadOnlyBooking::fact)
                .toList();
    }
    @Override public List<Capacity> capacity(Scope scope, Set<String> resourceNos, Instant from, Instant to,
            Target credited) {
        return capacities.get().stream().map(c -> new Capacity(c.resourceNo(), c.from(), c.to(), c.capacity(),
                c.used())).toList();
    }
    @Override public List<Window> windows(Scope scope, Set<String> resourceNos, Instant from, Instant to) {
        return windows.get().stream().filter(w -> resourceNos.contains(w.resourceNo())).map(w -> new Window(
                w.resourceNo(), w.storeNo(), w.assignmentNo(), w.startAt(), w.endAt(), w.ruleNos())).toList();
    }

    @Override public Outcome reserve(Scope scope, Source source, String holdNo, String frozenPlan) { throw write(); }
    @Override public Outcome confirm(Scope scope, Source source, Target target, String frozenPlan) { throw write(); }
    @Override public Outcome replace(Scope scope, Source source, Target previous, String holdNo, String frozenPlan) {
        throw write();
    }
    @Override public Outcome release(Scope scope, Source source, Target target, String reason) { throw write(); }
    @Override public Outcome expire(Scope scope, Source source, Target target) { throw write(); }
    @Override public Outcome start(Scope scope, Source source, Target target, String frozenPlan) { throw write(); }
    @Override public Outcome end(Scope scope, Source source, Target target, String frozenPlan) { throw write(); }
    @Override public Optional<Hold> hold(Scope scope, String holdNo) { throw write(); }

    private static AssertionError write() {
        return new AssertionError("matching never writes or reads holds");
    }
}
