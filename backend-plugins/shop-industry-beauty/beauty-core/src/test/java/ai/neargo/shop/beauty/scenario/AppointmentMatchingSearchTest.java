package ai.neargo.shop.beauty.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ai.neargo.shop.beauty.dto.AppointmentAssignmentReq;
import ai.neargo.shop.beauty.dto.AppointmentItemReq;
import ai.neargo.shop.beauty.dto.PublicAvailabilityQuery;
import ai.neargo.shop.beauty.dto.PublicServiceVO;
import ai.neargo.shop.beauty.dto.PublicStoreVO;
import ai.neargo.shop.beauty.dto.PublishServiceDefinitionVersionReq;
import ai.neargo.shop.beauty.dto.PublishStorePolicyVersionReq;
import ai.neargo.shop.beauty.dto.ServiceSalesVO;
import ai.neargo.shop.beauty.dto.WorkOrderRequirementVO;
import ai.neargo.shop.beauty.service.impl.ServiceDefinitions;
import ai.neargo.shop.beauty.mapper.BeautyMappers;
import ai.neargo.shop.beauty.service.ServiceCatalogQueryService;
import ai.neargo.shop.beauty.service.impl.AppointmentAvailabilityServiceImpl;
import ai.neargo.shop.beauty.service.impl.AppointmentMatching;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.personnel.PersonnelFactsPort;
import ai.neargo.shop.spi.product.ServiceCatalogFactsPort;
import ai.neargo.shop.spi.product.StoreSalesCatalogPort;
import ai.neargo.shop.beauty.booking.BeautyBooking;
import ai.neargo.shop.beauty.booking.policy.ResourcePlanContract;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Real matching/availability with bounded external fact fixtures, never an owner admission substitute. */
class AppointmentMatchingSearchTest {
    private final OffsetDateTime at = OffsetDateTime.now(ZoneOffset.UTC).plusDays(1)
            .withHour(10).withMinute(0).withSecond(0).withNano(0);
    private final List<AppointmentItemReq> items = List.of(new AppointmentItemReq("SKU", 1));
    private final BeautyBooking.Scope scope = new BeautyBooking.Scope("MAIN", "E", "S");
    private final AtomicInteger reads = new AtomicInteger();

    @Test
    void flexibleShortRoleIsReassignedSoAutomaticPreviewAndPublicSlotRemainAvailable() {
        var matching = asymmetric();
        var result = matching.match(scope, true, items, List.of(), null, at);
        assertThat(result.complete()).isTrue();
        assertThat(result.snapshot().assignments()).extracting(a -> a.personnelNo()).containsExactly("P2", "P1");
        assertThat(ResourcePlanContract.decode(result.plan()).demands()).hasSize(2);
        // Candidate, personnel, schedule and capacity are read once, independent of search nodes.
        assertThat(reads.get()).isEqualTo(4);
        var search = new AppointmentAvailabilityServiceImpl(null, matching, null, null).queryPublicAvailability(
                new PublicAvailabilityQuery("S", items, at, at.plusMinutes(5)));
        assertThat(search.complete()).isTrue();
        assertThat(search.candidates()).hasSize(1);
    }

    @Test
    void partiallySpecifiedLongRoleStaysFixedWhileEarlierAutomaticChoiceBacktracks() {
        var result = asymmetric().match(scope, false, items,
                List.of(new AppointmentAssignmentReq(0, "B", "R1", "P1")), null, at);
        assertThat(result.snapshot().assignments()).extracting(a -> a.resourceNo()).containsExactly("R2", "R1");
    }

    /** 一项要两位一起做：指定的人做他能做的那个位置，另一位照常排；别的位置只有他会时不占错。 */
    @Test
    void personOfOneItemTakesOnlyOnePlace() {
        for (String person : List.of("P1", "P2")) {
            var result = asymmetric().match(scope, false, List.of(new AppointmentItemReq("SKU", 1, person)),
                    List.of(), null, at);
            assertThat(result.snapshot().assignments()).extracting(a -> a.personnelNo()).containsExactly("P2", "P1");
            assertThat(result.snapshot().requestedFor(result.snapshot().items().getFirst().appointmentItemNo()))
                    .isEqualTo(person);
        }
    }

    /** 每一项各指定一位；没指定的看整单的。指定的人做不了就没有时段，也不换人。 */
    @Test
    void everyItemMayNameItsOwnPerson() {
        var matching = fixture(List.of(staff("R1", "P1"), staff("R2", "P2")),
                List.of(rule("A", "STAFF", 1, 60)), List.of(240, 240));
        var each = List.of(new AppointmentItemReq("SKU", 1, "P2"), new AppointmentItemReq("SKU", 1));
        var result = matching.match(scope, false, each, List.of(), "P1", at);
        assertThat(result.snapshot().assignments()).extracting(a -> a.personnelNo()).containsExactly("P2", "P1");
        assertThat(result.snapshot().items()).extracting(i -> result.snapshot().requestedFor(i.appointmentItemNo()))
                .containsExactly("P2", "P1");

        var nobody = new AppointmentAvailabilityServiceImpl(null, matching, null, null).queryPublicAvailability(
                new PublicAvailabilityQuery("S", List.of(new AppointmentItemReq("SKU", 1, "P9")), at,
                        at.plusMinutes(5)));
        assertThat(nobody.candidates()).isEmpty();
        assertThat(nobody.complete()).isTrue();
    }

    /** 店里说了由谁做就按说的排，顾客指定的人只记下来。 */
    @Test
    void arrangementWinsOverThePersonOfTheItem() {
        var matching = fixture(List.of(staff("R1", "P1"), staff("R2", "P2")),
                List.of(rule("A", "STAFF", 1, 60)), List.of(60, 60));
        var result = matching.match(scope, false, List.of(new AppointmentItemReq("SKU", 1, "P2")),
                List.of(new AppointmentAssignmentReq(0, "A", null, "P1")), null, at);
        assertThat(result.snapshot().assignments()).extracting(a -> a.personnelNo()).containsExactly("P1");
        assertThat(result.snapshot().requestedByItem()).containsValue("P2");
    }

    @Test
    void impossibleFixedShortRoleIsConflictAndNotSilentlyReassigned() {
        assertError(asymmetric(), List.of(new AppointmentAssignmentReq(0, "A", "R1", "P1")), ErrorCode.CONFLICT);
    }

    @Test
    void exhaustiveSmallImpossibleSearchReturnsCompleteEmptyAvailability() {
        var matching = fixture(List.of(staff("R1", "P1")), List.of(rule("A", "STAFF", 2, 60)), List.of(60));
        assertError(matching, List.of(), ErrorCode.CONFLICT);
        var result = new AppointmentAvailabilityServiceImpl(null, matching, null, null).queryPublicAvailability(
                new PublicAvailabilityQuery("S", items, at, at.plusMinutes(5)));
        assertThat(result.candidates()).isEmpty();
        assertThat(result.complete()).isTrue();
    }

    @Test
    void finiteChoiceBudgetCannotClaimAnExhaustiveConflict() {
        var resources = IntStream.rangeClosed(1, 9).mapToObj(i -> staff("R" + i, "P" + i)).toList();
        var matching = fixture(resources, List.of(rule("A", "STAFF", 10, 60)),
                IntStream.range(0, 9).mapToObj(i -> 60).toList());
        assertError(matching, List.of(), ErrorCode.BEAUTY_SEARCH_INCOMPLETE);
        var result = new AppointmentAvailabilityServiceImpl(null, matching, null, null).queryPublicAvailability(
                new PublicAvailabilityQuery("S", items, at, at.plusMinutes(5)));
        assertThat(result.complete()).isFalse();
        assertThat(result.candidates()).isEmpty();
        assertThat(reads.get()).isEqualTo(8);
    }

    @Test
    void largeLegalPhysicalQuantitiesReturnIncompleteBeforeExpandingExcessiveCandidateBuckets() {
        List<BeautyBooking.Fact> resources = new ArrayList<>();
        resources.add(staff("STAFF", "P1"));
        for (int i = 0; i < 48; i++) {
            resources.add(new BeautyBooking.Fact("ROOM" + i, BeautyBooking.Type.ROOM,
                    "S", null, "Room", 200, false, 0L));
        }
        var matching = fixture(resources, List.of(rule("A", "STAFF", 1, 60),
                rule("B", "ROOM", 100, 60), rule("C", "ROOM", 100, 60)),
                IntStream.range(0, 49).mapToObj(i -> 60).toList());
        assertError(matching, List.of(), ErrorCode.BEAUTY_SEARCH_INCOMPLETE);
        var result = new AppointmentAvailabilityServiceImpl(null, matching, null, null).queryPublicAvailability(
                new PublicAvailabilityQuery("S", items, at, at.plusMinutes(5)));
        assertThat(result.complete()).isFalse();
        assertThat(result.candidates()).isEmpty();
    }

    @Test
    void feasibleResultFromFiftyCandidatesRetainsIncompleteEnumerationFlag() {
        var resources = IntStream.rangeClosed(1, 50).mapToObj(i -> staff("R" + i, "P" + i)).toList();
        var result = fixture(resources, List.of(rule("A", "STAFF", 1, 60)),
                IntStream.range(0, 50).mapToObj(i -> 60).toList()).match(scope, true, items, List.of(), null, at);
        assertThat(result.snapshot().assignments()).hasSize(1);
        assertThat(result.complete()).isFalse();
    }

    @Test
    void aliasesForTheSameStaffCannotCreateCapacityAcrossDifferentRoles() {
        var matching = fixture(List.of(staff("R1", "P1"), staff("R2", "P1")),
                List.of(rule("A", "STAFF", 1, 60), rule("B", "STAFF", 1, 60)), List.of(60, 60));
        assertError(matching, List.of(), ErrorCode.CONFLICT);
    }

    @Test
    void existingOccupationOnAnotherStaffAliasCannotBeEvadedByFixedResource() {
        var matching = fixture(List.of(staff("R1", "P1"), staff("R2", "P1")),
                List.of(rule("A", "STAFF", 1, 60)), List.of(60, 60),
                List.of(new BeautyBooking.Capacity("R2", at.toInstant(),
                        at.plusMinutes(60).toInstant(), 1, 1)));
        assertError(matching, List.of(new AppointmentAssignmentReq(0, "A", "R1", "P1")), ErrorCode.CONFLICT);
    }

    @Test
    void physicalCapacityCanBeSharedAcrossDemandUnits() {
        var matching = fixture(List.of(new BeautyBooking.Fact("ROOM", BeautyBooking.Type.ROOM,
                "S", null, "Room", 2, false, 0L)), List.of(rule("A", "ROOM", 2, 60)), List.of(60));
        var result = matching.match(scope, false, items, List.of(), null, at);
        assertThat(result.snapshot().assignments()).extracting(a -> a.resourceNo()).containsExactly("ROOM", "ROOM");
    }

    @Test
    void repeatedPhysicalUnitsRetainCapacityAcrossItemsAndRejectExplicitDuplicates() {
        var resource = new BeautyBooking.Fact("ROOM", BeautyBooking.Type.ROOM,
                "S", null, "Room", 2, false, 0L);
        var matching = fixture(List.of(resource), List.of(rule("A", "ROOM", 2, 60)), List.of(120));
        var result = matching.match(scope, false, List.of(new AppointmentItemReq("SKU", 2)), List.of(), null, at);
        assertThat(result.snapshot().items()).hasSize(2);
        assertThat(result.snapshot().assignments()).hasSize(4);
        assertThat(ResourcePlanContract.decode(result.plan()).demands()).hasSize(4);
        assertThat(result.snapshot().items()).allSatisfy(item -> assertThat(result.snapshot().assignments().stream()
                .filter(a -> a.appointmentItemNo().equals(item.appointmentItemNo()))).hasSize(2));
        var assignment = new AppointmentAssignmentReq(0, "A", "ROOM", null);
        assertError(matching, List.of(assignment, assignment), ErrorCode.BAD_REQUEST);
        var occupied = fixture(List.of(resource), List.of(rule("A", "ROOM", 2, 60)), List.of(120),
                List.of(new BeautyBooking.Capacity("ROOM", at.toInstant(),
                        at.plusHours(2).toInstant(), 2, 1)));
        assertError(occupied, List.of(), ErrorCode.CONFLICT);
    }

    @Test
    void ordinaryExpandedQtyReusesOneExplicitSelection() {
        var resource = new BeautyBooking.Fact("ROOM", BeautyBooking.Type.ROOM,
                "S", null, "Room", 2, false, 0L);
        var matching = fixture(List.of(resource), List.of(rule("A", "ROOM", 2, 60)), List.of(120));
        var result = assertDoesNotThrow(() -> matching.match(scope, false,
                List.of(new AppointmentItemReq("SKU", 2)),
                List.of(new AppointmentAssignmentReq(0, "A", "ROOM", null)), null, at));
        assertThat(result.snapshot().items()).hasSize(2);
        assertThat(result.snapshot().assignments()).hasSize(4);
        assertThat(result.snapshot().assignments()).extracting(a -> a.resourceNo())
                .containsExactly("ROOM", "ROOM", "ROOM", "ROOM");
    }

    private AppointmentMatching asymmetric() {
        // The actual DTO validates this supported single-step, same-item 15/60-minute definition.
        new PublishServiceDefinitionVersionReq("SKU", 0L, new PublishServiceDefinitionVersionReq.Duration(60, 0, 0),
                List.of(new PublishServiceDefinitionVersionReq.Requirement("SHORT", "STAFF", "G", 1, 0, 0, 15,
                        "ANY_QUALIFIED"), new PublishServiceDefinitionVersionReq.Requirement("LONG", "STAFF", "G", 1,
                        0, 0, 60, "ANY_QUALIFIED")));
        return fixture(List.of(staff("R1", "P1"), staff("R2", "P2")),
                List.of(rule("A", "STAFF", 1, 15), rule("B", "STAFF", 1, 60)), List.of(60, 15));
    }

    private void assertError(AppointmentMatching matching, List<AppointmentAssignmentReq> specified, ErrorCode code) {
        assertThatThrownBy(() -> matching.match(scope, false, items, specified, null, at))
                .isInstanceOf(BizException.class).extracting(e -> ((BizException) e).errorCode()).isEqualTo(code);
    }

    private BeautyBooking.Fact staff(String resource, String person) {
        return new BeautyBooking.Fact(resource, BeautyBooking.Type.STAFF,
                null, person, person, 1, false, 0L);
    }

    private WorkOrderRequirementVO rule(String id, String type, int qty, int minutes) {
        return new WorkOrderRequirementVO(id, null, type, "STAFF".equals(type) ? "G" : null, qty, 0, 0, minutes,
                null);
    }

    private void read() {
        assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
        reads.incrementAndGet();
    }

    private AppointmentMatching fixture(List<BeautyBooking.Fact> resources,
            List<WorkOrderRequirementVO> requirements, List<Integer> minutes) {
        return fixture(resources, requirements, minutes, List.of());
    }

    private AppointmentMatching fixture(List<BeautyBooking.Fact> resources,
            List<WorkOrderRequirementVO> requirements, List<Integer> minutes,
            List<BeautyBooking.Capacity> capacities) {
        var policy = new PublishStorePolicyVersionReq.Policy(7,
                new PublishStorePolicyVersionReq.CancellationRule(0, true), Set.of("PREPAID_SINGLE"));
        var store = new PublicStoreVO("S", "store", null, "ACTIVE", "", "", "P", null, policy, null);
        var product = new PublicServiceVO("S", "SKU", "G", "service", null, 1000, "D",
                new PublishServiceDefinitionVersionReq.Duration(60, 0, 0), List.of(), store,
                new ServiceSalesVO("C", "GROUP", 0, "UTC", StoreSalesCatalogPort.SalesMode.UNRESTRICTED,
                        List.of(), true));
        var catalog = mock(ServiceCatalogQueryService.class);
        when(catalog.getPublicStore("S")).thenReturn(store);
        when(catalog.getPublicService(any(), any())).thenReturn(product);
        var facts = mock(ServiceCatalogFactsPort.class);
        var factStore = new ServiceCatalogFactsPort.Store("E", "S", "store", null, "ACTIVE", "", "", null);
        when(facts.store("S")).thenReturn(factStore);
        when(facts.service("S", "SKU")).thenReturn(new ServiceCatalogFactsPort.Service(factStore, "SKU", "G",
                "service", null, 1000, 60, 1L, 2L));
        PersonnelFactsPort personnel = q -> {
            read();
            return resources.stream().filter(r -> r.personnelNo() != null).map(r ->
                    new PersonnelFactsPort.PersonnelFact(r.personnelNo(), "A" + r.personnelNo(), "S", "Person", "L",
                            true, Instant.EPOCH, null, List.of("TECH"))).toList();
        };
        var booking = new ReadOnlyBooking(() -> { read(); return resources; }, () -> {
            read();
            return IntStream.range(0, resources.size()).mapToObj(i -> new BeautyBooking.Window(
                    resources.get(i).resourceNo(), "S", "A", at.toInstant(), at.plusMinutes(minutes.get(i)).toInstant(),
                    List.of("W" + i))).toList();
        }, () -> { read(); return capacities; });
        // 服务定义归商品域（TDD §2.8 P5）：匹配按版本经 ServiceDefinitions 取要求
        var rules = mock(ServiceDefinitions.class);
        when(rules.byVersion(any(), any(), any(), any())).thenReturn(new ServiceDefinitions.Snapshot("G", "S", "SKU", "1", 1, "ACTIVE",
                new PublishServiceDefinitionVersionReq.Duration(60, 0, 0), List.of(), requirements, ServiceDefinitions.STEPS,
                List.of(), "h", Instant.EPOCH));
        var beans = new DefaultListableBeanFactory();
        beans.registerSingleton("facts", facts); beans.registerSingleton("personnel", personnel);
        return new AppointmentMatching(catalog, beans.getBeanProvider(ServiceCatalogFactsPort.class), booking,
                beans.getBeanProvider(PersonnelFactsPort.class), rules);
    }
}
