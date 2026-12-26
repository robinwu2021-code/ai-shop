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
import ai.neargo.shop.beauty.dto.ServiceSalesVO;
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
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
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
        return match(scope, publicOnly, requested, specified, requestedPerson, startAt, replacement, false);
    }
    /** @param zeroPriceAllowed 标价 0 元的也排：这次本来就不收钱，或已经收过了 */
    public Matched match(Scope scope, boolean publicOnly, List<AppointmentItemReq> requested,
            List<AppointmentAssignmentReq> specified, String requestedPerson, OffsetDateTime startAt,
            BeautyBooking.Target replacement, boolean zeroPriceAllowed) {
        try {
            return matchComplete(scope, publicOnly, requested, specified, requestedPerson, startAt, replacement,
                    zeroPriceAllowed);
        }
        catch (IncompleteSearch incomplete) { throw BeautyReasons.of(ErrorCode.BEAUTY_SEARCH_INCOMPLETE); }
    }
    /**
     * 同一批服务连着试多个开始时间（可约查询）：门店规则与服务资料只读一次，占用逐个时段算。
     * 标价 0 元的只拦顾客的新约；店员查、改约查分不出是不是免费补做或已付的，由试算拦。
     */
    public Search search(Scope scope, boolean publicOnly, List<AppointmentItemReq> requested,
            List<AppointmentAssignmentReq> specified, String requestedPerson, BeautyBooking.Target replacement) {
        return new Search(scope, publicOnly, loadInputs(scope, requested, !publicOnly || replacement != null),
                explicit(specified), requestedPerson, replacement,
                catalog.getPublicStore(scope.storeNo()));
    }

    /** 见 {@link #search}。 */
    public final class Search {
        private final Scope scope;
        private final boolean publicOnly;
        private final List<MatchItem> inputs;
        private final List<AppointmentAssignmentReq> specified;
        private final String requestedPerson;
        private final BeautyBooking.Target replacement;
        private final PublicStoreVO store;

        private Search(Scope scope, boolean publicOnly, List<MatchItem> inputs,
                List<AppointmentAssignmentReq> specified, String requestedPerson, BeautyBooking.Target replacement,
                PublicStoreVO store) {
            this.scope = scope;
            this.publicOnly = publicOnly;
            this.inputs = inputs;
            this.specified = specified;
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
                return allocatePlan(scope, publicOnly, inputs, specified, requestedPerson, startAt, replacement,
                        store.policyVersionNo(), store.policy().cancelRule(), false, false);
            } catch (IncompleteSearch incomplete) { throw BeautyReasons.of(ErrorCode.BEAUTY_SEARCH_INCOMPLETE); }
        }
    }

    /** 按项指派：没给是空表，最多 30 条、不能重复。 */
    private List<AppointmentAssignmentReq> explicit(List<AppointmentAssignmentReq> specified) {
        if (specified == null) { return List.of(); }
        if (specified.size() > 30 || new HashSet<>(specified).size() != specified.size()) { bad(); }
        return List.copyOf(specified);
    }

    private static boolean onGrid(OffsetDateTime startAt) {
        return startAt.getNano() == 0 && Math.floorMod(startAt.toEpochSecond(), 300) == 0;
    }

    private static boolean tooFar(OffsetDateTime startAt, PublicStoreVO store) {
        return startAt.toInstant().isAfter(Instant.now().plus(store.policy().bookingAheadDays(), ChronoUnit.DAYS));
    }

    private Matched matchComplete(Scope scope, boolean publicOnly, List<AppointmentItemReq> requested,
            List<AppointmentAssignmentReq> specified, String requestedPerson, OffsetDateTime startAt,
            BeautyBooking.Target replacement, boolean zeroPriceAllowed) {
        if (requested == null || requested.isEmpty() || requested.size() > 10 || startAt == null
                || !onGrid(startAt)) { bad(); }
        if (!startAt.toInstant().isAfter(Instant.now())) { past(); }
        specified = explicit(specified);
        var store = catalog.getPublicStore(scope.storeNo());
        if (tooFar(startAt, store)) { bad(); }
        var inputs = loadInputs(scope, requested, zeroPriceAllowed);
        return allocatePlan(scope, publicOnly, inputs, specified, requestedPerson, startAt, replacement,
                store.policyVersionNo(), store.policy().cancelRule(), false, false);
    }
    /** 新约、改约、现场开单、加项都从这里取项目，标价 0 元的在这里拦（5.56）；到店后重排用约好时的内容，不走这里。 */
    private List<MatchItem> loadInputs(Scope scope, List<AppointmentItemReq> requested, boolean zeroPriceAllowed) {
        List<MatchItem> inputs = new ArrayList<>();
        int count = 0;
        for (var item : requested) {
            if (item == null || item.qty() < 1 || item.qty() > 10 || (count += item.qty()) > 10) { bad(); }
            var product = catalog.getPublicService(item.skuNo(), new ServiceDetailQuery(scope.storeNo()));
            var observed = stores.getObject().service(scope.storeNo(), item.skuNo());
            requireUnchanged(observed.goodsRevision() != null && observed.skuRevision() != null
                    && observed.goodsRevision() >= 0 && observed.skuRevision() >= 0
                    && scope.entityNo().equals(observed.store().entityNo())
                    && scope.storeNo().equals(observed.store().storeNo()) && item.skuNo().equals(observed.skuNo())
                    && product.goodsNo().equals(observed.goodsNo()) && product.priceMinor() == observed.priceMinor()
                    && product.duration().minutes() == observed.durationMin());
            if (product.priceMinor() == 0 && !zeroPriceAllowed) {
                throw BeautyReasons.conflict(BeautyReasons.SERVICE_PRICE_ZERO);
            }
            var definition = definitions.byVersion(scope.entityNo(), scope.storeNo(), item.skuNo(),
                    product.definitionVersionNo());
            requireUnchanged(definition != null);
            var rules = definition.requirements();
            if (rules.isEmpty() || rules.size() > 30) { bad(); }
            inputs.add(new MatchItem(item, product.goodsNo(), product.definitionVersionNo(), product.priceMinor(),
                    new PublishServiceDefinitionVersionReq.Duration(product.duration().minutes(),
                            product.duration().bufferBeforeMin(), product.duration().bufferAfterMin()),
                    observed.goodsRevision(), observed.skuRevision(), rules, product.sales()));
        }
        return inputs;
    }
    /** Uses every raw resource offset before choosing a service grid; allocation stays in the existing engine. */
    public Matched matchWalkIn(Scope scope, List<AppointmentItemReq> requested,
            List<AppointmentAssignmentReq> specified, String requestedPerson, OffsetDateTime requestedStart, Instant at) {
        var store = catalog.getPublicStore(scope.storeNo());
        var inputs = loadInputs(scope, requested, false);
        var selected = requestedStart == null ? firstStart(inputs, at)
                : requestedStart.withOffsetSameInstant(ZoneOffset.UTC);
        requireStart(selected, at, store);
        specified = explicit(specified);
        return allocateFuture(scope, inputs, specified, requestedPerson, selected, store);
    }

    /**
     * 到店后加一项（TDD-美业加项撤单与排班维护）：{@code personnelNo} 为空时谁有空谁做；没给开始时间就从 {@code notBefore}
     * 起找第一个五分钟格，资源的准备时间也算在它之后。排不出冲突，不换别的时间。
     */
    public Matched matchAddition(Scope scope, String skuNo, String personnelNo, OffsetDateTime requestedStart,
            Instant notBefore, Instant at) {
        var store = catalog.getPublicStore(scope.storeNo());
        var inputs = loadInputs(scope, List.of(new AppointmentItemReq(skuNo, 1)), false);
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
            AppointmentPersistence.require(item.goodsNo().equals(current.goodsNo()) && item.goodsNo().equals(observed.goodsNo())
                    && scope.entityNo().equals(observed.store().entityNo())
                    && scope.storeNo().equals(observed.store().storeNo()) && item.skuNo().equals(observed.skuNo()));
            inputs.add(new MatchItem(new AppointmentItemReq(item.skuNo(), item.qty()), item.goodsNo(),
                    item.definitionVersionNo(), item.priceMinor(), new PublishServiceDefinitionVersionReq.Duration(
                            definition.durationMin(), definition.bufferBeforeMin(), definition.bufferAfterMin()),
                    observed.goodsRevision(), observed.skuRevision(), definition.requirements(), current.sales()));
        }
        try { return allocatePlan(scope, false, inputs, List.copyOf(specified), null, startAt, replacement,
                frozen.policyVersionNo(), frozen.cancelRule(), true, true); }
        catch (IncompleteSearch incomplete) { throw BeautyReasons.of(ErrorCode.BEAUTY_SEARCH_INCOMPLETE); }
    }
    private Matched allocatePlan(Scope scope, boolean publicOnly, List<MatchItem> inputs,
            List<AppointmentAssignmentReq> specified, String requestedPerson, OffsetDateTime startAt,
            BeautyBooking.Target replacement, String policyVersion,
            PublishStorePolicyVersionReq.CancellationRule cancelRule, boolean frozen, boolean strictFuture) {
        // 售卖时段管的是到店时间；新约、改约、现场开单、加项、到店后重排都经过这里
        if (inputs.stream().anyMatch(input -> !input.sales().saleableAt(startAt.toInstant()))) {
            throw BeautyReasons.conflict(BeautyReasons.OUTSIDE_SALE_HOURS);
        }
        var local = new BeautyBooking.Scope(scope.tenantNo(), scope.entityNo(), scope.storeNo());
        // STAFF 在本店有多条有效任职时引擎各给一行：同一资源只留一行
        Set<String> seen = new HashSet<>();
        var pool = booking.candidates(local, publicOnly, startAt.toInstant(), 50).stream()
                .sorted(Comparator.comparing(BeautyBooking.Fact::resourceNo))
                .filter(fact -> seen.add(fact.resourceNo())).toList();
        if (pool.isEmpty()) { throw BeautyReasons.conflict(BeautyReasons.RESOURCE_UNAVAILABLE); }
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
        Set<Integer> consumed = new HashSet<>();
        Instant cursor = startAt.toInstant();
        Instant lastServiceEnd = cursor;
        long price = 0;
        for (int itemIndex = 0; itemIndex < inputs.size(); itemIndex++) {
            var product = inputs.get(itemIndex);
            var item = product.request();
            var rules = product.rules();
            // 这一项顾客指定了人就按他，没有才看整单的
            String asked = item.requestedPersonnelNo() == null ? requestedPerson : item.requestedPersonnelNo();
            for (int repetition = 0; repetition < item.qty(); repetition++) {
                String line = BizKey.next("BTAI");
                Instant serviceStart = items.isEmpty() ? cursor
                        : ceil(cursor.plus(product.duration().bufferBeforeMin(), ChronoUnit.MINUTES));
                lastServiceEnd = serviceStart.plus(product.duration().minutes(), ChronoUnit.MINUTES);
                items.add(new AppointmentPlanItemVO(line, item.skuNo(), product.goodsNo(),
                        product.definitionVersionNo(), 1, product.priceMinor(), product.duration().minutes(),
                        serviceStart.atOffset(ZoneOffset.UTC), lastServiceEnd.atOffset(ZoneOffset.UTC),
                        product.goodsRevision(), product.skuRevision(), item.requestedPersonnelNo()));
                price = Math.addExact(price, product.priceMinor());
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
                        String person = explicit == null ? asked : explicit.personnelNo();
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
                        slots.add(new Slot(line, rule.requirementNo(), rule.skillGoodsNo(), item.skuNo(), n,
                                a, b, choices));
                    }
                }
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
                new Snapshot(items, assignments, price, cancelRule, requestedPerson),
                pool.size() < 50);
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
            throw BeautyReasons.conflict(BeautyReasons.RESOURCE_UNAVAILABLE);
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
            Long skuRevision, List<WorkOrderRequirementVO> rules, ServiceSalesVO sales) { }
    private record Bucket(String key, int remaining) { }
    private record Choice(BeautyBooking.Fact resource, List<Bucket> buckets) { }
    private record Slot(String line, String requirement, String goods, String sku, int unit, Instant from, Instant to,
            List<Choice> choices) { }
    private static long floor(Instant value) { return Math.floorDiv(value.getEpochSecond(), 300) * 300; }
    private static Instant ceil(Instant value) {
        return Instant.ofEpochSecond(Math.floorDiv(value.getEpochSecond() + 299, 300) * 300);
    }
    /** 同一个项目前后读到的对不上：读的途中改过，重来一次就好。 */
    private static void requireUnchanged(boolean same) {
        if (!same) { throw BeautyReasons.conflict(BeautyReasons.SERVICE_CHANGED); }
    }
    private void past() { throw BeautyReasons.of(ErrorCode.BAD_REQUEST, BeautyReasons.PLAN_START_IN_PAST); }
    private void bad() { throw BizException.of(ErrorCode.BAD_REQUEST); }
    /** A bounded search cannot claim that unexamined candidates do not exist. */
    public static final class IncompleteSearch extends RuntimeException { }
    /**
     * 一版安排。{@code requestedPersonnelNo} 是顾客指定的技师——自己在顾客端选的，或店里代他标明的；没指定为空。店里只说
     * 「由谁做」的是安排，在 assignments 里。按项说的在各个 items 上，优先于这里的整单那一个。
     *
     * @param designationStated 店里改约时说了顾客指定全按这次的；其余情况为空
     */
    public record Snapshot(List<AppointmentPlanItemVO> items, List<AppointmentAssignmentVO> assignments,
            long priceMinor, PublishStorePolicyVersionReq.CancellationRule cancelRule, String requestedPersonnelNo,
            @JsonInclude(JsonInclude.Include.NON_NULL) Boolean designationStated) {
        public Snapshot(List<AppointmentPlanItemVO> items, List<AppointmentAssignmentVO> assignments, long priceMinor,
                PublishStorePolicyVersionReq.CancellationRule cancelRule, String requestedPersonnelNo) {
            this(items, assignments, priceMinor, cancelRule, requestedPersonnelNo, null);
        }

        /** 门店让不让顾客自己取消，现在过没过免费取消的时间。 */
        boolean customerMayCancel(LocalDateTime startAt, LocalDateTime now) {
            return cancelRule.allowCustomerCancel() && now.isBefore(cancelUntil(startAt));
        }

        /** 免费取消到什么时候为止，不含这一刻。 */
        LocalDateTime cancelUntil(LocalDateTime startAt) {
            return startAt.minusMinutes(cancelRule.freeCancelBeforeMinutes());
        }
    }
    public record Matched(Scope scope, String policyVersionNo, OffsetDateTime startAt, OffsetDateTime endAt,
            String plan, Snapshot snapshot, boolean complete) {
        /** 顾客指定全按这次说的，不沿用原来的。 */
        Matched designationStated() {
            return new Matched(scope, policyVersionNo, startAt, endAt, plan, new Snapshot(snapshot.items(),
                    snapshot.assignments(), snapshot.priceMinor(), snapshot.cancelRule(),
                    snapshot.requestedPersonnelNo(), true), complete);
        }
    }
}
