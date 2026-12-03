package ai.neargo.shop.merchant.booking.policy;

import ai.neargo.shop.merchant.booking.entity.MchResource;
import ai.neargo.shop.merchant.dto.ResourceCommandScopeRow;
import ai.neargo.shop.merchant.dto.ResourceFactRow;
import ai.neargo.shop.merchant.dto.ScheduleRuleFactRow;
import ai.neargo.shop.merchant.dto.ScheduleRuleResourceRow;
import ai.neargo.shop.spi.personnel.StaffEmploymentFactsPort;
import ai.neargo.shop.spi.personnel.StaffEmploymentFactsPort.Employment;
import ai.neargo.shop.spi.personnel.StaffEmploymentFactsPort.EmploymentQuery;
import ai.neargo.shop.spi.personnel.StaffEmploymentFactsPort.OwnerFacts;
import ai.neargo.shop.spi.personnel.StaffEmploymentFactsPort.StoreFact;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import org.springframework.stereotype.Component;

/**
 * 预约资源与平台主体、门店、任职的应用层联表（TDD-预约资源改走平台接口 §2.1）。
 *
 * <p>门店交易库只查 {@code rsv_*}；原来 SQL 里联平台表的条件原样搬到这里，经 {@link StaffEmploymentFactsPort} 读平台。
 * 一条任职一行的多重性保留，重叠任职照样交给调用方拒绝。
 */
@Component
public class RsvPlatformJoin {
    private static final Set<String> PHYSICAL = Set.of("ROOM", "SEAT", "DEVICE");
    private static final int PERSONNEL_BATCH = 500;
    private static final int STORE_BATCH = 50;

    private final StaffEmploymentFactsPort platform;

    public RsvPlatformJoin(StaffEmploymentFactsPort platform) {
        this.platform = platform;
    }

    /** 原 {@code MchStoreMapper.selectActiveScope}：主体在用、门店未删且接单才返回范围，否则 {@code null}。 */
    public ResourceCommandScopeRow activeScope(String tenant, String entity, String store) {
        return liveForOrders(owner(tenant, entity, Set.of(store)), store)
                ? new ResourceCommandScopeRow(tenant, entity, store) : null;
    }

    /** 原 {@code ResourceMapper.selectEffectiveFacts}：{@code at} 时刻在本店有效的资源，STAFF 每条有效任职一行。 */
    public List<ResourceFactRow> effectiveFacts(String tenant, String entity, String store, List<MchResource> rows,
            LocalDateTime at) {
        if (rows.isEmpty() || !liveForOrders(owner(tenant, entity, Set.of(store)), store)) {
            return List.of();
        }
        var employed = activeAt(tenant, entity, store, staffOf(rows), at);
        record Keyed(ResourceFactRow row, String assignmentNo) {
        }
        var result = new ArrayList<Keyed>();
        for (var r : rows) {
            if ("STAFF".equals(r.getResourceType())) {
                for (var a : employed.getOrDefault(r.getPersonnelNo(), List.of())) {
                    result.add(new Keyed(new ResourceFactRow(r.getResourceNo(), "STAFF", null, r.getPersonnelNo(),
                            r.getName(), r.getCapacity(), r.getOpenOccupationNo() != null, tenant, entity, store),
                            a.assignmentNo()));
                }
            } else if (PHYSICAL.contains(r.getResourceType()) && store.equals(r.getStoreNo())) {
                result.add(new Keyed(new ResourceFactRow(r.getResourceNo(), r.getResourceType(), store, null,
                        r.getName(), r.getCapacity(), r.getOpenOccupationNo() != null, tenant, entity, store), ""));
            }
        }
        result.sort(Comparator.comparing((Keyed k) -> k.row().resourceNo()).thenComparing(Keyed::assignmentNo));
        return result.stream().limit(201).map(Keyed::row).toList();
    }

    /** 原 {@code ResourceMapper.selectCandidateIds}：本店可约资源编号，按编号排序截 {@code limit}。 */
    public List<String> candidateIds(String tenant, String entity, String store, List<MchResource> rows,
            LocalDateTime at, boolean publicOnly, int limit) {
        if (rows.isEmpty() || !liveForOrders(owner(tenant, entity, Set.of(store)), store)) {
            return List.of();
        }
        var employed = activeAt(tenant, entity, store, staffOf(rows), at);
        var ids = new TreeSet<String>();
        for (var r : rows) {
            if (PHYSICAL.contains(r.getResourceType()) && store.equals(r.getStoreNo())) {
                ids.add(r.getResourceNo());
            } else if ("STAFF".equals(r.getResourceType())
                    && employed.getOrDefault(r.getPersonnelNo(), List.of()).stream()
                            .anyMatch(a -> !publicOnly || a.publicVisible())) {
                ids.add(r.getResourceNo());
            }
        }
        return ids.stream().limit(limit).toList();
    }

    /** 原 {@code ScheduleRuleMapper.selectWindowRules}：规则 × 资源 × （STAFF 时）规则门店里与区间相交的任职。 */
    public List<ScheduleRuleFactRow> windowRules(String tenant, String entity, String requestedStore,
            List<ScheduleRuleResourceRow> rows, LocalDateTime from, LocalDateTime until) {
        if (rows.isEmpty()) {
            return List.of();
        }
        var stores = new LinkedHashSet<String>();
        stores.add(requestedStore);
        rows.forEach(row -> stores.add(row.ruleStoreNo()));
        var owner = owner(tenant, entity, stores);
        var requested = owner.stores().get(requestedStore);
        if (!owner.entityActive() || requested == null || !"ACTIVE".equals(requested.status())) {
            return List.of();
        }
        var staffStores = new LinkedHashSet<String>();
        var staff = new LinkedHashSet<String>();
        for (var row : rows) {
            if ("STAFF".equals(row.resourceType())) {
                staff.add(row.personnelNo());
                staffStores.add(row.ruleStoreNo());
            }
        }
        Map<String, List<Employment>> employed = new HashMap<>();
        for (var e : employments(tenant, entity, staff, staffStores, from, until)) {
            if ("ACTIVE".equals(e.personnelStatus()) && "ACTIVE".equals(e.status())
                    && overlaps(e, from, until)) {
                employed.computeIfAbsent(e.personnelNo() + "/" + e.storeNo(), key -> new ArrayList<>()).add(e);
            }
        }
        var result = new ArrayList<ScheduleRuleFactRow>();
        for (var row : rows) {
            if (!liveForOrders(owner, row.ruleStoreNo())) {
                continue;
            }
            if ("STAFF".equals(row.resourceType())) {
                for (var a : employed.getOrDefault(row.personnelNo() + "/" + row.ruleStoreNo(), List.of())) {
                    result.add(rule(row, requestedStore, true, a.assignmentNo(), local(a.validFrom()),
                            local(a.validTo())));
                }
            } else if (PHYSICAL.contains(row.resourceType()) && row.ruleStoreNo().equals(row.resourceStoreNo())
                    && row.ruleStoreNo().equals(requestedStore)) {
                result.add(rule(row, requestedStore, false, null, null, null));
            }
        }
        result.sort(Comparator.comparing(ScheduleRuleFactRow::resourceNo).thenComparing(ScheduleRuleFactRow::ruleNo)
                .thenComparing(ScheduleRuleFactRow::assignmentNo, Comparator.nullsFirst(Comparator.naturalOrder())));
        return result;
    }

    /** 原 {@code listResources} 的 exists 子查询：本店任职 ACTIVE、未结束（不看起始、不看人员状态）的人员。 */
    public Set<String> storeStaff(String tenant, String entity, String store, Collection<String> personnelNos,
            LocalDateTime now) {
        var result = new TreeSet<String>();
        for (var e : employments(tenant, entity, new LinkedHashSet<>(personnelNos), Set.of(store), now, null)) {
            if ("ACTIVE".equals(e.status()) && store.equals(e.storeNo())
                    && (e.validTo() == null || local(e.validTo()).isAfter(now))) {
                result.add(e.personnelNo());
            }
        }
        return result;
    }

    /** 一名人员在本店的全部未删任职（不限区间、不筛状态），人员已删则为空。 */
    public List<Employment> employmentsInStore(String tenant, String entity, String store, String personnelNo) {
        return employments(tenant, entity, Set.of(personnelNo), Set.of(store), null, null);
    }

    // ---- 内部 ----

    private Map<String, List<Employment>> activeAt(String tenant, String entity, String store, Set<String> staff,
            LocalDateTime at) {
        Map<String, List<Employment>> employed = new HashMap<>();
        for (var e : employments(tenant, entity, staff, Set.of(store), at, null)) {
            if ("ACTIVE".equals(e.personnelStatus()) && "ACTIVE".equals(e.status()) && store.equals(e.storeNo())
                    && !local(e.validFrom()).isAfter(at) && (e.validTo() == null || local(e.validTo()).isAfter(at))) {
                employed.computeIfAbsent(e.personnelNo(), key -> new ArrayList<>()).add(e);
            }
        }
        employed.values().forEach(list -> list.sort(Comparator.comparing(Employment::assignmentNo)));
        return employed;
    }

    private List<Employment> employments(String tenant, String entity, Set<String> personnel, Set<String> stores,
            LocalDateTime from, LocalDateTime until) {
        if (personnel.isEmpty() || stores.isEmpty()) {
            return List.of();
        }
        var result = new ArrayList<Employment>();
        for (var people : chunks(personnel, PERSONNEL_BATCH)) {
            for (var storeBatch : chunks(stores, STORE_BATCH)) {
                result.addAll(platform.employments(new EmploymentQuery(tenant, entity, Set.copyOf(people),
                        Set.copyOf(storeBatch), instant(from), instant(until))));
            }
        }
        return result;
    }

    private OwnerFacts owner(String tenant, String entity, Set<String> stores) {
        boolean active = true;
        var facts = new HashMap<String, StoreFact>();
        for (var batch : chunks(stores, STORE_BATCH)) {
            var owner = platform.owner(tenant, entity, Set.copyOf(batch));
            active &= owner.entityActive();
            facts.putAll(owner.stores());
        }
        return new OwnerFacts(active, facts);
    }

    private static boolean liveForOrders(OwnerFacts owner, String store) {
        var fact = owner.stores().get(store);
        return owner.entityActive() && fact != null && fact.acceptingOrders();
    }

    private static boolean overlaps(Employment e, LocalDateTime from, LocalDateTime until) {
        return local(e.validFrom()).isBefore(until) && (e.validTo() == null || local(e.validTo()).isAfter(from));
    }

    private static Set<String> staffOf(List<MchResource> rows) {
        var staff = new LinkedHashSet<String>();
        rows.stream().filter(r -> "STAFF".equals(r.getResourceType())).map(MchResource::getPersonnelNo)
                .filter(Objects::nonNull).forEach(staff::add);
        return staff;
    }

    private static ScheduleRuleFactRow rule(ScheduleRuleResourceRow row, String requestedStore, boolean staff,
            String assignmentNo, LocalDateTime from, LocalDateTime to) {
        return new ScheduleRuleFactRow(row.ruleNo(), row.resourceNo(), row.ruleStoreNo(), requestedStore,
                row.timezone(), row.weekdayMask(), row.startMinute(), row.endMinute(), row.endDayOffset(),
                row.validFrom(), row.validTo(), staff, assignmentNo, from, to);
    }

    private static <T> List<List<T>> chunks(Collection<T> values, int size) {
        var all = new ArrayList<>(values);
        var result = new ArrayList<List<T>>();
        for (int i = 0; i < all.size(); i += size) {
            result.add(all.subList(i, Math.min(all.size(), i + size)));
        }
        return result;
    }

    private static Instant instant(LocalDateTime value) {
        return value == null ? null : value.toInstant(ZoneOffset.UTC);
    }

    private static LocalDateTime local(Instant value) {
        return value == null ? null : LocalDateTime.ofInstant(value, ZoneOffset.UTC);
    }
}
