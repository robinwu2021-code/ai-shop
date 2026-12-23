package ai.neargo.shop.beauty.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.beauty.dto.CloseWorkOrderReq;
import ai.neargo.shop.beauty.dto.CreateMyAppointmentReq;
import ai.neargo.shop.beauty.dto.StopServiceTaskReq;
import ai.neargo.shop.beauty.dto.WorkOrderDetailVO;
import ai.neargo.shop.beauty.dto.WorkOrderVO;
import ai.neargo.shop.beauty.service.ServiceTaskWorkflowService;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;

import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationContext;

import java.math.BigDecimal;

/** 提前结束与暂停不算参与时间（TDD-美业换人接手与提前结束 AC5、AC9–AC13；真实 MySQL 与占用引擎）。 */
class ServiceTaskStopIT extends StoreSaleFixture {
    private static final String LEFT = "客人先走";

    /** 预约 {@code qty} 项、线上付清、到店开单。 */
    private WorkOrderVO paidWorkOrder(ApplicationContext context, int qty) {
        var booked = book(context, qty, CreateMyAppointmentReq.ONLINE, "BOOK");
        paid(context, booked.payment().storeOrderNo(), 1000L * qty);
        var opened = arrive(context, booked.appointmentNo());
        login(LoginUser.merchant("A", "operator"));
        return opened;
    }

    private ServiceTaskWorkflowService flow(ApplicationContext context) {
        return context.getBean(ServiceTaskWorkflowService.class);
    }

    private void at(int minute) {
        clockAt = start.toInstant().plusSeconds(minute * 60L);
    }

    private WorkOrderDetailVO stop(ApplicationContext context, WorkOrderVO order, String task, String done, String key) {
        return flow(context).stopTask("E", "S", "A", order.workOrderNo(), task, request(task, done), key);
    }

    private StopServiceTaskReq request(String task, String done) {
        return new StopServiceTaskReq(taskRevision(task).expectedTaskRevision(), new BigDecimal(done), LEFT);
    }

    private void close(ApplicationContext context, WorkOrderVO order) {
        flow(context).closeWorkOrder("E", "S", "A", order.workOrderNo(),
                new CloseWorkOrderReq(workOrderRevision(order)), "K-CLOSE");
    }

    private static void refused(ThrowingCallable call, ErrorCode code) {
        assertThatThrownBy(call).isInstanceOfSatisfying(BizException.class,
                failure -> assertThat(failure.errorCode()).isEqualTo(code));
    }

    /** AC9：记做了多少、没做多少和原因；没做完的步骤跳过。 */
    @Test
    void stoppedTaskRecordsDoneAndUndone() {
        withTechnician().run(context -> {
            var opened = paidWorkOrder(context, 1);
            String task = taskAt(1);
            startAt(context, opened.workOrderNo(), task, 1);
            at(8);
            var stopped = stop(context, opened, task, "0.5", "K-STOP").tasks().getFirst();
            assertThat(stopped.status()).isEqualTo("DONE");
            assertThat(stopped.doneQty()).isEqualByComparingTo("0.5");
            assertThat(stopped.voidedQty()).isEqualByComparingTo("0.5");
            assertThat(stopped.steps()).singleElement().satisfies(s -> assertThat(s.status()).isEqualTo("SKIPPED"));
            assertThat(stopped.participations()).singleElement().satisfies(p -> assertThat(p.endedAt()).isNotNull());
            assertThat(sql.queryForObject("SELECT handover_reason FROM ind_assignment", String.class)).isEqualTo(LEFT);
            assertThat(count("SELECT COUNT(*) FROM bty_service_task WHERE finished_at IS NOT NULL")).isOne();
        });
    }

    /** AC9：做满的走完工；没开工的不能结束。 */
    @Test
    void doneQuantityMustBeLessThanTheWhole() {
        withTechnician().run(context -> {
            var opened = paidWorkOrder(context, 1);
            String task = taskAt(1);
            at(1);
            refused(() -> stop(context, opened, task, "0.5", "K-EARLY"), ErrorCode.CONFLICT);
            startAt(context, opened.workOrderNo(), task, 1);
            refused(() -> stop(context, opened, task, "1", "K-FULL"), ErrorCode.BAD_REQUEST);
            assertThat(taskStatus(task)).isEqualTo("IN_SERVICE");
        });
    }

    /** AC10：剩下的时段立即可约；工单收尾、能关单。 */
    @Test
    void stoppedTaskFreesTheRestAndOrderCloses() {
        withTechnician().run(context -> {
            var opened = paidWorkOrder(context, 1);
            startAt(context, opened.workOrderNo(), taskAt(1), 1);
            at(3);
            stop(context, opened, taskAt(1), "0.25", "K-STOP");
            assertThat(workOrderStatus(opened)).isEqualTo("FINISHED");
            assertThat(holdStatus()).isEqualTo("FINISHED");
            // 原来占到 20 分之后；准备 3 分钟，10 分的服务从 07 分占起，与 05 分那一格相接
            assertThat(book(context, 1, CreateMyAppointmentReq.AT_STORE, "NEXT", start.plusMinutes(10)).status())
                    .isEqualTo("CONFIRMED");
            login(LoginUser.merchant("A", "operator"));
            close(context, opened);
            assertThat(workOrderStatus(opened)).isEqualTo("CLOSED");
            assertThat(audits).contains("BEAUTY_TASK_STOP|" + opened.workOrderNo() + "|提前結束：" + LEFT,
                    "BEAUTY_WORK_ORDER_CLOSE|" + opened.workOrderNo() + "|關單");
        });
    }

    /** AC10：一项提前结束，另一项照做；暂停中也能结束，原因记在暂停时结束的那一段上。 */
    @Test
    void otherTasksContinueAfterOneStops() {
        withTechnician().run(context -> {
            var opened = paidWorkOrder(context, 2);
            startAt(context, opened.workOrderNo(), taskAt(1), 1);
            at(5);
            flow(context).pauseTask("E", "S", "A", opened.workOrderNo(), taskAt(1), taskRevision(taskAt(1)), "K-PAUSE");
            at(9);
            stop(context, opened, taskAt(1), "0.5", "K-STOP");
            assertThat(sql.queryForMap("SELECT handover_reason, TIMESTAMPDIFF(SECOND, started_at, ended_at) worked"
                    + " FROM ind_assignment")).containsEntry("handover_reason", LEFT).containsEntry("worked", 240L);
            assertThat(workOrderStatus(opened)).isEqualTo("IN_SERVICE");
            startAt(context, opened.workOrderNo(), taskAt(2), 26);
            finishAt(context, opened.workOrderNo(), taskAt(2), 40);
            close(context, opened);
            assertThat(workOrderStatus(opened)).isEqualTo("CLOSED");
        });
    }

    /** AC11：开了工但一点没做，记作废，工单照样收尾、关单；之后整单退款不改已了结的工单。 */
    @Test
    void startedButUndoneTaskIsVoidedAndOrderFinishes() {
        withTechnician().run(context -> {
            var opened = paidWorkOrder(context, 1);
            startAt(context, opened.workOrderNo(), taskAt(1), 1);
            at(2);
            stop(context, opened, taskAt(1), "0", "K-STOP");
            assertThat(taskStatus(taskAt(1))).isEqualTo("VOIDED");
            assertThat(workOrderStatus(opened)).isEqualTo("FINISHED");
            refundedInFull(context, "SO1", 1000);
            assertThat(workOrderStatus(opened)).isEqualTo("FINISHED");
            login(LoginUser.merchant("A", "operator"));
            close(context, opened);
            assertThat(workOrderStatus(opened)).isEqualTo("CLOSED");
        });
    }

    /** AC11：一项一点没做、另一项没开工就整单退款：工单在这里收尾，不会一直停在服务中。 */
    @Test
    void refundAfterUndoneTaskDoesNotLeaveOrderStuck() {
        withTechnician().run(context -> {
            var opened = paidWorkOrder(context, 2);
            startAt(context, opened.workOrderNo(), taskAt(1), 1);
            at(2);
            stop(context, opened, taskAt(1), "0", "K-STOP");
            assertThat(workOrderStatus(opened)).isEqualTo("IN_SERVICE");
            refundedInFull(context, "SO1", 2000);
            assertThat(taskStatus(taskAt(2))).isEqualTo("VOIDED");
            assertThat(workOrderStatus(opened)).isEqualTo("FINISHED");
            assertThat(holdStatus()).isEqualTo("FINISHED");
            assertThat(reserved()).isZero();
        });
    }

    /** AC5：暂停的时间不算参与；继续另起一段并接上前一段，步骤不重建。 */
    @Test
    void pauseIsNotCountedAsWork() {
        withTechnician().run(context -> {
            var opened = paidWorkOrder(context, 1);
            String task = taskAt(1);
            startAt(context, opened.workOrderNo(), task, 1);
            at(5);
            flow(context).pauseTask("E", "S", "A", opened.workOrderNo(), task, taskRevision(task), "K-PAUSE");
            startAt(context, opened.workOrderNo(), task, 10);
            finishAt(context, opened.workOrderNo(), task, 17);
            assertThat(sql.queryForList("SELECT TIMESTAMPDIFF(SECOND, started_at, ended_at) FROM ind_assignment"
                    + " ORDER BY id", Long.class)).containsExactly(240L, 420L);
            assertThat(sql.queryForList("SELECT handover_reason FROM ind_assignment ORDER BY id", String.class))
                    .containsExactly("TASK_PAUSED", "TASK_DONE");
            assertThat(count("SELECT COUNT(*) FROM ind_assignment n JOIN ind_assignment p"
                    + " ON p.assignment_no=n.previous_assignment_no")).isOne();
            assertThat(count("SELECT COUNT(*) FROM bty_service_step")).isOne();
        });
    }

    /** AC5：升级之前暂停的任务，那一段还开着：继续时接着用，不重复建。 */
    @Test
    void participationLeftOpenBeforeUpgradeIsReused() {
        withTechnician().run(context -> {
            var opened = paidWorkOrder(context, 1);
            String task = taskAt(1);
            startAt(context, opened.workOrderNo(), task, 1);
            sql.update("UPDATE bty_service_task SET status='PAUSED'");
            startAt(context, opened.workOrderNo(), task, 10);
            assertThat(count("SELECT COUNT(*) FROM ind_assignment")).isOne();
            finishAt(context, opened.workOrderNo(), task, 17);
            assertThat(count("SELECT COUNT(*) FROM ind_assignment WHERE ended_at IS NULL")).isZero();
        });
    }

    /** AC12：技师只能结束自己的；没有关联人员、能管预约的人可以结束。 */
    @Test
    void technicianHandlesOnlyOwnTasksAndManagerAny() {
        withTechnician().run(context -> {
            var opened = paidWorkOrder(context, 1);
            String task = taskAt(1);
            startAt(context, opened.workOrderNo(), task, 1);
            allowed = false; // 没有管预约的权限
            linkedPersonnel = "P2";
            refused(() -> stop(context, opened, task, "0.5", "K1"), ErrorCode.FORBIDDEN);
            linkedPersonnel = null;
            refused(() -> stop(context, opened, task, "0.5", "K2"), ErrorCode.FORBIDDEN);
            assertThat(taskStatus(task)).isEqualTo("IN_SERVICE");
            allowed = true;
            stop(context, opened, task, "0.5", "K3");
            assertThat(taskStatus(task)).isEqualTo("DONE");
        });
    }

    /** AC12、AC13：技师本人能结束；同键重放不再推进，换了内容冲突。 */
    @Test
    void sameKeyStopsOnce() {
        withTechnician().run(context -> {
            var opened = paidWorkOrder(context, 1);
            String task = taskAt(1);
            startAt(context, opened.workOrderNo(), task, 1);
            allowed = false;
            var request = request(task, "0.50");
            var first = flow(context).stopTask("E", "S", "A", opened.workOrderNo(), task, request, "K");
            var again = flow(context).stopTask("E", "S", "A", opened.workOrderNo(), task,
                    new StopServiceTaskReq(request.expectedTaskRevision(), new BigDecimal("0.5"), LEFT), "K");
            assertThat(again.tasks().getFirst().taskRevision()).isEqualTo(first.tasks().getFirst().taskRevision());
            refused(() -> stop(context, opened, task, "0.25", "K"), ErrorCode.CONFLICT);
        });
    }
}
