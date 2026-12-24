package ai.neargo.shop.beauty.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.beauty.booking.BeautyBooking;
import ai.neargo.shop.beauty.booking.mapper.BookingMappers;
import ai.neargo.shop.beauty.dto.AffectedAppointmentQuery;
import ai.neargo.shop.beauty.dto.AffectedAppointmentVO;
import ai.neargo.shop.beauty.dto.AppointmentAssignmentReq;
import ai.neargo.shop.beauty.dto.AppointmentItemReq;
import ai.neargo.shop.beauty.dto.AssignServiceTaskReq;
import ai.neargo.shop.beauty.dto.CreateMyAppointmentReq;
import ai.neargo.shop.beauty.dto.CreateScheduleExceptionReq;
import ai.neargo.shop.beauty.dto.PreviewAppointmentChangeReq;
import ai.neargo.shop.beauty.dto.PreviewMyAppointmentReq;
import ai.neargo.shop.beauty.dto.ReceiveWalkInReq;
import ai.neargo.shop.beauty.dto.ServiceTaskExtensionVO;
import ai.neargo.shop.beauty.dto.StopServiceTaskReq;
import ai.neargo.shop.beauty.dto.UpdateServiceTaskExtensionReq;
import ai.neargo.shop.beauty.dto.WorkOrderVO;
import ai.neargo.shop.beauty.entity.BtyAppointment;
import ai.neargo.shop.beauty.mapper.BeautyMappers;
import ai.neargo.shop.beauty.service.AppointmentService;
import ai.neargo.shop.beauty.service.ReceptionService;
import ai.neargo.shop.beauty.service.ScheduleExceptionService;
import ai.neargo.shop.beauty.service.ServiceTaskWorkflowService;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.product.ServiceDefinitionPort.Requirement;

import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationContext;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;

/**
 * 延长正在做的一项（TDD-美业全店排程与超时 AC7、AC8、AC11；真实 MySQL 与占用引擎）。服务 17 分钟，前后各留 3、4 分钟，
 * 所以开始那位占到第 21 分，三十分钟后的下一位从第 25 分那一格占起。
 */
class ServiceTaskExtensionIT extends StoreSaleFixture {

    // ------------------------------------------------------------------ 占住、放出

    /** TDD-美业通知提醒与单据打印 AC3、AC6：两个定时扫描的查询；做完了、到了店的不在里面。 */
    @Test
    void noticeSweepsFindTheOverdueTaskAndTheUpcomingAppointment() {
        withTechnician().run(context -> {
            var opened = running(context, 1);
            String task = taskAt(1);
            String next = bookWith(context, "P1", minute(120), "NEXT").appointmentNo();
            var segments = context.getBean(BookingMappers.SegmentMapper.class);
            assertThat(segments.selectOverdueSpans("MAIN", utc(0), utc(20), 10)).isEmpty();
            assertThat(segments.selectOverdueSpans("MAIN", utc(0), utc(21), 10)).singleElement().satisfies(span -> {
                assertThat(span.personnelNo()).isEqualTo("P1");
                assertThat(span.goodsNo()).isEqualTo("G");
                assertThat(span.expectedEndAt()).isEqualTo(utc(21));
            });
            var roots = context.getBean(BeautyMappers.AppointmentMapper.class);
            var settled = LocalDateTime.now(ZoneOffset.UTC).plusDays(1);
            assertThat(roots.selectStarting(utc(-1), utc(120), settled, 10)).extracting(BtyAppointment::getAppointmentNo)
                    .containsExactly(next);
            assertThat(roots.selectStarting(utc(-1), utc(120), settled.minusDays(2), 10)).isEmpty();
            operator();
            finishAt(context, opened.workOrderNo(), task, 30);
            assertThat(segments.selectOverdueSpans("MAIN", utc(0), utc(60), 10)).isEmpty();
        });
    }

    private LocalDateTime utc(int minute) {
        return minute(minute).withOffsetSameInstant(ZoneOffset.UTC).toLocalDateTime();
    }

    /** AC7：延长的时段新预约、改约、现场开单都约不到；改早就放出来。 */
    @Test
    void extendedPeriodCannotBeBooked() {
        withTechnician().run(context -> {
            var opened = running(context, 1);
            String task = taskAt(1);
            String other = bookWith(context, "P1", start.plusHours(2), "OTHER").appointmentNo();
            operator();
            at(10);
            var before = read(context, opened, task);
            assertThat(before.expectedEndAt()).isEqualTo(minute(21));
            assertThat(before.overrun()).isFalse();
            extend(context, opened, task, 45, false, "K1");
            assertThat(read(context, opened, task).expectedEndAt()).isEqualTo(minute(45));
            assertThat(audits).contains("BEAUTY_TASK_EXTEND|" + opened.workOrderNo() + "|改預計結束時間");

            refused(() -> bookWith(context, "P1", minute(30), "NEW"));
            operator();
            refused(() -> move(context, other, minute(30)));
            sql.update("UPDATE rsv_resource SET status='SUSPENDED' WHERE resource_no='R2'");
            refused(() -> walkIn(context, minute(30)));
            sql.update("UPDATE rsv_resource SET status='ACTIVE' WHERE resource_no='R2'");
            assertThat(bookWith(context, "P1", minute(60), "AFTER").status()).isEqualTo("CONFIRMED");

            operator();
            extend(context, opened, task, 25, false, "K2");
            assertThat(bookWith(context, "P1", minute(30), "FREED").status()).isEqualTo("CONFIRMED");
        });
    }

    /** AC7：技师和房间一起延长，差的那几分钟保留；能容两位的房间没满就不算压到。 */
    @Test
    void roomIsExtendedTogether() {
        serviceWithOneRoom(2);
        withTechnician().run(context -> {
            var opened = running(context, 1);
            String task = taskAt(1);
            bookWith(context, "P2", minute(30), "SAME-ROOM");
            operator();
            at(10);
            int apart = gap();
            assertThat(apart).isPositive();
            assertThat(read(context, opened, task).nextBookedAt()).isNull();
            extend(context, opened, task, 40, false, "K1");
            assertThat(gap()).isEqualTo(apart);
            assertThat(read(context, opened, task).expectedEndAt()).isEqualTo(minute(40));
        });
    }

    /** AC8：下一位换了技师、但用同一间房，也是压到。 */
    @Test
    void nextCustomerOfTheSameRoomIsOverlapped() {
        serviceWithOneRoom(1);
        withTechnician().run(context -> {
            var opened = running(context, 1);
            String task = taskAt(1);
            bookWith(context, "P2", minute(30), "SAME-ROOM");
            operator();
            at(10);
            assertThat(read(context, opened, task).nextBookedAt()).isEqualTo(minute(30));
            conflict(() -> extend(context, opened, task, 40, false, "K1"), BeautyBooking.NEXT_BOOKING_OVERLAP);
        });
    }

    /** 服务要一位技师 12 分钟、一间房 17 分钟；只有一间房能用。 */
    private void serviceWithOneRoom(int capacity) {
        rooms();
        sql.update("UPDATE rsv_resource SET capacity=? WHERE resource_no='ROOM1'", capacity);
        sql.update("UPDATE rsv_resource SET status='INACTIVE' WHERE resource_no='ROOM2'");
        TestServiceDefinitionPort.seed(sql, "E", "S", "G", 17, 3, 4, List.of(), List.of(
                new Requirement("REQ", "MAIN", "STAFF", "G", 1, 0, 0, 12, "ANY_QUALIFIED"),
                new Requirement("ROOM", "ROOM", "ROOM", null, 1, 0, 0, 17, "ANY_QUALIFIED")),
                T0.minusYears(1).toInstant(ZoneOffset.UTC));
    }

    /** AC7：暂停中也能延长；没开工、已做完的不行。 */
    @Test
    void onlyRunningOrPausedCanBeExtended() {
        withTechnician().run(context -> {
            var opened = paidWorkOrder(context, 1);
            String task = taskAt(1);
            operator();
            fails(() -> extend(context, opened, task, 40, false, "K0"), ErrorCode.CONFLICT);
            fails(() -> read(context, opened, task), ErrorCode.CONFLICT);
            startAt(context, opened.workOrderNo(), task, 1);
            flow(context).pauseTask("E", "S", "A", opened.workOrderNo(), task, taskRevision(task), "PAUSE");
            extend(context, opened, task, 40, false, "K1");
            assertThat(read(context, opened, task).expectedEndAt()).isEqualTo(minute(40));
            startAt(context, opened.workOrderNo(), task, 20);
            finishAt(context, opened.workOrderNo(), task, 30);
            fails(() -> extend(context, opened, task, 50, false, "K2"), ErrorCode.CONFLICT);
        });
    }

    /** 规则 2：整分钟、晚于此刻、最多晚四小时。 */
    @Test
    void endMustBeAWholeMinuteWithinFourHours() {
        withTechnician().run(context -> {
            var opened = running(context, 1);
            String task = taskAt(1);
            at(10);
            for (var bad : List.of(minute(10), minute(5), minute(20).plusSeconds(30), minute(251))) {
                fails(() -> extend(context, opened, task, bad, true, "K-" + bad), ErrorCode.BAD_REQUEST);
            }
            extend(context, opened, task, 250, false, "K-LONGEST");
            assertThat(read(context, opened, task).expectedEndAt()).isEqualTo(minute(250));
        });
    }

    /** 规则 5：请假、停约、停用都不挡，客人已经在做了。 */
    @Test
    void leaveAndClosureDoNotStopExtension() {
        withTechnician().run(context -> {
            var opened = running(context, 1);
            String task = taskAt(1);
            var day = start.atZoneSameInstant(ZoneId.of("Asia/Taipei")).toLocalDate();
            for (String who : new String[] {"P1", null}) {
                context.getBean(ScheduleExceptionService.class).create("E", "S", "A",
                        new CreateScheduleExceptionReq(who, day, day, "00:00", "00:00", "原因"), "OFF-" + who);
            }
            sql.update("UPDATE rsv_resource SET status='SUSPENDED' WHERE resource_no='R1'");
            sql.update("UPDATE rsv_schedule_rule SET status='INACTIVE' WHERE resource_no='R1' AND rule_type='WEEKLY'");
            extend(context, opened, task, 40, false, "K1");
            assertThat(read(context, opened, task).expectedEndAt()).isEqualTo(minute(40));
        });
    }

    /** AC7：延长后换技师，后一位接到新的预计结束；再提前结束，剩下的放出来。 */
    @Test
    void nextTechnicianTakesTheExtendedTime() {
        withTechnician().run(context -> {
            var opened = running(context, 1);
            String task = taskAt(1);
            at(10);
            extend(context, opened, task, 60, false, "K1");
            flow(context).assignTask("E", "S", "A", opened.workOrderNo(), task, new AssignServiceTaskReq(
                    taskRevision(task).expectedTaskRevision(), "P1", "P2", "臨時有事"), "ASSIGN");
            assertThat(sql.queryForObject("SELECT expected_end_at FROM rsv_booking_segment WHERE actual_end_at IS NULL"
                    + " AND resource_no='R2'", LocalDateTime.class)).isEqualTo(minute(60).toLocalDateTime());
            refused(() -> bookWith(context, "P2", minute(30), "BUSY"));
            operator();
            at(12);
            flow(context).stopTask("E", "S", "A", opened.workOrderNo(), task, new StopServiceTaskReq(
                    taskRevision(task).expectedTaskRevision(), BigDecimal.ZERO, "顧客離開"), "STOP");
            assertThat(bookWith(context, "P2", minute(30), "FREED").status()).isEqualTo("CONFIRMED");
        });
    }

    // ------------------------------------------------------------------ 压到下一位

    /** AC8：会压到先拒绝、什么都没改；确认后照延，下一位的预约没变，进了待处理。 */
    @Test
    void overlapNeedsConfirmation() {
        withTechnician().run(context -> {
            var opened = running(context, 1);
            String task = taskAt(1);
            String next = bookWith(context, "P1", minute(30), "NEXT").appointmentNo();
            bookWith(context, "P1", minute(90), "LATER");
            operator();
            at(10);
            assertThat(read(context, opened, task).nextBookedAt()).isEqualTo(minute(30));
            extend(context, opened, task, 25, false, "K-TOUCH");
            String before = footprint();
            conflict(() -> extend(context, opened, task, 26, false, "K1"), BeautyBooking.NEXT_BOOKING_OVERLAP);
            assertThat(footprint()).isEqualTo(before);
            assertThat(affected(context)).isEmpty();

            String booked = appointments(next);
            extend(context, opened, task, 40, true, "K1");
            assertThat(appointments(next)).isEqualTo(booked);
            assertThat(affected(context)).singleElement().satisfies(value -> {
                assertThat(value.appointmentNo()).isEqualTo(next);
                assertThat(value.cause()).isEqualTo(AffectedAppointmentVO.OVERRUN);
            });
            at(50);
            var late = read(context, opened, task);
            assertThat(late.overrun()).isTrue();
            assertThat(late.nextBookedAt()).as("已经压着的那位").isEqualTo(minute(30));
        });
    }

    /** AC8：自己预约的后一项不算下一位，延长也不用确认。 */
    @Test
    void ownNextItemIsNotOverlapped() {
        withTechnician().run(context -> {
            var opened = running(context, 2);
            String task = taskAt(1);
            at(10);
            assertThat(read(context, opened, task).nextBookedAt()).isNull();
            extend(context, opened, task, 40, false, "K1");
            assertThat(affected(context)).isEmpty();
        });
    }

    /** AC8：技师只能动自己的；能管预约的动任何一项；都不是的不行。 */
    @Test
    void technicianExtendsOnlyOwnTasks() {
        withTechnician().run(context -> {
            var opened = running(context, 1);
            String task = taskAt(1);
            allowed = false;
            for (String who : new String[] {"P2", null}) {
                linkedPersonnel = who;
                fails(() -> read(context, opened, task), ErrorCode.FORBIDDEN);
                fails(() -> extend(context, opened, task, 40, false, "K-" + who), ErrorCode.FORBIDDEN);
            }
            linkedPersonnel = "P1";
            assertThat(read(context, opened, task).expectedEndAt()).isEqualTo(minute(21));
            extend(context, opened, task, 40, false, "K1");
            linkedPersonnel = null;
            allowed = true;
            extend(context, opened, task, 50, false, "K2");
        });
    }

    // ------------------------------------------------------------------ 重试与并发

    /** AC11：同键重放只生效一次，换了内容冲突；旧版本号冲突。 */
    @Test
    void sameKeyExtendsOnce() {
        withTechnician().run(context -> {
            var opened = running(context, 1);
            String task = taskAt(1);
            var request = request(task, minute(40), false);
            var first = flow(context).updateExtension("E", "S", "A", opened.workOrderNo(), task, request, "K");
            at(45);
            var again = flow(context).updateExtension("E", "S", "A", opened.workOrderNo(), task, request, "K");
            assertThat(again.tasks().getFirst().taskRevision()).isEqualTo(first.tasks().getFirst().taskRevision())
                    .isEqualTo(request.expectedTaskRevision() + 1);
            fails(() -> flow(context).updateExtension("E", "S", "A", opened.workOrderNo(), task,
                    new UpdateServiceTaskExtensionReq(request.expectedTaskRevision(), minute(50), false), "K"),
                    ErrorCode.CONFLICT);
            fails(() -> flow(context).updateExtension("E", "S", "A", opened.workOrderNo(), task,
                    new UpdateServiceTaskExtensionReq(request.expectedTaskRevision(), minute(50), false), "STALE"),
                    ErrorCode.CONFLICT);
        });
    }

    /** AC11：延长与新预约抢同一格，只成一个。 */
    @Test
    void extensionAndBookingCannotBothTakeTheSlot() {
        withTechnician().run(context -> {
            var opened = running(context, 1);
            String task = taskAt(1);
            login(LoginUser.consumer("USR1", "customer"));
            var appointments = context.getBean(AppointmentService.class);
            var preview = appointments.previewMyAppointment("USR1", new PreviewMyAppointmentReq("S",
                    List.of(new AppointmentItemReq("SKU", 1)), minute(30), "P1"));
            var request = request(task, minute(40), false);
            long passed = succeeded(() -> {
                operator();
                flow(context).updateExtension("E", "S", "A", opened.workOrderNo(), task, request, "K");
                return true;
            }, () -> {
                login(LoginUser.consumer("USR1", "customer"));
                return appointments.createMyAppointment("USR1", new CreateMyAppointmentReq(preview.previewNo(),
                        List.of(), null, CreateMyAppointmentReq.AT_STORE), "RACE").status().equals("CONFIRMED");
            });
            assertThat(passed).isOne();
            assertThat(count("SELECT COUNT(*) FROM rsv_booking_segment s JOIN rsv_booking_unit u ON"
                    + " u.resource_no=s.resource_no AND u.status='CONFIRMED' AND u.start_at<s.expected_end_at")).isZero();
        });
    }

    // ------------------------------------------------------------------ 共用

    private static long succeeded(Callable<Boolean> one, Callable<Boolean> two) throws Exception {
        var gate = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var runs = List.of(one, two).stream().map(action -> pool.submit(() -> {
                gate.await();
                try {
                    return action.call();
                } catch (BizException refused) {
                    return false;
                }
            })).toList();
            gate.countDown();
            long passed = 0;
            for (var run : runs) if (run.get()) passed++;
            return passed;
        }
    }

    private ServiceTaskWorkflowService flow(ApplicationContext context) {
        return context.getBean(ServiceTaskWorkflowService.class);
    }

    private WorkOrderVO paidWorkOrder(ApplicationContext context, int qty) {
        var booked = book(context, qty, CreateMyAppointmentReq.ONLINE, "BOOK");
        paid(context, booked.payment().storeOrderNo(), 1000L * qty);
        return arrive(context, booked.appointmentNo());
    }

    /** 付清、第 1 分开工。 */
    private WorkOrderVO running(ApplicationContext context, int qty) {
        var opened = paidWorkOrder(context, qty);
        startAt(context, opened.workOrderNo(), taskAt(1), 1);
        return opened;
    }

    private OffsetDateTime minute(int minute) {
        return start.plusMinutes(minute);
    }

    private void at(int minute) {
        clockAt = minute(minute).toInstant();
    }

    private void operator() {
        login(LoginUser.merchant("A", "operator"));
    }

    private ServiceTaskExtensionVO read(ApplicationContext context, WorkOrderVO order, String task) {
        return flow(context).getExtension("E", "S", "A", order.workOrderNo(), task);
    }

    private UpdateServiceTaskExtensionReq request(String task, OffsetDateTime endAt, boolean allowOverlap) {
        return new UpdateServiceTaskExtensionReq(taskRevision(task).expectedTaskRevision(), endAt, allowOverlap);
    }

    private void extend(ApplicationContext context, WorkOrderVO order, String task, int minute, boolean allowOverlap,
            String key) {
        extend(context, order, task, minute(minute), allowOverlap, key);
    }

    private void extend(ApplicationContext context, WorkOrderVO order, String task, OffsetDateTime endAt,
            boolean allowOverlap, String key) {
        flow(context).updateExtension("E", "S", "A", order.workOrderNo(), task, request(task, endAt, allowOverlap),
                key);
    }

    private void move(ApplicationContext context, String appointmentNo, OffsetDateTime to) {
        context.getBean(AppointmentService.class).previewAppointmentChange("E", "S", "A", appointmentNo,
                new PreviewAppointmentChangeReq(appointmentRevision(appointmentNo),
                        List.of(new AppointmentItemReq("SKU", 1)), to,
                        List.of(new AppointmentAssignmentReq(0, "REQ", null, "P1"))));
    }

    private void walkIn(ApplicationContext context, OffsetDateTime at) {
        context.getBean(ReceptionService.class).receiveWalkIn("E", "S", "A", new ReceiveWalkInReq("S",
                "cr1_" + "c".repeat(43), null, List.of(new AppointmentItemReq("SKU", 1)), List.of(), at), "WALKIN");
    }

    private List<AffectedAppointmentVO> affected(ApplicationContext context) {
        return context.getBean(ScheduleExceptionService.class).affected("E", "S", "A",
                new AffectedAppointmentQuery(null, null, null, null, null));
    }

    /** 房间比技师晚几分钟空出来。 */
    private int gap() {
        return sql.queryForObject("SELECT TIMESTAMPDIFF(MINUTE,MIN(expected_end_at),MAX(expected_end_at))"
                + " FROM rsv_booking_segment", Integer.class);
    }

    private String appointments(String number) {
        return sql.queryForList("SELECT * FROM bty_appointment WHERE appointment_no=?", number).toString()
                + sql.queryForList("SELECT u.* FROM rsv_booking_unit u JOIN bty_appointment a ON a.hold_no=u.hold_no"
                        + " WHERE a.appointment_no=? ORDER BY u.id", number);
    }

    private String footprint() {
        return String.join("|", List.of("bty_service_task", "rsv_booking", "rsv_booking_segment", "rsv_booking_unit",
                "rsv_resource_bucket", "bty_appointment").stream()
                .map(table -> sql.queryForList("SELECT * FROM " + table + " ORDER BY id").toString()).toList());
    }

    private static void refused(ThrowingCallable call) {
        assertThatThrownBy(call).isInstanceOf(BizException.class);
    }

    private static void fails(ThrowingCallable call, ErrorCode code) {
        assertThatThrownBy(call).isInstanceOfSatisfying(BizException.class,
                failure -> assertThat(failure.errorCode()).isEqualTo(code));
    }
}
