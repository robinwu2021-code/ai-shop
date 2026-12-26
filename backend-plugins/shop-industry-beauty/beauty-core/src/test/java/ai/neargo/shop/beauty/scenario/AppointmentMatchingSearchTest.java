package ai.neargo.shop.beauty.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ai.neargo.shop.beauty.BeautyReasons;
import ai.neargo.shop.beauty.dto.AppointmentAssignmentReq;
import ai.neargo.shop.beauty.dto.AppointmentItemReq;
import ai.neargo.shop.beauty.dto.AppointmentPlanItemVO;
import ai.neargo.shop.beauty.dto.PublicAvailabilityQuery;
import ai.neargo.shop.beauty.dto.PublicServiceVO;
import ai.neargo.shop.beauty.dto.PublicStoreVO;
import ai.neargo.shop.beauty.dto.PublishServiceDefinitionVersionReq;
import ai.neargo.shop.beauty.dto.PublishStorePolicyVersionReq;
import ai.neargo.shop.beauty.dto.ServiceSalesVO;
import ai.neargo.shop.beauty.dto.WorkOrderRequirementVO;
import ai.neargo.shop.beauty.dto.WorkOrderTaskSnapshotVO;
import ai.neargo.shop.beauty.service.impl.ServiceDefinitions;
import ai.neargo.shop.beauty.mapper.BeautyMappers;
import ai.neargo.shop.beauty.service.ServiceCatalogQueryService;
import ai.neargo.shop.beauty.service.impl.AppointmentAvailabilityServiceImpl;
import ai.neargo.shop.beauty.service.impl.AppointmentMatching;
import ai.neargo.shop.beauty.service.impl.FrozenAppointmentScope;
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
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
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
    private ServiceSalesVO sales = sales();
    private long price = 1000;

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

    /** 第三批 AC4：查时段与试算收同一份按项指派，排法和拒绝都一样；不给时不限人。 */
    @Test
    void searchHonoursTheSameAssignmentsAsThePreview() {
        var matching = fixture(List.of(staff("R1", "P1"), staff("R2", "P2")),
                List.of(rule("A", "STAFF", 1, 60)), List.of(60, 60));
        var second = List.of(new AppointmentAssignmentReq(0, "A", null, "P2"));
        assertThat(matching.search(scope, false, items, second, null, null).match(at).snapshot().assignments())
                .extracting(a -> a.personnelNo()).containsExactly("P2")
                .isEqualTo(matching.match(scope, false, items, second, null, at).snapshot().assignments().stream()
                        .map(a -> a.personnelNo()).toList());
        assertThat(matching.search(scope, false, items, List.of(), null, null).match(at).snapshot().assignments())
                .extracting(a -> a.personnelNo()).containsExactly("P1");
        var elsewhere = matching.search(scope, false, items,
                List.of(new AppointmentAssignmentReq(1, "A", null, "P2")), null, null);
        assertThatThrownBy(() -> elsewhere.match(at)).isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).errorCode()).isEqualTo(ErrorCode.BAD_REQUEST);
    }

    /** 第三批 AC6：按项指定的优先于整单的；另说了由谁做的以安排为准，指定照记。 */
    @Test
    void eachItemFollowsItsOwnRequestedPerson() {
        var matching = fixture(List.of(staff("R1", "P1"), staff("R2", "P2")),
                List.of(rule("A", "STAFF", 1, 60)), List.of(120, 120));
        var mixed = List.of(new AppointmentItemReq("SKU", 1, "P2"), new AppointmentItemReq("SKU", 1));
        var result = matching.match(scope, false, mixed, List.of(), "P1", at).snapshot();
        assertThat(result.assignments()).extracting(a -> a.personnelNo()).containsExactly("P2", "P1");
        assertThat(result.items()).extracting(i -> i.requestedPersonnelNo()).containsExactly("P2", null);
        var instead = matching.match(scope, false, mixed,
                List.of(new AppointmentAssignmentReq(0, "A", null, "P1")), null, at).snapshot();
        assertThat(instead.assignments().getFirst().personnelNo()).isEqualTo("P1");
        assertThat(instead.items().getFirst().requestedPersonnelNo()).isEqualTo("P2");
    }

    /** 售卖时段管到店时间：此刻不在时段内也能约时段内的；时段外的拒绝并说明。含开始、不含结束。 */
    @Test
    void saleHoursFollowTheVisitNotTheMomentOfBooking() {
        int minute = at.getHour() * 60 + at.getMinute();
        var day = new StringBuilder("0000000");
        day.setCharAt(at.getDayOfWeek().getValue() - 1, '1');
        sales = sales(new StoreSalesCatalogPort.Window(day.toString(), minute, minute + 5));
        var open = fixture(List.of(staff("R1", "P1")), List.of(rule("A", "STAFF", 1, 60)), List.of(60));
        assertThat(open.match(scope, false, items, List.of(), null, at).startAt()).isEqualTo(at);

        sales = sales(new StoreSalesCatalogPort.Window(day.toString(), minute - 5, minute));
        var closed = fixture(List.of(staff("R1", "P1")), List.of(rule("A", "STAFF", 1, 60)), List.of(60));
        reads.set(0);
        assertThatThrownBy(() -> closed.match(scope, false, items, List.of(), null, at))
                .isInstanceOfSatisfying(BizException.class, failure -> {
                    assertThat(failure.errorCode()).isEqualTo(ErrorCode.CONFLICT);
                    assertThat(BeautyReasons.reasonOf(failure)).isEqualTo(BeautyReasons.OUTSIDE_SALE_HOURS);
                });
        assertThat(reads).as("时段外不必再去查技师和占用").hasValue(0);
    }

    /** 改约、现场开单、到店后加项、到店后重排与新约同一条判断：时段内都排得出，时段外都说明原因。 */
    @Test
    void everyWayToArrangeAVisitFollowsSaleHours() {
        int minute = at.getHour() * 60 + at.getMinute();
        var hours = Map.of(true, new StoreSalesCatalogPort.Window("1111111", minute, minute + 5),
                false, new StoreSalesCatalogPort.Window("1111111", 0, minute));
        var requirement = rule("A", "STAFF", 1, 60);
        var frozen = new FrozenAppointmentScope(List.of(new AppointmentPlanItemVO("I", "SKU", "G", "D", 1, 1000, 60,
                at, at.plusHours(1), 1L, 2L)), List.of(new WorkOrderTaskSnapshotVO(1, "G", "SKU", "D", "h", 60, 0, 0,
                        List.of(requirement), List.of(), List.of())), "P",
                new PublishStorePolicyVersionReq.CancellationRule(0, true), List.of(), null);
        var target = new BeautyBooking.Target("H", 1);
        hours.forEach((offered, window) -> {
            sales = sales(window);
            var matching = fixture(List.of(staff("R1", "P1")), List.of(requirement), List.of(60));
            Map<String, Supplier<AppointmentMatching.Matched>> ways = Map.of(
                    "改约", () -> matching.match(scope, true, items, List.of(), null, at, target),
                    "现场开单", () -> matching.matchWalkIn(scope, items, List.of(), null, at, Instant.now()),
                    "加项", () -> matching.matchAddition(scope, "SKU", null, null, at.toInstant(), Instant.now()),
                    "重排", () -> matching.matchFrozen(scope, frozen,
                            List.of(new AppointmentAssignmentReq(0, "A", "R1", "P1")), at, target));
            ways.forEach((way, arrange) -> {
                if (offered) {
                    assertThat(arrange.get().startAt()).as(way).isEqualTo(at);
                    return;
                }
                assertThatThrownBy(arrange::get).as(way).isInstanceOfSatisfying(BizException.class, failure ->
                        assertThat(BeautyReasons.reasonOf(failure)).isEqualTo(BeautyReasons.OUTSIDE_SALE_HOURS));
            });
        });
    }

    /** 查时段：整段都不提供的说明原因，只是没人有空的不说。 */
    @Test
    void emptyAvailabilityTellsNotOfferedFromFullyBooked() {
        var query = new PublicAvailabilityQuery("S", items, at, at.plusMinutes(10));
        // 除了这一天，每天都卖
        var day = new StringBuilder("1111111");
        day.setCharAt(at.getDayOfWeek().getValue() - 1, '0');
        sales = sales(new StoreSalesCatalogPort.Window(day.toString(), 0, 1440));
        var notOffered = new AppointmentAvailabilityServiceImpl(null, fixture(List.of(staff("R1", "P1")),
                List.of(rule("A", "STAFF", 1, 60)), List.of(60)), null, null).queryPublicAvailability(query);
        assertThat(notOffered.candidates()).isEmpty();
        assertThat(notOffered.complete()).isTrue();
        assertThat(notOffered.reason()).isEqualTo(BeautyReasons.OUTSIDE_SALE_HOURS);

        sales = sales();
        // 班只排十分钟，做不完一小时的项目
        var full = new AppointmentAvailabilityServiceImpl(null, fixture(List.of(staff("R1", "P1")),
                List.of(rule("A", "STAFF", 1, 60)), List.of(10)), null, null).queryPublicAvailability(query);
        assertThat(full.candidates()).isEmpty();
        assertThat(full.complete()).isTrue();
        assertThat(full.reason()).isNull();
    }

    /** 标价 0 元的项目：新约、改约、现场开单、加项都拒绝并说明原因，不必再去查技师；顾客查时段也说得出。 */
    @Test
    void zeroPricedServiceCannotBeArranged() {
        price = 0;
        var matching = fixture(List.of(staff("R1", "P1")), List.of(rule("A", "STAFF", 1, 60)), List.of(60));
        var target = new BeautyBooking.Target("H", 1);
        Map<String, Supplier<AppointmentMatching.Matched>> ways = Map.of(
                "新约", () -> matching.match(scope, false, items, List.of(), null, at),
                "改约", () -> matching.match(scope, true, items, List.of(), null, at, target),
                "现场开单", () -> matching.matchWalkIn(scope, items, List.of(), null, at, Instant.now()),
                "加项", () -> matching.matchAddition(scope, "SKU", null, null, at.toInstant(), Instant.now()));
        ways.forEach((way, arrange) -> assertThatThrownBy(arrange::get).as(way)
                .isInstanceOfSatisfying(BizException.class, failure -> {
                    assertThat(failure.errorCode()).isEqualTo(ErrorCode.CONFLICT);
                    assertThat(BeautyReasons.reasonOf(failure)).isEqualTo(BeautyReasons.SERVICE_PRICE_ZERO);
                }));
        var found = new AppointmentAvailabilityServiceImpl(null, matching, null, null).queryPublicAvailability(
                new PublicAvailabilityQuery("S", items, at, at.plusMinutes(5)));
        assertThat(found.candidates()).isEmpty();
        assertThat(found.reason()).isEqualTo(BeautyReasons.SERVICE_PRICE_ZERO);
        assertThat(reads).hasValue(0);
    }

    /** 本来就不收钱或已经收过的照排，到店后重排已约好的也照排；店员查时段、改约查时段分不出是不是，留给试算。 */
    @Test
    void zeroPriceDoesNotStopWhatIsAlreadySettled() {
        price = 0;
        var requirement = rule("A", "STAFF", 1, 60);
        var matching = fixture(List.of(staff("R1", "P1")), List.of(requirement), List.of(60));
        var target = new BeautyBooking.Target("H", 1);
        var frozen = new FrozenAppointmentScope(List.of(new AppointmentPlanItemVO("I", "SKU", "G", "D", 1, 0, 60,
                at, at.plusHours(1), 1L, 2L)), List.of(new WorkOrderTaskSnapshotVO(1, "G", "SKU", "D", "h", 60, 0, 0,
                        List.of(requirement), List.of(), List.of())), "P",
                new PublishStorePolicyVersionReq.CancellationRule(0, true), List.of(), null);
        assertThat(matching.match(scope, false, items, List.of(), null, at, null, true).startAt()).isEqualTo(at);
        assertThat(matching.matchFrozen(scope, frozen, List.of(new AppointmentAssignmentReq(0, "A", "R1", "P1")), at,
                target).startAt()).isEqualTo(at);
        assertThat(matching.search(scope, false, items, List.of(), null, null).match(at).startAt()).isEqualTo(at);
        assertThat(matching.search(scope, true, items, List.of(), null, target).match(at).startAt()).isEqualTo(at);
    }

    private static ServiceSalesVO sales(StoreSalesCatalogPort.Window... windows) {
        // saleableNow 固定给 false：不该再有人看它
        return new ServiceSalesVO("C", "GROUP", 0, "UTC", windows.length == 0
                ? StoreSalesCatalogPort.SalesMode.UNRESTRICTED : StoreSalesCatalogPort.SalesMode.WINDOWED,
                List.of(windows), false);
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
        var store = new PublicStoreVO("S", "store", null, "ACTIVE", "", "", "P", null, policy, null, "TWD",
                "Asia/Taipei", null);
        var product = new PublicServiceVO("S", "SKU", "G", "service", null, price, "D",
                new PublishServiceDefinitionVersionReq.Duration(60, 0, 0), List.of(), store,
                sales, null);
        var catalog = mock(ServiceCatalogQueryService.class);
        when(catalog.getPublicStore("S")).thenReturn(store);
        when(catalog.getPublicService(any(), any())).thenReturn(product);
        var facts = mock(ServiceCatalogFactsPort.class);
        var factStore = new ServiceCatalogFactsPort.Store("E", "S", "store", null, "ACTIVE", "", "", null, null);
        when(facts.store("S")).thenReturn(factStore);
        when(facts.service("S", "SKU")).thenReturn(new ServiceCatalogFactsPort.Service(factStore, "SKU", "G",
                "service", null, price, 60, 1L, 2L, null));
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
