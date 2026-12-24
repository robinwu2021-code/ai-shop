package ai.neargo.shop.beauty.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.beauty.dto.AssignServiceTaskReq;
import ai.neargo.shop.beauty.dto.AssigneeCandidateVO;
import ai.neargo.shop.beauty.dto.CloseWorkOrderReq;
import ai.neargo.shop.beauty.dto.CreateMyAppointmentReq;
import ai.neargo.shop.beauty.dto.CreateScheduleExceptionReq;
import ai.neargo.shop.beauty.dto.WorkOrderDetailVO;
import ai.neargo.shop.beauty.dto.WorkOrderVO;
import ai.neargo.shop.beauty.dto.UpdatePersonnelSkillsReq;
import ai.neargo.shop.beauty.service.StoreResourceService;
import ai.neargo.shop.beauty.service.ScheduleExceptionService;
import ai.neargo.shop.beauty.service.ServiceTaskWorkflowService;
import ai.neargo.shop.beauty.service.impl.TaskReassignment;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.product.ServiceDefinitionPort.Requirement;

import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationContext;

import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;

/**
 * 换技师（TDD-美业换人接手与提前结束 AC1–AC8、AC12–AC14；真实 MySQL 与占用引擎）。服务 17 分钟，前后各留 3、4 分钟，
 * 技师 P1、P2（资源 R1、R2），预约都约 P1。
 */
class ServiceTaskHandoverIT extends StoreSaleFixture {
    private static final String REASON = "臨時有事";

    private WorkOrderVO paidWorkOrder(ApplicationContext context, int qty) {
        var booked = book(context, qty, CreateMyAppointmentReq.ONLINE, "BOOK");
        paid(context, booked.payment().storeOrderNo(), 1000L * qty);
        return arrive(context, booked.appointmentNo());
    }

    private ServiceTaskWorkflowService flow(ApplicationContext context) {
        return context.getBean(ServiceTaskWorkflowService.class);
    }

    private void at(int minute) {
        clockAt = start.toInstant().plusSeconds(minute * 60L);
    }

    private AssignServiceTaskReq request(String task, String from, String to) {
        return new AssignServiceTaskReq(taskRevision(task).expectedTaskRevision(), from, to, REASON);
    }

    private WorkOrderDetailVO assign(ApplicationContext context, WorkOrderVO order, String task, String from,
            String to, String key) {
        return flow(context).assignTask("E", "S", "A", order.workOrderNo(), task, request(task, from, to), key);
    }

    private List<String> candidates(ApplicationContext context, WorkOrderVO order, String task) {
        return flow(context).listAssigneeCandidates("E", "S", "A", order.workOrderNo(), task, false).stream()
                .peek(person -> assertThat(person.unavailableReason()).isNull())
                .map(AssigneeCandidateVO::personnelNo).toList();
    }

    /** 每一位能不能接：{@code 人员:原因}，能接的原因是 null。 */
    private List<String> everyone(ApplicationContext context, WorkOrderVO order, String task) {
        return flow(context).listAssigneeCandidates("E", "S", "A", order.workOrderNo(), task, true).stream()
                .map(person -> person.personnelNo() + ":" + person.unavailableReason()).toList();
    }

    /** 这位技师的班从预约开始后 {@code from} 分钟上到 {@code to} 分钟。 */
    private void shift(int technician, int from, int to) {
        int base = start.withOffsetSameInstant(ZoneOffset.UTC).toLocalTime().toSecondOfDay() / 60;
        sql.update("UPDATE rsv_schedule_rule SET start_minute=?,end_minute=?,end_day_offset=0 WHERE resource_no=?",
                base + from, base + to, "R" + technician);
    }

    /** P2 能接，P3 起一人一种接不了的原因；要用的是 {@code from} 到 {@code to} 分钟。 */
    private void onePerReason(ApplicationContext context, int from, int to) {
        for (int n = 3; n <= 7; n++) BookingSeed.technician(sql, n);
        shift(3, from - 60, from - 10);
        shift(4, from - 60, to - 10);
        leave(context, "P5");
        sql.update("UPDATE rsv_personnel_skill SET status='REVOKED' WHERE personnel_no='P6'");
        bookWith(context, "P7", start.plusMinutes(to), "OTHER");
        login(LoginUser.merchant("A", "operator"));
    }

    private static final List<String> ONE_PER_REASON = List.of("P2:null", "P3:OFF_DUTY", "P4:SHIFT_TOO_SHORT",
            "P5:ON_LEAVE", "P6:SKILL_MISSING", "P7:BUSY");

    private void pause(ApplicationContext context, WorkOrderVO order, String task, String key) {
        flow(context).pauseTask("E", "S", "A", order.workOrderNo(), task, taskRevision(task), key);
    }

    private void close(ApplicationContext context, WorkOrderVO order) {
        flow(context).closeWorkOrder("E", "S", "A", order.workOrderNo(),
                new CloseWorkOrderReq(workOrderRevision(order)), "K-CLOSE");
        assertThat(workOrderStatus(order)).isEqualTo("CLOSED");
    }

    private void leave(ApplicationContext context, String personnelNo) {
        var day = start.atZoneSameInstant(ZoneId.of("Asia/Taipei")).toLocalDate();
        login(LoginUser.merchant("A", "operator"));
        context.getBean(ScheduleExceptionService.class).create("E", "S", "A",
                new CreateScheduleExceptionReq(personnelNo, day, day, "00:00", "00:00", "原因"), "LEAVE-" + personnelNo);
    }

    private static void refused(ThrowingCallable call, ErrorCode code) {
        assertThatThrownBy(call).isInstanceOfSatisfying(BizException.class,
                failure -> assertThat(failure.errorCode()).isEqualTo(code));
    }

    /** 换人会动的几张表现在的样子：拒绝时应当一行都没变。 */
    private String footprint() {
        return String.join("|", List.of("bty_service_task", "ind_assignment", "rsv_booking_segment",
                "rsv_booking_unit", "rsv_resource_bucket", "bty_appointment_revision", "bty_appointment").stream()
                .map(table -> sql.queryForList("SELECT * FROM " + table + " ORDER BY id").toString()).toList());
    }

    private List<String> segments(String column) {
        return sql.queryForList("SELECT " + column + " FROM rsv_booking_segment ORDER BY id", String.class);
    }

    /** AC1、AC4、AC5、AC14：服务中换人，占用段首尾相接、前一位随即空出来，新技师接着做到完工、关单。 */
    @Test
    void runningTaskIsHandedOverAndFinishedByTheNext() {
        withTechnician().run(context -> {
            var opened = paidWorkOrder(context, 1);
            String task = taskAt(1);
            startAt(context, opened.workOrderNo(), task, 1);
            at(6);
            var after = assign(context, opened, task, "P1", "P2", "K-ASSIGN").tasks().getFirst();
            assertThat(after.status()).isEqualTo("IN_SERVICE");
            // 顾客指定的是前一位
            assertThat(after.participations()).extracting(p -> p.personnelNo() + ":" + p.designated())
                    .containsExactlyInAnyOrder("P1:true", "P2:false");
            assertThat(audits).contains("BEAUTY_TASK_ASSIGN|" + opened.workOrderNo() + "|換技師：" + REASON);
            assertThat(after.assignments()).singleElement().satisfies(a -> {
                assertThat(a.personnelNo()).isEqualTo("P2");
                assertThat(a.resourceNo()).isEqualTo("R2");
            });
            assertThat(segments("resource_no")).containsExactly("R1", "R2");
            assertThat(count("SELECT COUNT(*) FROM rsv_booking_segment n JOIN rsv_booking_segment p"
                    + " ON p.segment_no=n.previous_segment_no AND p.actual_end_at=n.actual_start_at"
                    + " AND p.expected_end_at=n.expected_end_at AND p.logical_demand_no=n.logical_demand_no"
                    + " WHERE n.change_reason=? AND n.personnel_no='P2'", REASON)).isOne();
            // 前一位剩下的时段立即可约
            assertThat(book(context, 1, CreateMyAppointmentReq.AT_STORE, "NEXT", start.plusMinutes(15)).status())
                    .isEqualTo("CONFIRMED");
            login(LoginUser.merchant("A", "operator"));
            allowed = false;
            linkedPersonnel = "P1";
            refused(() -> pause(context, opened, task, "K-OLD"), ErrorCode.FORBIDDEN);
            linkedPersonnel = "P2";
            assertThat(flow(context).myTasks("E", "S", "A")).singleElement().satisfies(mine -> {
                assertThat(mine.handover().fromName()).isEqualTo("P1");
                assertThat(mine.handover().reason()).isEqualTo(REASON);
                assertThat(mine.expectedEndAt()).isNotNull();
                assertThat(mine.overrun()).isFalse();
            });
            finishAt(context, opened.workOrderNo(), task, 16);
            allowed = true;
            close(context, opened);
            assertThat(sql.queryForList("SELECT CONCAT(personnel_no,':',TIMESTAMPDIFF(MINUTE,started_at,ended_at),':',"
                    + "handover_reason) FROM ind_assignment ORDER BY id", String.class))
                    .containsExactly("P1:5:" + REASON, "P2:10:TASK_DONE");
            assertThat(count("SELECT COUNT(*) FROM ind_assignment n JOIN ind_assignment p"
                    + " ON p.assignment_no=n.previous_assignment_no WHERE n.employment_assignment_no='AP2'")).isOne();
            assertThat(count("SELECT COUNT(*) FROM bty_service_step")).isOne();
            assertThat(count("SELECT COUNT(*) FROM bty_appointment_revision WHERE action='CHANGE_STAFF'")).isZero();
        });
    }

    /** AC1、AC5：暂停中换人，原因补在前一位暂停时结束的那一段；后一位继续时才开始算。 */
    @Test
    void pausedTaskIsHandedOverAndResumedByTheNext() {
        withTechnician().run(context -> {
            var opened = paidWorkOrder(context, 1);
            String task = taskAt(1);
            startAt(context, opened.workOrderNo(), task, 1);
            at(5);
            pause(context, opened, task, "K-PAUSE");
            at(8);
            assertThat(assign(context, opened, task, "P1", "P2", "K-ASSIGN").tasks().getFirst().status())
                    .isEqualTo("PAUSED");
            linkedPersonnel = "P2";
            startAt(context, opened.workOrderNo(), task, 10);
            finishAt(context, opened.workOrderNo(), task, 18);
            assertThat(sql.queryForList("SELECT CONCAT(personnel_no,':',TIMESTAMPDIFF(MINUTE,started_at,ended_at),':',"
                    + "handover_reason) FROM ind_assignment ORDER BY id", String.class))
                    .containsExactly("P1:4:" + REASON, "P2:8:TASK_DONE");
            close(context, opened);
        });
    }

    /** AC4：来回换也接得上；接手后没动手又交出去的，只在占用分段里有。 */
    @Test
    void taskCanBeHandedBack() {
        withTechnician().run(context -> {
            var opened = paidWorkOrder(context, 1);
            String task = taskAt(1);
            startAt(context, opened.workOrderNo(), task, 1);
            at(6);
            pause(context, opened, task, "K-PAUSE");
            assign(context, opened, task, "P1", "P2", "K1");
            at(7);
            assign(context, opened, task, "P2", "P1", "K2"); // 自己刚交出去的这一格不算占用
            startAt(context, opened.workOrderNo(), task, 8);
            finishAt(context, opened.workOrderNo(), task, 16);
            assertThat(segments("resource_no")).containsExactly("R1", "R2", "R1");
            assertThat(sql.queryForList("SELECT personnel_no FROM ind_assignment ORDER BY id", String.class))
                    .containsExactly("P1", "P1");
            close(context, opened);
        });
    }

    /** AC4：已经超时的，接手的人只要空出此刻这一格。 */
    @Test
    void overdueTaskNeedsOnlyTheCurrentSlot() {
        withTechnician().run(context -> {
            var opened = paidWorkOrder(context, 1);
            String task = taskAt(1);
            startAt(context, opened.workOrderNo(), task, 1);
            bookWith(context, "P2", start.plusMinutes(45), "OTHER"); // 占 42 分起
            login(LoginUser.merchant("A", "operator"));
            at(41);
            refused(() -> assign(context, opened, task, "P1", "P2", "K-BUSY"), ErrorCode.CONFLICT);
            at(37);
            assign(context, opened, task, "P1", "P2", "K-ASSIGN");
            linkedPersonnel = "P2";
            finishAt(context, opened.workOrderNo(), task, 39);
            close(context, opened);
        });
    }

    /** AC2：不在职、不会做、没空的都不能接，并且什么都没改；已经在做的也不能接。 */
    @Test
    void assigneeMustBeEmployedSkilledAndFree() {
        withTechnician().run(context -> {
            var opened = paidWorkOrder(context, 1);
            String task = taskAt(1);
            startAt(context, opened.workOrderNo(), task, 1);
            at(3);
            String before = footprint();
            ThrowingCallable handover = () -> assign(context, opened, task, "P1", "P2", "K-NO");
            unavailable(() -> assign(context, opened, task, "P1", "P1", "K-NO"));
            unavailable(() -> assign(context, opened, task, "P1", "P9", "K-NO"));
            conflict(() -> assign(context, opened, task, "P2", "P1", "K-NO"), TaskReassignment.STAFF_CHANGED);

            sql.update("UPDATE rsv_personnel_skill SET status='REVOKED' WHERE personnel_no='P2'");
            unavailable(handover);
            assertThat(candidates(context, opened, task)).isEmpty();
            sql.update("UPDATE rsv_personnel_skill SET status='VERIFIED' WHERE personnel_no='P2'");

            sql.update("UPDATE rsv_resource SET status='INACTIVE' WHERE resource_no='R2'");
            unavailable(handover);
            assertThat(candidates(context, opened, task)).isEmpty();
            sql.update("UPDATE rsv_resource SET status='ACTIVE' WHERE resource_no='R2'");
            assertThat(footprint()).isEqualTo(before);

            bookWith(context, "P2", start.plusMinutes(15), "OTHER");
            login(LoginUser.merchant("A", "operator"));
            before = footprint();
            unavailable(handover);
            assertThat(candidates(context, opened, task)).isEmpty();
            assertThat(footprint()).isEqualTo(before);
        });
    }

    /** AC3：只列现在能接的，不含当前技师；没开工、服务中都查得到，做完的没有。 */
    @Test
    void candidatesAreThoseWhoCanTakeOverNow() {
        withTechnician().run(context -> {
            var opened = paidWorkOrder(context, 1);
            String task = taskAt(1);
            assertThat(candidates(context, opened, task)).containsExactly("P2");
            startAt(context, opened.workOrderNo(), task, 1);
            assertThat(candidates(context, opened, task)).containsExactly("P2");
            finishAt(context, opened.workOrderNo(), task, 18);
            assertThat(candidates(context, opened, task)).isEmpty();
        });
    }

    /** AC15：过了时间没开工、从此刻重排的：接不了的一人一种原因，能接手的名单不变，提交时也确实都不行。 */
    @Test
    void thoseWhoCannotTakeOverComeWithTheReason() {
        staff = List.of("P1", "P2", "P3", "P4", "P5", "P6", "P7");
        withTechnician().run(context -> {
            var opened = paidWorkOrder(context, 1);
            String task = taskAt(1);
            onePerReason(context, 60, 85);
            at(60);
            assertThat(everyone(context, opened, task)).isEqualTo(ONE_PER_REASON);
            assertThat(candidates(context, opened, task)).containsExactly("P2");
            for (var no : List.of("P3", "P4", "P5", "P6", "P7"))
                unavailable(() -> assign(context, opened, task, "P1", no, "K-" + no));
            shift(3, 70, 200); // 晚点才上班，此刻也是不在班
            assertThat(everyone(context, opened, task)).contains("P3:OFF_DUTY");
            assign(context, opened, task, "P1", "P2", "K-ASSIGN");
        });
    }

    /** AC15：服务中的同一套原因；做完了谁都不列。 */
    @Test
    void reasonsAreTheSameWhileServing() {
        staff = List.of("P1", "P2", "P3", "P4", "P5", "P6", "P7");
        withTechnician().run(context -> {
            var opened = paidWorkOrder(context, 1);
            String task = taskAt(1);
            onePerReason(context, 5, 20);
            startAt(context, opened.workOrderNo(), task, 1);
            at(6);
            assertThat(everyone(context, opened, task)).isEqualTo(ONE_PER_REASON);
            finishAt(context, opened.workOrderNo(), task, 18);
            assertThat(everyone(context, opened, task)).isEmpty();
        });
    }

    /** AC15：重排时卡在房间，不说成是技师没空。 */
    @Test
    void busyRoomIsNotBlamedOnTheTechnician() {
        rooms();
        requirements(new Requirement("REQ", "MAIN", "STAFF", "G", 1, 0, 0, 17, "ANY_QUALIFIED"),
                new Requirement("ROOM", "ROOM", "ROOM", null, 1, 0, 0, 17, "ANY_QUALIFIED"));
        withTechnician().run(context -> {
            var opened = paidWorkOrder(context, 1);
            at(60);
            sql.update("UPDATE rsv_resource SET status='INACTIVE' WHERE resource_type='ROOM'");
            assertThat(everyone(context, opened, taskAt(1))).containsExactly("P2:SHARED_RESOURCE_UNAVAILABLE");
            assertThat(candidates(context, opened, taskAt(1))).isEmpty();
        });
    }

    /** AC6：指定标记按段算：前一位是顾客指定的记 1，接手的不是就记 0。 */
    @Test
    void designationBelongsToEachPart() {
        withTechnician().run(context -> {
            var opened = paidWorkOrder(context, 1);
            startAt(context, opened.workOrderNo(), taskAt(1), 1);
            at(6);
            assign(context, opened, taskAt(1), "P1", "P2", "K-ASSIGN");
            assertThat(sql.queryForList("SELECT designated FROM ind_assignment ORDER BY id", Integer.class))
                    .containsExactly(1, 0);
            assertThat(sql.queryForObject("SELECT requested_personnel_no FROM bty_appointment_item", String.class))
                    .isEqualTo("P1");
        });
    }

    /** AC7：付了钱、没开工的直接换，不退款；写一版新安排，新技师照常开工、完工。另一项不动。 */
    @Test
    void paidUnstartedTaskChangesTechnicianWithoutRefund() {
        withTechnician().run(context -> {
            var opened = paidWorkOrder(context, 2);
            var after = assign(context, opened, taskAt(1), "P1", "P2", "K-ASSIGN");
            assertThat(after.tasks()).extracting(t -> t.assignments().getFirst().personnelNo())
                    .containsExactlyInAnyOrder("P2", "P1");
            assertThat(count("SELECT COUNT(*) FROM bty_appointment_revision r JOIN bty_appointment a"
                    + " ON a.appointment_no=r.appointment_no AND a.current_revision=r.arrangement_revision"
                    + " WHERE r.action='CHANGE_STAFF' AND r.status='CONFIRMED'")).isOne();
            assertThat(count("SELECT COUNT(*) FROM ind_assignment")).isZero();
            assertThat(cancels).isEmpty();
            assertThat(reservedUnits()).isEqualTo(2);

            linkedPersonnel = "P2";
            startAt(context, opened.workOrderNo(), taskAt(1), 1);
            finishAt(context, opened.workOrderNo(), taskAt(1), 18);
            linkedPersonnel = "P1";
            startAt(context, opened.workOrderNo(), taskAt(2), 26);
            finishAt(context, opened.workOrderNo(), taskAt(2), 40);
            close(context, opened);
            assertThat(segments("resource_no")).containsExactly("R2", "R1");
            assertThat(reserved()).isZero();
        });
    }

    /** AC7：到点没开工，过去的部分不占；做到一半的时段从此刻那一格算起。 */
    @Test
    void unstartedTaskPartlyPastItsSlotTakesOnlyTheRest() {
        withTechnician().run(context -> {
            var opened = paidWorkOrder(context, 1);
            bookWith(context, "P2", start.minusMinutes(20), "EARLIER"); // 占到 5 分
            login(LoginUser.merchant("A", "operator"));
            at(4);
            unavailable(() -> assign(context, opened, taskAt(1), "P1", "P2", "K-BUSY"));
            at(8);
            assign(context, opened, taskAt(1), "P1", "P2", "K-ASSIGN");
            assertThat(sql.queryForObject("SELECT TIMESTAMPDIFF(MINUTE,?,MIN(start_at)) FROM rsv_booking_unit"
                    + " WHERE resource_no='R2' AND released_at IS NULL AND start_at>=?", Integer.class,
                    start.toLocalDateTime(), start.toLocalDateTime().plusMinutes(5))).isEqualTo(5);
            linkedPersonnel = "P2";
            startAt(context, opened.workOrderNo(), taskAt(1), 9);
            assertThat(taskStatus(taskAt(1))).isEqualTo("IN_SERVICE");
        });
    }

    /** AC7：时段已经整段过去的，从此刻起按原时长重排，之后照常开工。 */
    @Test
    void unstartedTaskPastItsSlotStartsFromNow() {
        withTechnician().run(context -> {
            var opened = paidWorkOrder(context, 1);
            at(60);
            var task = assign(context, opened, taskAt(1), "P1", "P2", "K-ASSIGN").tasks().getFirst();
            // 前后各留 3、4 分钟：从 60 分占起，63 分开始服务，80 分结束，占到 84 分
            assertThat(task.plannedStartAt().toInstant()).isEqualTo(start.plusMinutes(63).toInstant());
            assertThat(task.plannedEndAt().toInstant()).isEqualTo(start.plusMinutes(80).toInstant());
            assertThat(count("SELECT COUNT(*) FROM rsv_booking_unit WHERE resource_no='R2' AND released_at IS NULL"))
                    .isEqualTo(5);
            linkedPersonnel = "P2";
            startAt(context, opened.workOrderNo(), taskAt(1), 62);
            finishAt(context, opened.workOrderNo(), taskAt(1), 78);
            close(context, opened);
        });
    }

    /** 5.51：给技师加了项目，当下这一格就能接手，不用等到下一个五分钟。 */
    @Test
    void newlySkilledTechnicianCanTakeOverAtOnce() {
        withTechnician().run(context -> {
            var opened = paidWorkOrder(context, 1);
            at(61);
            sql.update("UPDATE rsv_personnel_skill SET status='REVOKED' WHERE personnel_no='P2'");
            assertThat(candidates(context, opened, taskAt(1))).isEmpty();
            var resources = context.getBean(StoreResourceService.class);
            resources.updateSkills("E", "S", "A", new UpdatePersonnelSkillsReq("P2",
                    resources.skills("E", "S", "P2").revision(), List.of("G")));
            assertThat(candidates(context, opened, taskAt(1))).containsExactly("P2");
            assign(context, opened, taskAt(1), "P1", "P2", "K-ASSIGN");
        });
    }

    /**
     * AC7：重排时房间也重新核对、重新占：自己原来占着的那一格不算占用，房间不能用就换不了。
     */
    @Test
    void elapsedTaskMovesItsRoomToo() {
        rooms();
        sql.update("UPDATE rsv_resource SET capacity=1 WHERE resource_type='ROOM'");
        requirements(new Requirement("REQ", "MAIN", "STAFF", "G", 1, 0, 0, 17, "ANY_QUALIFIED"),
                new Requirement("ROOM", "ROOM", "ROOM", null, 1, 0, 0, 17, "ANY_QUALIFIED"));
        withTechnician().run(context -> {
            var opened = paidWorkOrder(context, 1);
            String task = taskAt(1);
            at(23); // 原来占到 21 分，按五分钟一格占到 25 分
            sql.update("UPDATE rsv_resource SET status='INACTIVE' WHERE resource_type='ROOM'");
            unavailable(() -> assign(context, opened, task, "P1", "P2", "K-NO"));
            sql.update("UPDATE rsv_resource SET status='ACTIVE' WHERE resource_type='ROOM'");
            assign(context, opened, task, "P1", "P2", "K-ASSIGN");
            assertThat(sql.queryForList("SELECT CONCAT(resource_no,':',TIMESTAMPDIFF(MINUTE,?,MIN(start_at)),':',"
                    + "TIMESTAMPDIFF(MINUTE,?,MAX(end_at))) FROM rsv_booking_unit WHERE released_at IS NULL"
                    + " GROUP BY resource_no ORDER BY resource_no", String.class, start.toLocalDateTime(),
                    start.toLocalDateTime())).containsExactly("R2:20:50", "ROOM1:20:50");
            linkedPersonnel = "P2";
            startAt(context, opened.workOrderNo(), task, 24);
            finishAt(context, opened.workOrderNo(), task, 40);
            close(context, opened);
        });
    }

    /** 规则 4、5：几位一起做的只换指名的那位；已经在做的不能再接；没点开工的那位没有参与段，接手的人新开一段。 */
    @Test
    void onlyTheNamedTechnicianIsReplaced() {
        staff = List.of("P1", "P2", "P3");
        requirements(new Requirement("A", "MAIN", "STAFF", "G", 1, 0, 0, 17, "ANY_QUALIFIED"),
                new Requirement("B", "HELPER", "STAFF", "G", 1, 0, 0, 17, "ANY_QUALIFIED"));
        withTechnician().run(context -> {
            var booked = bookWith(context, null, start, "BOOK");
            var opened = arrive(context, booked.appointmentNo());
            String task = taskAt(1);
            paid(context, resubmit(context, opened.workOrderNo(), "PAY", List.of(task)).storeOrder().storeOrderNo(),
                    1000);
            startAt(context, opened.workOrderNo(), task, 1);
            BookingSeed.technician(sql, 3);
            at(6);
            unavailable(() -> assign(context, opened, task, "P2", "P1", "K-NO"));
            assertThat(candidates(context, opened, task)).containsExactly("P3");
            assertThat(assign(context, opened, task, "P2", "P3", "K-ASSIGN").tasks().getFirst().assignments())
                    .extracting(a -> a.personnelNo()).containsExactlyInAnyOrder("P1", "P3");
            assertThat(sql.queryForList("SELECT CONCAT(personnel_no,':',ended_at IS NULL) FROM ind_assignment"
                    + " ORDER BY id", String.class)).containsExactly("P1:1", "P3:1");
            finishAt(context, opened.workOrderNo(), task, 18);
            close(context, opened);
        });
    }

    private void requirements(Requirement... wanted) {
        TestServiceDefinitionPort.seed(sql, "E", "S", "G", 17, 3, 4, List.of(), List.of(wanted),
                T0.minusYears(1).toInstant(ZoneOffset.UTC));
    }

    /** AC7：正在付款的也能换；付款后照常绑定、开工。 */
    @Test
    void technicianCanChangeWhilePaymentIsPending() {
        withTechnician().run(context -> {
            var booked = book(context, 1, CreateMyAppointmentReq.AT_STORE, "BOOK");
            var opened = arrive(context, booked.appointmentNo());
            var submission = resubmit(context, opened.workOrderNo(), "PAY", List.of(taskAt(1)));
            assign(context, opened, taskAt(1), "P1", "P2", "K-ASSIGN");
            paid(context, submission.storeOrder().storeOrderNo(), 1000);
            linkedPersonnel = "P2";
            startAt(context, opened.workOrderNo(), taskAt(1), 1);
            assertThat(taskStatus(taskAt(1))).isEqualTo("IN_SERVICE");
        });
    }

    /** AC8：接手的人请了假不能接；前一位请假、停用都能交出。 */
    @Test
    void assigneeOnLeaveIsRefused() {
        withTechnician().run(context -> {
            var opened = paidWorkOrder(context, 2);
            leave(context, "P2");
            unavailable(() -> assign(context, opened, taskAt(2), "P1", "P2", "K0"));
            startAt(context, opened.workOrderNo(), taskAt(1), 1);
            unavailable(() -> assign(context, opened, taskAt(1), "P1", "P2", "K1"));
            assertThat(candidates(context, opened, taskAt(1))).isEmpty();
        });
    }

    /** AC8、AC12：前一位请了假、资源也停用了，由没有关联人员的前台换人。 */
    @Test
    void suspendedTechnicianCanStillBeReplaced() {
        withTechnician().run(context -> {
            var opened = paidWorkOrder(context, 2);
            startAt(context, opened.workOrderNo(), taskAt(1), 1);
            leave(context, "P1");
            sql.update("UPDATE rsv_resource SET status='INACTIVE' WHERE resource_no='R1'");
            linkedPersonnel = null;
            at(4);
            assign(context, opened, taskAt(1), "P1", "P2", "K1");
            assign(context, opened, taskAt(2), "P1", "P2", "K2");
            assertThat(count("SELECT COUNT(*) FROM rsv_booking_unit WHERE resource_no='R1' AND released_at IS NULL"
                    + " AND consumed_at IS NULL")).isZero();
        });
    }

    /** AC8：全店停约不挡已经在店里的客人换人。 */
    @Test
    void closedStoreStillAllowsHandover() {
        withTechnician().run(context -> {
            var opened = paidWorkOrder(context, 2);
            startAt(context, opened.workOrderNo(), taskAt(1), 1);
            leave(context, null);
            assertThat(candidates(context, opened, taskAt(1))).containsExactly("P2");
            assign(context, opened, taskAt(1), "P1", "P2", "K1");
            assign(context, opened, taskAt(2), "P1", "P2", "K2");
        });
    }

    /** AC12：技师只能把自己的交出去。 */
    @Test
    void technicianHandsOverOnlyOwnTasks() {
        withTechnician().run(context -> {
            var opened = paidWorkOrder(context, 1);
            String task = taskAt(1);
            startAt(context, opened.workOrderNo(), task, 1);
            allowed = false;
            linkedPersonnel = "P2";
            refused(() -> assign(context, opened, task, "P1", "P2", "K1"), ErrorCode.FORBIDDEN);
            refused(() -> candidates(context, opened, task), ErrorCode.FORBIDDEN);
            refused(() -> everyone(context, opened, task), ErrorCode.FORBIDDEN);
            linkedPersonnel = "P1";
            refused(() -> assign(context, opened, task, "P2", "P1", "K2"), ErrorCode.FORBIDDEN);
            assertThat(candidates(context, opened, task)).containsExactly("P2");
            // 技师读不到工单，换下谁由「我的任务」告诉他
            assertThat(flow(context).myTasks("E", "S", "A")).extracting(ServiceTaskWorkflowService.MyTask::taskNo,
                            ServiceTaskWorkflowService.MyTask::personnelNo)
                    .containsExactly(tuple(task, "P1"));
            assign(context, opened, task, "P1", "P2", "K3");
        });
    }

    /** AC13：换人成功后前一位重试，已经不是他的任务了，仍回原来的结果，不再换一次。 */
    @Test
    void sameKeyAppliesOnceEvenAfterHandover() {
        withTechnician().run(context -> {
            var opened = paidWorkOrder(context, 1);
            String task = taskAt(1);
            startAt(context, opened.workOrderNo(), task, 1);
            allowed = false;
            var request = request(task, "P1", "P2");
            var first = flow(context).assignTask("E", "S", "A", opened.workOrderNo(), task, request, "K");
            assertThat(flow(context).assignTask("E", "S", "A", opened.workOrderNo(), task, request, "K")).isEqualTo(first);
            assertThat(segments("resource_no")).hasSize(2);
            refused(() -> flow(context).assignTask("E", "S", "A", opened.workOrderNo(), task,
                    new AssignServiceTaskReq(request.expectedTaskRevision(), "P1", "P2", "別的原因"), "K"),
                    ErrorCode.CONFLICT);
        });
    }

    /** AC13：换人与暂停同时提交，只有一个成功。 */
    @Test
    void handoverAndPauseAtOnceLetOneThrough() {
        withTechnician().run(context -> {
            var opened = paidWorkOrder(context, 1);
            String task = taskAt(1);
            startAt(context, opened.workOrderNo(), task, 1);
            var version = taskRevision(task);
            var request = request(task, "P1", "P2");
            assertThat(succeeded(
                    () -> flow(context).assignTask("E", "S", "A", opened.workOrderNo(), task, request, "K1"),
                    () -> flow(context).pauseTask("E", "S", "A", opened.workOrderNo(), task, version, "K2"))).isOne();
        });
    }

    /** AC13：两张单抢同一位接手的人，后到的说没空。 */
    @Test
    void twoOrdersCannotTakeTheSameTechnician() {
        withTechnician().run(context -> {
            var first = paidWorkOrder(context, 1);
            startAt(context, first.workOrderNo(), taskAt(1), 1);
            var other = bookWith(context, "P1", start.plusMinutes(30), "SECOND");
            var second = arrive(context, other.appointmentNo());
            String one = taskAt(1), two = taskAt(2);
            // 两项的时间错开；让第二项从此刻重排，与第一项撞上
            at(60);
            sql.update("UPDATE rsv_booking_segment SET expected_end_at=? WHERE resource_no='R1'",
                    start.toLocalDateTime().plusMinutes(90));
            var a = request(one, "P1", "P2");
            var b = request(two, "P1", "P2");
            assertThat(succeeded(
                    () -> flow(context).assignTask("E", "S", "A", first.workOrderNo(), one, a, "K1"),
                    () -> flow(context).assignTask("E", "S", "A", second.workOrderNo(), two, b, "K2"))).isOne();
        });
    }

    /** 两个动作同时跑，数成功几个；失败的都要是冲突。 */
    private long succeeded(Callable<?> one, Callable<?> two) throws Exception {
        var gate = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var runs = List.of(one, two).stream().map(action -> pool.submit(() -> {
                login(LoginUser.merchant("A", "operator"));
                gate.await();
                try {
                    action.call();
                    return true;
                } catch (BizException refused) {
                    assertThat(refused.errorCode()).isEqualTo(ErrorCode.CONFLICT);
                    return false;
                }
            })).toList();
            gate.countDown();
            long passed = 0;
            for (var run : runs) if (run.get()) passed++;
            return passed;
        }
    }

    private static void unavailable(ThrowingCallable call) {
        conflict(call, TaskReassignment.STAFF_UNAVAILABLE);
    }
}
