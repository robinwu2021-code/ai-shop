package ai.neargo.shop.beauty.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ai.neargo.shop.beauty.booking.BeautyBooking;
import ai.neargo.shop.beauty.booking.entity.RsvScheduleRule;
import ai.neargo.shop.beauty.dto.AppointmentAssignmentVO;
import ai.neargo.shop.beauty.dto.AppointmentPlanItemVO;
import ai.neargo.shop.beauty.dto.WorkOrderTaskSnapshotVO;
import ai.neargo.shop.beauty.entity.BtyAppointment;
import ai.neargo.shop.beauty.entity.BtyAppointmentArrangement;
import ai.neargo.shop.beauty.entity.BtyServiceTask;
import ai.neargo.shop.beauty.entity.BtyWorkOrder;
import ai.neargo.shop.beauty.mapper.BeautyMappers;
import ai.neargo.shop.event.DomainEvent;
import ai.neargo.shop.event.EventPublisher;
import ai.neargo.shop.spi.notify.BusinessNotice;
import ai.neargo.shop.spi.product.GoodsCatalogQueryPort;
import ai.neargo.shop.spi.product.GoodsCatalogQueryPort.GoodsSummary;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import tools.jackson.databind.ObjectMapper;

/** 美业通知的收件人、文案与通知号（TDD-美业通知提醒与单据打印 AC1–AC12）。时区是台北，库里是 UTC。 */
class BeautyNoticesTest {
    private static final OffsetDateTime TWO_PM = OffsetDateTime.parse("2026-12-24T06:00:00Z");

    private final ObjectMapper json = new ObjectMapper();
    private final BeautyMappers.AppointmentMapper roots = mock(BeautyMappers.AppointmentMapper.class);
    private final BeautyMappers.AppointmentArrangementMapper revisions =
            mock(BeautyMappers.AppointmentArrangementMapper.class);
    private final PlatformTransactionManager industry = mock(PlatformTransactionManager.class);
    private final List<BusinessNotice> sent = new ArrayList<>();
    private final List<String> numbers = new ArrayList<>();
    private EventPublisher bus = new EventPublisher() {
        @Override
        public void publish(DomainEvent event) {
            throw new AssertionError("通知要带稳定的通知号");
        }

        @Override
        public void publish(String eventNo, DomainEvent event) {
            numbers.add(eventNo);
            sent.add((BusinessNotice) event);
        }
    };
    private BeautyNotices notices;

    @BeforeEach
    void wire() {
        when(industry.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        var goods = mock(GoodsCatalogQueryPort.class);
        when(goods.getGoodsBatch(any(), any(), any())).thenReturn(List.of(
                new GoodsSummary("G1", "E", "S", "剪髮", null, true, null, 1),
                new GoodsSummary("G2", "E", "S", "染髮", null, true, null, 1)));
        var db = new AppointmentPersistence(roots, revisions, mock(BeautyMappers.AppointmentItemMapper.class),
                mock(BeautyBooking.class), json, null, industry);
        notices = new BeautyNotices(provider(() -> bus), provider(() -> goods), db, TaipeiMarket.prices(), industry);
    }

    @SuppressWarnings("unchecked")
    private static <T> ObjectProvider<T> provider(Supplier<T> value) {
        ObjectProvider<T> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenAnswer(call -> value.get());
        return provider;
    }

    private static BtyAppointment appointment(String source, String customer) {
        var root = new BtyAppointment();
        root.setEntityNo("E");
        root.setStoreNo("S");
        root.setAppointmentNo("BTAP1");
        root.setSource(source);
        root.setCustomerRef(customer);
        root.setStatus(BtyAppointment.CONFIRMED);
        root.setStartAt(TWO_PM.toLocalDateTime());
        root.setTimezone("Asia/Taipei");
        return root;
    }

    private static AppointmentPlanItemVO item(String no, String goodsNo) {
        return new AppointmentPlanItemVO(no, "SKU", goodsNo, "V", 1, 0, 60, TWO_PM, TWO_PM.plusHours(1), 1L, 1L);
    }

    private static AppointmentAssignmentVO by(String item, String person) {
        return new AppointmentAssignmentVO(item, "R", person, "RES", TWO_PM, TWO_PM.plusHours(1));
    }

    private BtyAppointmentArrangement revision(String action, long number, String realm,
            List<AppointmentPlanItemVO> items, AppointmentAssignmentVO... assignments) {
        var revision = new BtyAppointmentArrangement();
        revision.setAction(action);
        revision.setArrangementRevision(number);
        revision.setActorRealm(realm);
        revision.setSnapshot(json.writeValueAsString(new AppointmentMatching.Snapshot(items, List.of(assignments), 0,
                null, null)));
        return revision;
    }

    private BtyServiceTask task(String no, String goodsNo, String... people) {
        var task = new BtyServiceTask();
        task.setEntityNo("E");
        task.setTaskNo(no);
        task.setWorkOrderNo("WO1");
        task.setVersion(4L);
        task.setStatus(BtyServiceTask.PENDING);
        task.setAppointmentItemNo("I1");
        var assignments = Arrays.stream(people).map(person -> by("I1", person)).toList();
        task.setExecutionSnapshot(json.writeValueAsString(new WorkOrderCoordinator.TaskExecutionSnapshot(1, "ASSIGNED",
                new WorkOrderTaskSnapshotVO(1, goodsNo, "SKU", "V", "H", 60, 0, 0, List.of(), List.of(), List.of()),
                assignments, TWO_PM, TWO_PM.plusHours(1), null)));
        return task;
    }

    private List<String> titles() {
        return sent.stream().map(BusinessNotice::title).toList();
    }

    @Test
    void customerBookingTellsCustomerFrontDeskAndTechnician() {
        notices.appointmentChanged(appointment("ONLINE", "U1"), revision("CREATE", 1, "CONSUMER",
                List.of(item("I1", "G1"), item("I2", "G2")), by("I1", "P1"), by("I2", "P1")), null);

        assertThat(titles()).containsExactly("預約已確認", "顧客新預約", "有新的預約派給你");
        assertThat(sent.get(0).customerUserNo()).isEqualTo("U1");
        assertThat(sent.get(0).body()).isEqualTo("12月24日 14:00 的 剪髮、染髮 已約好。");
        assertThat(sent.get(1).staffRoles()).containsExactly("MANAGER", "SYS_BEAUTY_MANAGER", "CLERK");
        assertThat(sent.get(2).personnelNos()).containsExactly("P1");
    }

    /** 5.48：台北店约 13:55 就写 13:55。以前的预约存成了 UTC，也一样写店里的时间。 */
    @ParameterizedTest
    @ValueSource(strings = {"Asia/Taipei", "UTC"})
    void timesAreWrittenInTheStoresZoneWhateverTheBookingRecorded(String recorded) {
        var root = appointment("STAFF", "U1");
        root.setTimezone(recorded);
        root.setStartAt(LocalDateTime.parse("2026-12-24T05:55:00"));
        var revision = revision("CREATE", 1, "MERCHANT", List.of(item("I1", "G1")), by("I1", "P1"));
        notices.appointmentChanged(root, revision, null);
        assertThat(sent.getFirst().body()).isEqualTo("12月24日 13:55 的 剪髮 已約好。");
        assertThat(sent.getLast().body()).isEqualTo("12月24日 14:00，剪髮。"); // 技师看自己那一段几点开始

        // 改到台北清晨，UTC 还是前一天
        root.setStartAt(LocalDateTime.parse("2026-12-25T23:30:00"));
        when(revisions.selectOne(any())).thenReturn(revision);
        notices.appointmentChanged(root, revision("CHANGE", 2, "MERCHANT", List.of(item("I1", "G1")),
                by("I1", "P1")), 1L);
        assertThat(sent.getLast().body()).isEqualTo("改到 12月26日 07:30，剪髮。");
    }

    @Test
    void storeBookingDoesNotTellTheFrontDeskAndGuestsGetNothing() {
        notices.appointmentChanged(appointment("PHONE", null),
                revision("CREATE", 1, "MERCHANT", List.of(item("I1", "G1")), by("I1", "P1")), 0L);
        assertThat(titles()).containsExactly("有新的預約派給你");
    }

    @Test
    void walkInIsAnnouncedOnlyWhenTheWorkOrderOpens() {
        var root = appointment("WALK_IN", "U1");
        notices.appointmentChanged(root, revision("CREATE", 1, "MERCHANT", List.of(item("I1", "G1")), by("I1", "P1")),
                null);
        assertThat(sent).isEmpty();
        when(roots.selectOne(any())).thenReturn(root);
        notices.tasksOpened("S", "BTAP1", List.of(task("T1", "G1", "P1", "P2")));
        assertThat(sent).extracting(notice -> notice.personnelNos().getFirst()).containsExactly("P1", "P2");
    }

    @Test
    void changeTellsOnlyTechniciansWhoseWorkChanged() {
        when(revisions.selectOne(any())).thenReturn(revision("CREATE", 1, "MERCHANT",
                List.of(item("I1", "G1"), item("I2", "G2")), by("I1", "P1"), by("I2", "P2")));
        notices.appointmentChanged(appointment("PHONE", "U1"), revision("CHANGE", 2, "MERCHANT",
                List.of(item("I1", "G1"), item("I2", "G2")), by("I1", "P1"), by("I2", "P3")), 1L);
        assertThat(titles()).containsExactly("預約已更改", "有新的預約派給你", "這個預約不用你做了");
        assertThat(sent.get(1).personnelNos()).containsExactly("P3");
        assertThat(sent.get(2).personnelNos()).containsExactly("P2");
    }

    @Test
    void noShowDoesNotDisturbTheCustomer() {
        var before = revision("CREATE", 1, "MERCHANT", List.of(item("I1", "G1")), by("I1", "P1"));
        when(revisions.selectOne(any())).thenReturn(before);
        var root = appointment("PHONE", "U1");
        root.setStatus(BtyAppointment.NO_SHOW);
        notices.appointmentChanged(root, revision("NO_SHOW", 2, "MERCHANT", List.of(item("I1", "G1")),
                by("I1", "P1")), 1L);
        assertThat(titles()).containsExactly("這個預約不用你做了");
    }

    @Test
    void reminderNumberIsStableUntilTheStartMoves() {
        var root = appointment("PHONE", "U1");
        root.setId(1L);
        root.setCurrentRevision(1L);
        when(roots.selectById(any())).thenReturn(root);
        when(revisions.selectOne(any())).thenReturn(revision("CREATE", 1, "MERCHANT", List.of(item("I1", "G1")),
                by("I1", "P1")));
        notices.appointmentDue(root);
        notices.appointmentDue(root);
        root.setStartAt(root.getStartAt().plusDays(1));
        notices.appointmentDue(root);
        assertThat(numbers.get(0)).isEqualTo(numbers.get(1)).isNotEqualTo(numbers.get(2)).hasSizeLessThanOrEqualTo(64);
        assertThat(sent.getFirst().body()).startsWith("12月24日 14:00 有預約：剪髮。");
    }

    @Test
    void handoverTellsTheReceiverAndTheReplacedOneUnlessHeHandedItOver() {
        var to = new TaskReassignment.Assignee("P2", "小安", "J2", "RES2");
        notices.handedOver(appointment("PHONE", "U1"), task("T1", "G1", "P1"), "P1", to, "臨時有事", true);
        assertThat(sent).singleElement().satisfies(notice -> {
            assertThat(notice.personnelNos()).containsExactly("P2");
            assertThat(notice.body()).contains("剪髮", "臨時有事");
        });
        notices.handedOver(appointment("PHONE", "U1"), task("T1", "G1", "P1"), "P1", to, "臨時有事", false);
        assertThat(sent.getLast().personnelNos()).containsExactly("P1");
        assertThat(sent.getLast().body()).contains("改由 小安 做");
    }

    @Test
    void voidedTasksThatHadStartedAreNotAnnounced() {
        when(roots.selectOne(any())).thenReturn(appointment("PHONE", "U1"));
        var order = new BtyWorkOrder();
        order.setStoreNo("S");
        order.setAppointmentNo("BTAP1");
        var stopped = task("T1", "G1", "P1");
        stopped.setStartedAt(LocalDateTime.parse("2026-12-24T06:00:00"));
        notices.tasksVoided(order, List.of(stopped));
        assertThat(sent).isEmpty();
        notices.tasksVoided(order, List.of(stopped, task("T2", "G2", "P2")));
        assertThat(sent).singleElement().satisfies(n -> assertThat(n.personnelNos()).containsExactly("P2"));
    }

    @Test
    void overdueRepeatsOnlyAfterTheExpectedEndMoves() {
        var root = appointment("PHONE", "U1");
        root.setWorkOrderNo("WO1");
        var end = LocalDateTime.parse("2026-12-24T07:00:00");
        notices.overdue(root, "I1", "G1", "P1", end);
        notices.overdue(root, "I1", "G1", "P1", end);
        notices.overdue(root, "I1", "G1", "P1", end.plusMinutes(30));
        assertThat(numbers.get(0)).isEqualTo(numbers.get(1)).isNotEqualTo(numbers.get(2));
        assertThat(sent.getFirst().body()).startsWith("剪髮 預計 12月24日 15:00 做完");
    }

    @Test
    void leaveIsAnnouncedOnlyWhenItHitsBookings() {
        var rule = new RsvScheduleRule();
        rule.setEntityNo("E");
        rule.setStoreNo("S");
        rule.setRuleNo("BTSE1");
        rule.setRuleType(RsvScheduleRule.LEAVE);
        notices.scheduleBlocked(rule, () -> 0);
        assertThat(sent).isEmpty();
        notices.scheduleBlocked(rule, () -> 2);
        assertThat(sent).singleElement().satisfies(n -> assertThat(n.body()).startsWith("有 2 個預約"));
    }

    @Test
    void moneyFollowsTheCurrencyAndGuestsGetNothing() {
        notices.paid("E", "S", "SO1", null, "TWD", 120000);
        assertThat(sent).isEmpty();
        notices.paid("E", "S", "SO1", "U1", "TWD", 120000);
        notices.refunded("E", "S", "SO1", "U1", "TWD", 5050, "R1");
        notices.refunded("E", "S", "SO1", "U1", "TWD", 5050, "R2");
        assertThat(sent.get(0).body()).isEqualTo("已收到 NT$1200。");
        assertThat(sent.get(1).body()).startsWith("已退款 NT$50.50");
        assertThat(numbers).doesNotHaveDuplicates();
    }

    @Test
    void failureOrMissingBusNeverReachesTheBusiness() {
        bus = null;
        notices.paid("E", "S", "SO1", "U1", "TWD", 100);
        assertThat(sent).isEmpty();
        when(roots.selectOne(any())).thenThrow(new IllegalStateException("db"));
        assertThatCode(() -> notices.overlapped("E", "S", "BTAP1")).doesNotThrowAnyException();
    }
}
