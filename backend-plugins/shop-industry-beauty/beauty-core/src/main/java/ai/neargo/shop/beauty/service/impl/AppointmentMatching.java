package ai.neargo.shop.beauty.service.impl;

import ai.neargo.shop.beauty.BeautyReasons;
import ai.neargo.shop.beauty.BeautyTenant;
import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.beauty.booking.BeautyBooking;
import ai.neargo.shop.beauty.booking.policy.CapacityProjection;
import ai.neargo.shop.beauty.dto.AppointmentAssignmentReq;
import ai.neargo.shop.beauty.dto.AppointmentAssignmentVO;
import ai.neargo.shop.beauty.dto.AppointmentItemReq;
import ai.neargo.shop.beauty.dto.AppointmentPlanItemVO;
import ai.neargo.shop.beauty.dto.PublicStoreVO;
import ai.neargo.shop.beauty.dto.PublishServiceDefinitionVersionReq;
import ai.neargo.shop.beauty.dto.PublishStorePolicyVersionReq;
import ai.neargo.shop.beauty.dto.ServiceDetailQuery;
import ai.neargo.shop.beauty.dto.WorkOrderRequirementVO;
import ai.neargo.shop.beauty.mapper.BeautyMappers;
import ai.neargo.shop.beauty.service.ServiceCatalogQueryService;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.personnel.PersonnelFactsPort;
import ai.neargo.shop.spi.product.ServiceCatalogFactsPort;
import ai.neargo.shop.beauty.booking.BeautyBooking.Scope;
import ai.neargo.shop.beauty.booking.policy.ResourcePlanContract;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Bounded P1 allocation search. Facts are advisory; only the real owner may reserve the resulting bytes. */
public final class AppointmentMatching {
    private static final int SEARCH_BUDGET = 10_000;
    private static final int PREPARATION_BUCKET_BUDGET = 100_000;
    private final ServiceCatalogQueryService catalog;
    private final ObjectProvider<ServiceCatalogFactsPort> stores;
    /** 候选资源、班表窗口与占用容量都读美业自己的资源预约引擎（行业库，TDD-美业预约收口行业库 B3）。 */
    private final BeautyBooking booking;
    private final ObjectProvider<PersonnelFactsPort> personnel;
    private final ServiceDefinitions definitions;

    public AppointmentMatching(ServiceCatalogQueryService catalog, ObjectProvider<ServiceCatalogFactsPort> stores,
            BeautyBooking booking, ObjectProvider<PersonnelFactsPort> personnel, ServiceDefinitions definitions) {
        this.catalog = catalog;
        this.stores = stores;
        this.booking = booking;
        this.personnel = personnel;
        this.definitions = definitions;
    }
    public Scope scope(String storeNo) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("appointment matching requires no caller transaction");
        }
        var store = stores.getObject().store(storeNo);
        if (store == null || !storeNo.equals(store.storeNo()) || !"ACTIVE".equals(store.status())) {
            throw BizException.of(ErrorCode.NOT_FOUND);
        }
        return new Scope(BeautyTenant.NO, store.entityNo(), store.storeNo());
    }
    public Matched match(Scope scope, boolean publicOnly, List<AppointmentItemReq> requested,
            List<AppointmentAssignmentReq> specified, String requestedPerson, OffsetDateTime startAt) {
        return match(scope, publicOnly, requested, specified, requestedPerson, startAt, null);
    }
    public Matched match(Scope scope, boolean publicOnly, List<AppointmentItemReq> requested,
            List<AppointmentAssignmentReq> specified, String requestedPerson, OffsetDateTime startAt,
            BeautyBooking.Target replacement) {
        try { return matchComplete(scope, publicOnly, requested, specified, requestedPerson, startAt, replacement); }
        catch (IncompleteSearch incomplete) { throw BeautyReasons.of(ErrorCode.BEAUTY_SEARCH_INCOMPLETE); }
    }
    /** 同一批服务连着试多个开始时间（可约查询）：门店规则与服务资料只读一次，占用逐个时段算。 */
    public Search search(Scope scope, boolean publicOnly, List<AppointmentItemReq> requested, String requestedPerson,
            BeautyBooking.Target replacement) {
        return new Search(scope, publicOnly, loadInputs(scope, requested), requestedPerson, replacement,
                catalog.getPublicStore(scope.storeNo()));
    }

    /** 见 {@link #search}。 */
    public final class Search {
        private final Scope scope;
        private final boolean publicOnly;
        private final List<MatchItem> inputs;
        private final String requestedPerson;
        private final BeautyBooking.Target replacement;
        private final PublicStoreVO store;

        private Search(Scope scope, boolean publicOnly, List<MatchItem> inputs, String requestedPerson,
                BeautyBooking.Target replacement, PublicStoreVO store) {
            this.scope = scope;
            this.publicOnly = publicOnly;
            this.inputs = inputs;
            this.requestedPerson = requestedPerson;
            this.replacement = replacement;
            this.store = store;
        }

        /** 还没过、没超出门店可预约天数；没对齐五分钟格的拒绝。 */
        public boolean open(OffsetDateTime startAt) {
            if (!onGrid(startAt)) { bad(); }
            return startAt.toInstant().isAfter(Instant.now()) && !tooFar(startAt, store);
        }

        /** 排不出来抛 {@code CONFLICT}，没能查全抛 {@code BEAUTY_SEARCH_INCOMPLETE}，与 {@link #match} 相同。 */
        public Matched match(OffsetDateTime startAt) {
            try {
                return allocatePlan(scope, publicOnly, inputs, List.of(), requestedPerson, startAt, replacement,
                        store.policyVersionNo(), store.policy().cancelRule(), false, false);
            } catch (IncompleteSearch incomplete) { throw BeautyReasons.of(ErrorCode.BEAUTY_SEARCH_INCOMPLETE); }
        }
    }

    private static boolean onGrid(OffsetDateTime startAt) {
        return startAt.getNano() == 0 && Math.floorMod(startAt.toEpochSecond(), 300) == 0;
    }

    private static boolean tooFar(OffsetDateTime startAt, PublicStoreVO store) {
        return startAt.toInstant().isAfter(Instant.now().plus(store.policy().bookingAheadDays(), ChronoUnit.DAYS));
    }

    private Matched matchComplete(Scope scope, boolean publicOnly, List<AppointmentItemReq> requested,
            List<AppointmentAssignmentReq> specified, String requestedPerson, OffsetDateTime startAt,
            BeautyBooking.Target replacement) {
        if (requested == null || requested.isEmpty() || requested.size() > 10 || startAt == null
                || !startAt.toInstant().isAfter(Instant.now()) || !onGrid(startAt)) { bad(); }
        specified = specified == null ? List.of() : List.copyOf(specified);
        if (specified.size() > 30 || new HashSet<>(specified).size() != specified.size()) { bad(); }
        var store = catalog.getPublicStore(scope.storeNo());
        if (tooFar(startAt, store)) { bad(); }
        var inputs = loadInputs(scope, requested);
        return allocatePlan(scope, publicOnly, inputs, specified, requestedPerson, startAt, replacement,
                store.policyVersionNo(), store.policy().cancelRule(), false, false);
    }
    private List<MatchItem> loadInputs(Scope scope, List<AppointmentItemReq> requested) {
        List<MatchItem> inputs = new ArrayList<>();
        int count = 0;
        for (var item : requested) {
            if (item == null || item.qty() < 1 || item.qty() > 10 || (count += item.qty()) > 10) { bad(); }
            var product = catalog.getPublicService(item.skuNo(), new ServiceDetailQuery(scope.storeNo()));
            var observed = stores.getObject().service(scope.storeNo(), item.skuNo());
            AppointmentPersistence.require(observed.goodsRevision() != null && observed.skuRevision() != null
                    && observed.goodsRevision() >= 0 && observed.skuRevision() >= 0
                    && scope.entityNo().equals(observed.store().entityNo())
                    && scope.storeNo().equals(observed.store().storeNo()) && item.skuNo().equals(observed.skuNo())
                    && product.goodsNo().equals(observed.goodsNo()) && product.priceMinor() == observed.priceMinor()
                    && product.duration().minutes() == observed.durationMin());
            if (!product.sales().saleableNow()) { throw BizException.of(ErrorCode.CONFLICT); }
            var definition = definitions.byVersion(scope.entityNo(), scope.storeNo(), item.skuNo(),
                    product.definitionVersionNo());
            AppointmentPersistence.require(definition != null);
            var rules = definition.requirements();
            if (rules.isEmpty() || rules.size() > 30) { bad(); }
            inputs.add(new MatchItem(item, product.goodsNo(), product.definitionVersionNo(), product.priceMinor(),
                    new PublishServiceDefinitionVersionReq.Duration(product.duration().minutes(),
                            product.duration().bufferBeforeMin(), product.duration().bufferAfterMin()),
                    observed.goodsRevision(), observed.skuRevision(), rules));
        }
        return inputs;
    }
    /** Uses every raw resource offset before choosing a service grid; allocation stays in the existing engine. */
    public Matched matchWalkIn(Scope scope, List<AppointmentItemReq> requested,
            List<AppointmentAssignmentReq> specified, String requestedPerson, OffsetDateTime requestedStart, Instant at) {
        var store = catalog.getPublicStore(scope.storeNo());
        var inputs = loadInputs(scope, requested);
        var selected = requestedStart == null ? firstStart(inputs, at)
                : requestedStart.withOffsetSameInstant(ZoneOffset.UTC);
        requireStart(selected, at, store);
        specified = specified == null ? List.of() : List.copyOf(specified);
        if (specified.size() > 30 || new HashSet<>(specified).size() != specified.size()) { bad(); }
        return allocateFuture(scope, inputs, specified, requestedPerson, selected, store);
    }

    /**
     * 到店后加一项（TDD-美业加项撤单与排班维护）：{@code personnelNo} 为空时谁有空谁做；没给开始时间就从 {@code notBefore}
     * 起找第一个五分钟格，资源的准备时间也算在它之后。排不出冲突，不换别的时间。
     */
    public Matched matchAddition(Scope scope, String skuNo, String personnelNo, OffsetDateTime requestedStart,
            Instant notBefore, Instant at) {
        var store = catalog.getPublicStore(scope.storeNo());
        var inputs = loadInputs(scope, List.of(new AppointmentItemReq(skuNo, 1)));
        // firstStart 要求严格晚于给定时刻；这里正好接上前一项也可以
        var selected = requestedStart == null ? firstStart(inputs, notBefore.minusSeconds(1))
                : requestedStart.withOffsetSameInstant(ZoneOffset.UTC);
        requireStart(selected, at, store);
        return allocateFuture(scope, inputs, List.of(), personnelNo, selected, store);
    }

    /** 晚于此刻、在五分钟格上、不超过门店的提前预约天数。 */
    private void requireStart(OffsetDateTime selected, Instant at, PublicStoreVO store) {
        if (!selected.toInstant().isAfter(at) || selected.getNano() != 0
                || Math.floorMod(selected.toEpochSecond(), 300) != 0
                || selected.toInstant().isAfter(at.plus(store.policy().bookingAheadDays(), ChronoUnit.DAYS))) { bad(); }
    }

    private Matched allocateFuture(Scope scope, List<MatchItem> inputs, List<AppointmentAssignmentReq> specified,
            String personnelNo, OffsetDateTime startAt, PublicStoreVO store) {
        try {
            return allocatePlan(scope, false, inputs, specified, personnelNo, startAt, null,
                    store.policyVersionNo(), store.policy().cancelRule(), false, true);
        } catch (IncompleteSearch incomplete) { throw BeautyReasons.of(ErrorCode.BEAUTY_SEARCH_INCOMPLETE); }
    }

    /** 逐项排下去，最早用到资源的时刻严格晚于 {@code at} 的第一个五分钟格。 */
    private static OffsetDateTime firstStart(List<MatchItem> inputs, Instant at) {
        long cursor = 0;
        long earliest = 0;
        boolean first = true;
        for (var input : inputs) {
            for (int i = 0; i < input.request().qty(); i++) {
                long service = first ? 0 : Math.floorDiv(cursor + input.duration().bufferBeforeMin() + 4, 5) * 5;
                first = false;
                for (var rule : input.rules()) {
                    earliest = Math.min(earliest, service + rule.offsetMin() - input.duration().bufferBeforeMin());
                }
                cursor = Math.floorDiv(service + input.duration().minutes()
                        + input.duration().bufferAfterMin() + 4, 5) * 5;
            }
        }
        return Instant.ofEpochSecond(Math.floorDiv(at.minus(earliest, ChronoUnit.MINUTES).getEpochSecond(), 300) * 300
                + 300).atOffset(ZoneOffset.UTC);
    }
    /** Frozen service rules and price references share the same Slot search as ordinary appointment matching. */
    public Matched matchFrozen(Scope scope, FrozenAppointmentScope frozen, List<AppointmentAssignmentReq> specified,
            OffsetDateTime startAt, BeautyBooking.Target replacement) {
        return matchFrozen(scope, frozen, specified, startAt, replacement, false);
    }
    /** Only the coordinator may retain server-loaded unit multiplicity; explicit requests stay duplicate-free. */
    Matched matchFrozen(Scope scope, FrozenAppointmentScope frozen, List<AppointmentAssignmentReq> specified,
            OffsetDateTime startAt, BeautyBooking.Target replacement, boolean retainedAssignments) {
        if (startAt == null || !startAt.toInstant().isAfter(Instant.now()) || startAt.getNano() != 0
                || Math.floorMod(startAt.toEpochSecond(), 300) != 0 || specified == null || specified.isEmpty()
                || specified.size() > 30
                || !retainedAssignments && new HashSet<>(specified).size() != specified.size()) { bad(); }
        List<MatchItem> inputs = new ArrayList<>();
        for (int i = 0; i < frozen.items().size(); i++) {
            var item = frozen.items().get(i); var definition = frozen.definitions().get(i);
            var current = catalog.getPublicService(item.skuNo(), new ServiceDetailQuery(scope.storeNo()));
            var observed = stores.getObject().service(scope.storeNo(), item.skuNo());
            AppointmentPersistence.require(current.sales().saleableNow()
                    && item.goodsNo().equals(current.goodsNo()) && item.goodsNo().equals(observed.goodsNo())
                    && scope.entityNo().equals(observed.store().entityNo())
                    && scope.storeNo().equals(observed.store().storeNo()) && item.skuNo().equals(observed.skuNo()));
            inputs.add(new MatchItem(new AppointmentItemReq(item.skuNo(), item.qty()), item.goodsNo(),
                    item.definitionVersionNo(), item.priceMinor(), new PublishServiceDefinitionVersionReq.Duration(
                            definition.durationMin(), definition.bufferBeforeMin(), definition.bufferAfterMin()),
                    observed.goodsRevision(), observed.skuRevision(), definition.requirements()));
        }
        try { return allocatePlan(scope, false, inputs, List.copyOf(specified), null, startAt, replacement,
                frozen.policyVersionNo(), frozen.cancelRule(), true, true); }
        catch (IncompleteSearch incomplete) { throw BeautyReasons.of(ErrorCode.BEAUTY_SEARCH_INCOMPLETE); }
    }
    private Matched allocatePlan(Scope scope, boolean publicOnly, List<MatchItem> inputs,
            List<AppointmentAssignmentReq> specified, String requestedPerson, OffsetDateTime startAt,
            BeautyBooking.Target replacement, String policyVersion,
            PublishStorePolicyVersionReq.CancellationRule cancelRule, boolean frozen, boolean strictFuture) {
        var local = new BeautyBooking.Scope(scope.tenantNo(), scope.entityNo(), scope.storeNo());
        // STAFF 在本店有多条有效任职时引擎各给一行：同一资源只留一行
        Set<String> seen = new HashSet<>();
        var pool = booking.candidates(local, publicOnly, startAt.toInstant(), 50).stream()
                .sorted(Comparator.comparing(BeautyBooking.Fact::resourceNo))
                .filter(fact -> seen.add(fact.resourceNo())).toList();
        if (pool.isEmpty()) { throw BizException.of(ErrorCode.CONFLICT); }
        Set<String> ids = pool.stream().map(BeautyBooking.Fact::resourceNo).collect(Collectors.toSet());
        Set<String> people = pool.stream().map(BeautyBooking.Fact::personnelNo)
                .filter(Objects::nonNull).collect(Collectors.toSet());
        var staff = people.isEmpty() ? List.<PersonnelFactsPort.PersonnelFact>of()
                : personnel.getObject().getBatch(new PersonnelFactsPort.Query(scope.tenantNo(), scope.entityNo(),
                        scope.storeNo(), people, startAt.toInstant()));
        // 技能在行业库（TDD-美业预约收口行业库 §2.7 G5）：平台人员事实只给任职
        Map<String, List<BeautyBooking.Skill>> skills = people.isEmpty() ? Map.of()
                : booking.skills(local, people, startAt.toInstant()).stream()
                        .collect(Collectors.groupingBy(BeautyBooking.Skill::personnelNo));
        // Small bounded horizon includes before buffers. Full raw spans still must fit a proven schedule window.
        Instant from = startAt.toInstant().minus(1, ChronoUnit.DAYS);
        Instant to = startAt.toInstant().plus(10, ChronoUnit.DAYS);
        var windows = booking.windows(local, ids, from, to);
        // 占用只查这次安排可能碰到的时段：引擎按「格数 × 资源数」限量，按 11 天查，店里资源一多就超限
        Instant capacityFrom = capacityFrom(startAt.toInstant(), inputs);
        Instant capacityTo = capacityTo(startAt.toInstant(), inputs);
        // 时段长、资源多时引擎查不了这么大：按搜索不完整报，让店员缩小范围
        if (!CapacityProjection.fits(capacityFrom, capacityTo, ids.size())) { throw new IncompleteSearch(); }
        var capacity = booking.capacity(local, ids, capacityFrom, capacityTo, replacement);
        List<AppointmentPlanItemVO> items = new ArrayList<>();
        List<AppointmentAssignmentVO> assignments = new ArrayList<>();
        List<ResourcePlanContract.Demand> demands = new ArrayList<>();
        List<ResourcePlanContract.Qualification> qualifications = new ArrayList<>();
        var bucketBudget = new BucketBudget();
        var occupied = occupied(pool, capacity, bucketBudget);
        List<Slot> slots = new ArrayList<>();
        Map<String, String> requestedByItem = new LinkedHashMap<>();
        Set<Integer> consumed = new HashSet<>();
        Instant cursor = startAt.toInstant();
        Instant lastServiceEnd = cursor;
        long price = 0;
        for (int itemIndex = 0; itemIndex < inputs.size(); itemIndex++) {
            var product = inputs.get(itemIndex);
            var item = product.request();
            var rules = product.rules();
            String itemPerson = item.requestedPersonnelNo();
            for (int repetition = 0; repetition < item.qty(); repetition++) {
                String line = BizKey.next("BTAI");
                Instant serviceStart = items.isEmpty() ? cursor
                        : ceil(cursor.plus(product.duration().bufferBeforeMin(), ChronoUnit.MINUTES));
                lastServiceEnd = serviceStart.plus(product.duration().minutes(), ChronoUnit.MINUTES);
                items.add(new AppointmentPlanItemVO(line, item.skuNo(), product.goodsNo(),
                        product.definitionVersionNo(), 1, product.priceMinor(), product.duration().minutes(),
                        serviceStart.atOffset(ZoneOffset.UTC), lastServiceEnd.atOffset(ZoneOffset.UTC),
                        product.goodsRevision(), product.skuRevision()));
                price = Math.addExact(price, product.priceMinor());
                if (itemPerson != null) { requestedByItem.put(line, itemPerson); }
                List<Integer> staffSlots = new ArrayList<>();
                boolean arranged = false;
                for (var rule : rules) {
                    Instant a = serviceStart.plus(rule.offsetMin(), ChronoUnit.MINUTES)
                            .minus(product.duration().bufferBeforeMin(), ChronoUnit.MINUTES);
                    Instant b = serviceStart.plus(rule.offsetMin() + rule.durationMin(), ChronoUnit.MINUTES)
                            .plus(product.duration().bufferAfterMin(), ChronoUnit.MINUTES);
                    List<Integer> wanted = new ArrayList<>();
                    for (int index = 0; index < specified.size(); index++) {
                        var value = specified.get(index);
                        if (value.itemIndex() == itemIndex && rule.requirementNo().equals(value.requirementNo())) {
                            wanted.add(index);
                        }
                    }
                    if (wanted.size() > rule.qty() || frozen && wanted.size() != rule.qty()) { bad(); }
                    if (strictFuture && !a.isAfter(Instant.now())) { bad(); }
                    for (int n = 0; n < rule.qty(); n++) {
                        if (slots.size() >= SEARCH_BUDGET) { throw new IncompleteSearch(); }
                        var explicit = n < wanted.size() ? specified.get(wanted.get(n)) : null;
                        if (explicit != null) { consumed.add(wanted.get(n)); }
                        // 这一项自己指定了人的，整单的指定不管它；钉在哪个位置等这一项的位置都列出来再定
                        String person = explicit != null ? explicit.personnelNo()
                                : itemPerson == null ? requestedPerson : null;
                        List<Choice> choices = new ArrayList<>();
                        for (var resource : pool) {
                            boolean isStaff = resource.type() == BeautyBooking.Type.STAFF;
                            if (!resource.type().name().equals(rule.resourceType())
                                    || resource.openOccupied() || isStaff && resource.personnelNo() == null
                                    || explicit != null && explicit.resourceNo() != null
                                        && !explicit.resourceNo().equals(resource.resourceNo())
                                    || isStaff && person != null && !person.equals(resource.personnelNo())) {
                                continue;
                            }
                            if (isStaff && staff.stream().noneMatch(p ->
                                    p.personnelNo().equals(resource.personnelNo()) && (!publicOnly || p.publicVisible())
                                    && !p.validFrom().isAfter(a) && (p.validTo() == null || !p.validTo().isBefore(b))
                                    && skills.getOrDefault(p.personnelNo(), List.of()).stream().anyMatch(q ->
                                        rule.skillGoodsNo().equals(q.goodsNo())
                                        && (q.skuNo() == null || item.skuNo().equals(q.skuNo()))
                                        && (q.storeNo() == null || scope.storeNo().equals(q.storeNo()))
                                        && !q.validFrom().isAfter(a) && (q.validTo() == null ||
                                                !q.validTo().isBefore(b))))) { continue; }
                            if (windows.stream().noneMatch(w -> resource.resourceNo().equals(w.resourceNo())
                                    && !w.startAt().isAfter(a) && !w.endAt().isBefore(b))) { continue; }
                            List<Bucket> buckets = new ArrayList<>();
                            for (long bucket = floor(a); bucket < b.getEpochSecond(); bucket += 300) {
                                bucketBudget.take();
                                String key = canonical(resource) + ":" + bucket;
                                buckets.add(new Bucket(key, (isStaff ? 1 : resource.capacity())
                                        - occupied.getOrDefault(key, 0)));
                            }
                            if (buckets.stream().allMatch(bucket -> bucket.remaining() > 0)) {
                                choices.add(new Choice(resource, buckets));
                            }
                        }
                        if (BeautyBooking.Type.STAFF.name().equals(rule.resourceType())) {
                            staffSlots.add(slots.size());
                            arranged |= explicit != null;
                        }
                        slots.add(new Slot(line, rule.requirementNo(), rule.skillGoodsNo(), item.skuNo(), n,
                                a, b, choices));
                    }
                }
                if (itemPerson != null && !arranged) { pin(slots, staffSlots, itemPerson); }
                cursor = ceil(lastServiceEnd.plus(product.duration().bufferAfterMin(), ChronoUnit.MINUTES));
            }
        }
        if (consumed.size() != specified.size()) { bad(); }
        var selected = allocate(slots, pool.size() == 50);
        for (int i = 0; i < slots.size(); i++) {
            var slot = slots.get(i);
            var chosen = selected[i].resource();
            String group = slot.line() + ":" + slot.requirement() + ":" + slot.unit();
            demands.add(new ResourcePlanContract.Demand(chosen.resourceNo(), group, 1,
                    List.of(new ResourcePlanContract.Interval(slot.from(), slot.to()))));
            qualifications.add(new ResourcePlanContract.Qualification(chosen.resourceNo(), group,
                    chosen.personnelNo() == null ? null : slot.goods(),
                    chosen.personnelNo() == null ? null : slot.sku(), chosen.personnelNo() != null));
            assignments.add(new AppointmentAssignmentVO(slot.line(), slot.requirement(), chosen.personnelNo(),
                    chosen.resourceNo(), slot.from().atOffset(ZoneOffset.UTC), slot.to().atOffset(ZoneOffset.UTC)));
        }
        String plan = ResourcePlanContract.encode(demands, qualifications);
        return new Matched(scope, policyVersion, startAt.withOffsetSameInstant(ZoneOffset.UTC),
                lastServiceEnd.atOffset(ZoneOffset.UTC), plan,
                new Snapshot(items, assignments, price, cancelRule, requestedPerson, requestedByItem),
                pool.size() < 50);
    }
    /**
     * 这一项指定的人钉在他能做的一个位置上，其余位置照常排；他能做几个位置时取可选人数最少的那个，不占掉只有他会的位置。
     * 一个都做不了时清空第一个位置的人选，由 {@link #allocate} 按没空或没查全报。
     */
    private static void pin(List<Slot> slots, List<Integer> staffSlots, String person) {
        if (staffSlots.isEmpty()) { return; }
        int at = staffSlots.stream().filter(i -> !by(slots.get(i), person).isEmpty())
                .min(Comparator.comparingInt(i -> slots.get(i).choices().size())).orElse(staffSlots.getFirst());
        var slot = slots.get(at);
        slots.set(at, new Slot(slot.line(), slot.requirement(), slot.goods(), slot.sku(), slot.unit(), slot.from(),
                slot.to(), by(slot, person)));
    }

    private static List<Choice> by(Slot slot, String person) {
        return slot.choices().stream().filter(c -> person.equals(c.resource().personnelNo())).toList();
    }

    /** No IO here: undo every allocation on backtrack and distinguish exhausted work from proven infeasibility. */
    private Choice[] allocate(List<Slot> slots, boolean truncated) {
        Choice[] selected = new Choice[slots.size()];
        int[] next = new int[slots.size()];
        Map<String, Integer> used = new HashMap<>();
        int depth = 0;
        int attempts = 0;
        while (depth >= 0 && depth < slots.size()) {
            var choices = slots.get(depth).choices();
            if (next[depth] == choices.size()) {
                next[depth] = 0;
                if (--depth >= 0) {
                    for (var bucket : selected[depth].buckets()) {
                        used.compute(bucket.key(), (key, value) -> value == 1 ? null : value - 1);
                    }
                    selected[depth] = null;
                }
                continue;
            }
            if (++attempts > SEARCH_BUDGET) { throw new IncompleteSearch(); }
            var choice = choices.get(next[depth]++);
            if (choice.buckets().stream().anyMatch(bucket ->
                    used.getOrDefault(bucket.key(), 0) >= bucket.remaining())) { continue; }
            for (var bucket : choice.buckets()) { used.merge(bucket.key(), 1, Integer::sum); }
            selected[depth++] = choice;
        }
        if (depth < 0) {
            if (truncated) { throw new IncompleteSearch(); }
            throw BizException.of(ErrorCode.CONFLICT);
        }
        return selected;
    }

    /** 第一项最早的需求起点（前置缓冲、负偏移）再留一格。 */
    private static Instant capacityFrom(Instant start, List<MatchItem> inputs) {
        long before = 0;
        for (var input : inputs) {
            long earliest = input.duration().bufferBeforeMin();
            for (var rule : input.rules()) {
                earliest = Math.max(earliest, (long) input.duration().bufferBeforeMin() - rule.offsetMin());
            }
            before = Math.max(before, earliest);
        }
        return start.minus(before + 5, ChronoUnit.MINUTES);
    }
    /** 逐项排下去的最晚终点上界：每份都按前置缓冲 + 最长需求 + 后置缓冲 + 两次取整计。 */
    private static Instant capacityTo(Instant start, List<MatchItem> inputs) {
        long span = 0;
        for (var input : inputs) {
            long longest = input.duration().minutes();
            for (var rule : input.rules()) {
                longest = Math.max(longest, (long) rule.offsetMin() + rule.durationMin());
            }
            span += input.request().qty() * (input.duration().bufferBeforeMin() + longest
                    + input.duration().bufferAfterMin() + 10L);
        }
        return start.plus(span + 5, ChronoUnit.MINUTES);
    }

    private Map<String, Integer> occupied(List<BeautyBooking.Fact> pool,
            List<BeautyBooking.Capacity> capacities, BucketBudget budget) {
        Map<String, String> identities = pool.stream().collect(Collectors.toMap(
                BeautyBooking.Fact::resourceNo, AppointmentMatching::canonical));
        Map<String, Integer> occupied = new HashMap<>();
        for (var capacity : capacities) {
            var identity = identities.get(capacity.resourceNo());
            if (identity == null) { continue; }
            for (long bucket = floor(capacity.from()); bucket < capacity.to().getEpochSecond(); bucket += 300) {
                budget.take();
                // Aliases report the same canonical STAFF usage, so merge conservatively without double counting.
                occupied.merge(identity + ":" + bucket, capacity.used(), Math::max);
            }
        }
        return occupied;
    }

    private static String canonical(BeautyBooking.Fact resource) {
        return resource.type() == BeautyBooking.Type.STAFF
                ? "STAFF:" + resource.personnelNo() : "RESOURCE:" + resource.resourceNo();
    }

    /** Bound materialization as well as search; large valid requests remain explicitly undecided. */
    private static final class BucketBudget {
        private int used;
        void take() {
            if (++used > PREPARATION_BUCKET_BUDGET) { throw new IncompleteSearch(); }
        }
    }

    private record MatchItem(AppointmentItemReq request, String goodsNo, String definitionVersionNo,
            long priceMinor, PublishServiceDefinitionVersionReq.Duration duration, Long goodsRevision,
            Long skuRevision, List<WorkOrderRequirementVO> rules) { }
    private record Bucket(String key, int remaining) { }
    private record Choice(BeautyBooking.Fact resource, List<Bucket> buckets) { }
    private record Slot(String line, String requirement, String goods, String sku, int unit, Instant from, Instant to,
            List<Choice> choices) { }
    private static long floor(Instant value) { return Math.floorDiv(value.getEpochSecond(), 300) * 300; }
    private static Instant ceil(Instant value) {
        return Instant.ofEpochSecond(Math.floorDiv(value.getEpochSecond() + 299, 300) * 300);
    }
    private void bad() { throw BizException.of(ErrorCode.BAD_REQUEST); }
    /** A bounded search cannot claim that unexamined candidates do not exist. */
    public static final class IncompleteSearch extends RuntimeException { }
    /**
     * 一版安排。{@code requestedPersonnelNo} 是顾客指定的技师——自己在顾客端选的，或店里代他标明的；没指定为空。店里只说
     * 「由谁做」的是安排，在 assignments 里。{@code requestedByItem} 是按项指定的（预约项目号 → 技师），没有的项目看整单的。
     */
    public record Snapshot(List<AppointmentPlanItemVO> items, List<AppointmentAssignmentVO> assignments,
            long priceMinor, PublishStorePolicyVersionReq.CancellationRule cancelRule, String requestedPersonnelNo,
            @JsonInclude(JsonInclude.Include.NON_EMPTY) Map<String, String> requestedByItem) {
        public Snapshot {
            // 保持先后，写进快照的内容才固定
            requestedByItem = requestedByItem == null ? Map.of()
                    : Collections.unmodifiableMap(new LinkedHashMap<>(requestedByItem));
        }

        /** 顾客给这一项指定的技师；没指定为空。 */
        public String requestedFor(String appointmentItemNo) {
            return requestedByItem.getOrDefault(appointmentItemNo, requestedPersonnelNo);
        }
    }
    public record Matched(Scope scope, String policyVersionNo, OffsetDateTime startAt, OffsetDateTime endAt,
            String plan, Snapshot snapshot, boolean complete) { }
}
