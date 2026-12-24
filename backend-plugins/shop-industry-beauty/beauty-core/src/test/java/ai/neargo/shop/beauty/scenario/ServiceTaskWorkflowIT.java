package ai.neargo.shop.beauty.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.neargo.shop.beauty.BeautyReasons;
import ai.neargo.shop.beauty.service.AppointmentService;
import ai.neargo.shop.beauty.dto.PreviewMyAppointmentReq;
import ai.neargo.shop.beauty.dto.AppointmentItemReq;
import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.beauty.dto.CloseWorkOrderReq;
import ai.neargo.shop.beauty.dto.CompleteServiceStepReq;
import ai.neargo.shop.beauty.dto.CreateMyAppointmentReq;
import ai.neargo.shop.beauty.dto.ServiceTaskActionReq;
import ai.neargo.shop.beauty.dto.WorkOrderVO;
import ai.neargo.shop.beauty.service.ServiceTaskWorkflowService;
import ai.neargo.shop.common.BizDetailedException;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;

import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationContext;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/**
 * 开工、暂停、完成步骤、完工、关单（TDD-美业服务执行开工完工）：真实 MySQL 与占用引擎，任务绑在预约线上付的零售门店订单上。
 * 付没付的闸门见 {@link ServiceTaskStartGateIT}，多项目与退款收尾见 {@link StoreSaleCheckoutIT}。
 */
class ServiceTaskWorkflowIT extends StoreSaleFixture {
    /** 预约一项、线上付清、到店开单，时钟走到预约开始后一分钟。 */
    private WorkOrderVO paidWorkOrder(ApplicationContext context) {
        var booked = book(context, 1, CreateMyAppointmentReq.ONLINE, "BOOK");
        paid(context, booked.payment().storeOrderNo(), 1000);
        var opened = arrive(context, booked.appointmentNo());
        login(LoginUser.merchant("A", "operator"));
        clockAt = start.toInstant().plusSeconds(60);
        return opened;
    }

    private void nothingStarted(String task) {
        assertThat(taskStatus(task)).isEqualTo("PENDING");
        assertThat(count("SELECT COUNT(*) FROM bty_service_step")).isZero();
        assertThat(count("SELECT COUNT(*) FROM ind_assignment")).isZero();
        assertThat(sql.queryForObject("SELECT status FROM bty_work_order", String.class)).isEqualTo("OPEN");
        assertThat(sql.queryForObject("SELECT status FROM bty_appointment", String.class)).isEqualTo("ARRIVED");
        assertThat(holdStatus()).isEqualTo("CONFIRMED");
    }

    private static void refused(ThrowingCallable call, ErrorCode code) {
        assertThatThrownBy(call).isInstanceOfSatisfying(BizException.class,
                failure -> assertThat(failure.errorCode()).isEqualTo(code));
    }

    @Test
    void startPauseStepCompleteAndClose() {
        withTechnician().run(context -> {
            var opened = paidWorkOrder(context);
            String order = opened.workOrderNo();
            String task = opened.taskNos().getFirst();
            var flow = context.getBean(ServiceTaskWorkflowService.class);
            // 顾客预约时指定了 P1，开工的正是 P1：参与段记为指定（提成依据）

            var started = flow.startTask("E", "S", "A", order, task, taskRevision(task), "K-START");
            assertThat(started.workOrder().status()).isEqualTo("IN_SERVICE");
            assertThat(sql.queryForMap("SELECT tenant_no, store_no, designated FROM ind_assignment"))
                    .containsEntry("tenant_no", "MAIN").containsEntry("store_no", "S").containsEntry("designated", 1);
            assertThat(started.tasks().getFirst().status()).isEqualTo("IN_SERVICE");
            assertThat(started.tasks().getFirst().steps()).singleElement().satisfies(step -> {
                assertThat(step.stepCode()).isEqualTo("SERVICE");
                assertThat(step.status()).isEqualTo("DOING");
            });
            assertThat(started.tasks().getFirst().participations()).singleElement().satisfies(part -> {
                assertThat(part.personnelNo()).isEqualTo("P1");
                assertThat(part.endedAt()).isNull();
            });
            assertThat(sql.queryForObject("SELECT status FROM bty_appointment", String.class)).isEqualTo("IN_SERVICE");
            assertThat(holdStatus()).isEqualTo("IN_USE");

            // 暂停不动占用；再开工是继续，不重复建步骤，参与另起一段
            flow.pauseTask("E", "S", "A", order, task, taskRevision(task), "K-PAUSE");
            assertThat(taskStatus(task)).isEqualTo("PAUSED");
            assertThat(holdStatus()).isEqualTo("IN_USE");
            flow.startTask("E", "S", "A", order, task, taskRevision(task), "K-RESUME");
            assertThat(taskStatus(task)).isEqualTo("IN_SERVICE");
            assertThat(count("SELECT COUNT(*) FROM bty_service_step")).isOne();
            assertThat(count("SELECT COUNT(*) FROM ind_assignment")).isEqualTo(2);
            assertThat(count("SELECT COUNT(*) FROM ind_assignment WHERE ended_at IS NULL")).isOne();

            conflict(() -> flow.completeTask("E", "S", "A", order, task, taskRevision(task), "K-EARLY"),
                    "STEPS_UNFINISHED");
            String step = sql.queryForObject("SELECT step_no FROM bty_service_step", String.class);
            flow.completeStep("E", "S", "A", order, task, new CompleteServiceStepReq(step,
                    taskRevision(task).expectedTaskRevision(), Map.of("minutes", 18)), "K-STEP");
            assertThat(sql.queryForMap("SELECT status, JSON_EXTRACT(result_snapshot,'$.minutes') minutes"
                    + " FROM bty_service_step")).containsEntry("status", "DONE").containsEntry("minutes", "18");

            var finished = flow.completeTask("E", "S", "A", order, task, taskRevision(task), "K-DONE");
            assertThat(finished.workOrder().status()).isEqualTo("FINISHED");
            assertThat(finished.tasks().getFirst().status()).isEqualTo("DONE");
            assertThat(finished.tasks().getFirst().doneQty()).isEqualByComparingTo(BigDecimal.ONE);
            assertThat(finished.tasks().getFirst().participations().getFirst().endedAt()).isNotNull();
            assertThat(count("SELECT scope_frozen FROM bty_work_order")).isOne();
            assertThat(holdStatus()).isEqualTo("FINISHED");

            // 关单与建单同一权限；没有权限的人关不了
            var close = new CloseWorkOrderReq(finished.workOrder().revision());
            revokedActor = "B";
            login(LoginUser.merchant("B", "technician"));
            refused(() -> flow.closeWorkOrder("E", "S", "B", order, close, "K-CLOSE"), ErrorCode.FORBIDDEN);
            login(LoginUser.merchant("A", "operator"));
            var closed = flow.closeWorkOrder("E", "S", "A", order, close, "K-CLOSE");
            assertThat(closed.workOrder().status()).isEqualTo("CLOSED");
            assertThat(sql.queryForObject("SELECT status FROM bty_appointment", String.class)).isEqualTo("COMPLETED");
            // 关单回应丢了：同键同参重放回同一结果，不再推进
            var replay = flow.closeWorkOrder("E", "S", "A", order, close, "K-CLOSE");
            assertThat(replay.workOrder().revision()).isEqualTo(closed.workOrder().revision());
        });
    }

    @Test
    void sameKeyReplaysDifferentRequestOrStaleVersionConflicts() {
        withTechnician().run(context -> {
            var opened = paidWorkOrder(context);
            String order = opened.workOrderNo();
            String task = opened.taskNos().getFirst();
            var flow = context.getBean(ServiceTaskWorkflowService.class);
            ServiceTaskActionReq before = taskRevision(task);

            var first = flow.startTask("E", "S", "A", order, task, before, "K1");
            var again = flow.startTask("E", "S", "A", order, task, before, "K1");
            assertThat(again.tasks().getFirst().taskRevision()).isEqualTo(first.tasks().getFirst().taskRevision());
            assertThat(count("SELECT COUNT(*) FROM bty_service_step")).isOne();

            refused(() -> flow.pauseTask("E", "S", "A", order, task, taskRevision(task), "K1"), ErrorCode.CONFLICT);
            refused(() -> flow.pauseTask("E", "S", "A", order, task, before, "K2"), ErrorCode.CONFLICT);
            assertThat(taskStatus(task)).isEqualTo("IN_SERVICE");
        });
    }

    /** 第三批 AC9：两项都是 P1 做，顾客只指定了第一项，业绩的「指定几项」只算那一项。 */
    @Test
    void onlyTheItemAskedForCountsAsDesignated() {
        withTechnician().run(context -> {
            login(LoginUser.consumer("USR1", "customer"));
            var appointments = context.getBean(AppointmentService.class);
            var preview = appointments.previewMyAppointment("USR1", new PreviewMyAppointmentReq("S",
                    List.of(new AppointmentItemReq("SKU", 1, "P1"), new AppointmentItemReq("SKU", 1)), start, null));
            var booked = appointments.createMyAppointment("USR1", new CreateMyAppointmentReq(preview.previewNo(),
                    List.of(), null, CreateMyAppointmentReq.ONLINE), "TWO");
            paid(context, booked.payment().storeOrderNo(), 2000);
            String order = arrive(context, booked.appointmentNo()).workOrderNo();
            startAt(context, order, taskAt(1), 1);
            finishAt(context, order, taskAt(1), 18);
            startAt(context, order, taskAt(2), 30);
            assertThat(sql.queryForList("SELECT designated FROM ind_assignment ORDER BY id", Integer.class))
                    .containsExactly(1, 0);
        });
    }

    /** 顾客没指定、由系统排到 P1：P1 来做也不算指定。 */
    @Test
    void technicianPickedBySystemIsNotDesignated() {
        withTechnician().run(context -> {
            var booked = book(context, 1, CreateMyAppointmentReq.ONLINE, "ANY", start, null);
            paid(context, booked.payment().storeOrderNo(), 1000);
            var opened = arrive(context, booked.appointmentNo());
            String task = opened.taskNos().getFirst();
            startAt(context, opened.workOrderNo(), task, 1);
            assertThat(sql.queryForMap("SELECT personnel_no, designated FROM ind_assignment"))
                    .containsEntry("personnel_no", "P1").containsEntry("designated", 0);
        });
    }

    @Test
    void bookingRefusalRollsBackTheWholeStart() {
        withTechnician().run(context -> {
            var opened = paidWorkOrder(context);
            String task = opened.taskNos().getFirst();
            clockAt = start.toInstant().minusSeconds(3600);
            conflict(() -> context.getBean(ServiceTaskWorkflowService.class).startTask("E", "S", "A",
                    opened.workOrderNo(), task, taskRevision(task), "K1"), "ACTUAL_OUTSIDE_BOOKING");
            nothingStarted(task);
        });
    }

    /** 开工只认本人：别的技师、没有关联人员的账号、别的身份域、别的门店都不行。 */
    @Test
    void onlyTheAssignedTechnicianStarts() {
        withTechnician().run(context -> {
            var opened = paidWorkOrder(context);
            String task = opened.taskNos().getFirst();
            var flow = context.getBean(ServiceTaskWorkflowService.class);
            linkedPersonnel = "P2";
            refused(() -> flow.startTask("E", "S", "A", opened.workOrderNo(), task, taskRevision(task), "K1"),
                    ErrorCode.FORBIDDEN);
            linkedPersonnel = null;
            for (ThrowingCallable call : List.<ThrowingCallable>of(() -> flow.myTasks("E", "S", "A"),
                    () -> flow.startTask("E", "S", "A", opened.workOrderNo(), task, taskRevision(task), "K1"),
                    () -> flow.completeTask("E", "S", "A", opened.workOrderNo(), task, taskRevision(task), "K1"))) {
                assertThatThrownBy(call).isInstanceOfSatisfying(BizDetailedException.class, failure -> {
                    assertThat(failure.errorCode()).isEqualTo(ErrorCode.FORBIDDEN);
                    assertThat(failure.details()).isEqualTo(Map.of("reason", BeautyReasons.ACCOUNT_NOT_LINKED));
                });
            }
            linkedPersonnel = "P1";
            login(LoginUser.consumer("A", "customer"));
            refused(() -> flow.startTask("E", "S", "A", opened.workOrderNo(), task, taskRevision(task), "K1"),
                    ErrorCode.FORBIDDEN);
            login(LoginUser.merchant("A", "operator"));
            refused(() -> flow.startTask("E", "OTHER", "A", opened.workOrderNo(), task, taskRevision(task), "K1"),
                    ErrorCode.NOT_FOUND);
            nothingStarted(task);
        });
    }

    /** 向零售查付款期间本人关联被解除：查完再核一次，不开工。 */
    @Test
    void currentLinkIsRepeatedAfterAskingRetail() {
        withTechnician().run(context -> {
            var opened = paidWorkOrder(context);
            String task = opened.taskNos().getFirst();
            sql.update("UPDATE bty_service_submission SET trade_state='AWAITING_PAYMENT'"
                    + " WHERE action='APPOINTMENT_PREPAY'");
            onRetailRead = () -> linkedPersonnel = null;
            refused(() -> context.getBean(ServiceTaskWorkflowService.class).startTask("E", "S", "A",
                    opened.workOrderNo(), task, taskRevision(task), "K1"), ErrorCode.FORBIDDEN);
            nothingStarted(task);
        });
    }
}
