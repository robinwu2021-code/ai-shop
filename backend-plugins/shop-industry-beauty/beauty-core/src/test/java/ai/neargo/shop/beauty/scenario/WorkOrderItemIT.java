package ai.neargo.shop.beauty.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.beauty.BeautyReasons;
import ai.neargo.shop.beauty.dto.AddWorkOrderItemReq;
import ai.neargo.shop.beauty.dto.CancelAppointmentReq;
import ai.neargo.shop.beauty.dto.CancelWorkOrderReq;
import ai.neargo.shop.beauty.dto.CloseWorkOrderReq;
import ai.neargo.shop.beauty.dto.CreateMyAppointmentReq;
import ai.neargo.shop.beauty.dto.SchedulingReportQuery;
import ai.neargo.shop.beauty.dto.UpdateServiceTaskExtensionReq;
import ai.neargo.shop.beauty.dto.WorkOrderDetailVO;
import ai.neargo.shop.beauty.dto.WorkOrderVO;
import ai.neargo.shop.beauty.entity.BtyServiceSubmission.TradeState;
import ai.neargo.shop.beauty.service.AppointmentService;
import ai.neargo.shop.beauty.service.SchedulingReportService;
import ai.neargo.shop.beauty.service.ServiceTaskWorkflowService;
import ai.neargo.shop.beauty.service.WorkOrderItemService;
import ai.neargo.shop.beauty.service.impl.StoreSaleCheckout;
import ai.neargo.shop.beauty.service.impl.WorkOrderItemServiceImpl;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.trade.IndustryStoreOrderPort.View;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.context.ApplicationContext;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/** 到店后加项、撤单撤项（TDD-美业加项撤单与排班维护 AC1–AC8；真实 MySQL，零售是受控假端口）。 */
class WorkOrderItemIT extends StoreSaleFixture {

    // ------------------------------------------------------------------ 加项

    /** AC1：加的项目带技师和时段，占用多出一段；一起付清后都能开工完工，工单收尾、能关单。 */
    @Test
    void addedItemIsScheduledPaidServedAndClosed() {
        withTechnician().run(context -> {
            var opened = arrived(context, 1);
            int before = reserved();
            var detail = add(context, opened, "P1", null, "ADD");
            assertThat(detail.tasks()).hasSize(2);
            assertThat(reserved()).isGreaterThan(before);
            assertThat(holdStatus()).isEqualTo("CONFIRMED");
            assertThat(unitStatuses(taskAt(2))).containsExactly("CONFIRMED");
            // 原来那项是顾客指定的；加的这项由店里选人，不当成顾客指定
            assertThat(sql.queryForList("SELECT requested_personnel_no FROM bty_appointment_item ORDER BY sequence_no",
                    String.class)).containsExactly("P1", null);
            assertThat(count("SELECT COUNT(*) FROM bty_appointment_revision WHERE status='CONFIRMED'")).isOne();
            assertThat(count("SELECT COUNT(*) FROM bty_appointment a JOIN bty_appointment_revision r"
                    + " ON r.appointment_no=a.appointment_no AND r.arrangement_revision=a.current_revision"
                    + " WHERE r.action='ADD_ITEM' AND r.end_at=a.end_at")).isOne();

            var sale = resubmit(context, opened.workOrderNo(), "SALE", List.of(taskAt(1), taskAt(2))).storeOrder();
            paid(context, sale.storeOrderNo(), 2000);
            startAt(context, opened.workOrderNo(), taskAt(1), 1);
            finishAt(context, opened.workOrderNo(), taskAt(1), 18);
            assertThat(workOrderStatus(opened)).isEqualTo("IN_SERVICE");
            startAt(context, opened.workOrderNo(), taskAt(2), 26);
            finishAt(context, opened.workOrderNo(), taskAt(2), 43);
            assertThat(workOrderStatus(opened)).isEqualTo("FINISHED");
            assertThat(holdStatus()).isEqualTo("FINISHED");
            assertThat(reserved()).isZero();
            context.getBean(ServiceTaskWorkflowService.class).closeWorkOrder("E", "S", "A", opened.workOrderNo(),
                    new CloseWorkOrderReq(workOrderRevision(opened)), "K-CLOSE");
            assertThat(workOrderStatus(opened)).isEqualTo("CLOSED");
        });
    }

    /** AC1：第一项正在做时也能加；第一项做完工单不收尾，等新加的做完。 */
    @Test
    void itemCanBeAddedWhileAnotherIsInService() {
        withTechnician().run(context -> {
            var opened = arrived(context, 1);
            paid(context, resubmit(context, opened.workOrderNo(), "SALE", opened.taskNos()).storeOrder()
                    .storeOrderNo(), 1000);
            startAt(context, opened.workOrderNo(), taskAt(1), 1);
            add(context, opened, "P1", null, "ADD");
            assertThat(cancels).isEmpty(); // 已付的不动
            assertThat(holdStatus()).isEqualTo("IN_USE");
            finishAt(context, opened.workOrderNo(), taskAt(1), 18);
            assertThat(workOrderStatus(opened)).isEqualTo("IN_SERVICE");

            conflict(() -> startAt(context, opened.workOrderNo(), taskAt(2), 26), "TRADE_ORDER_UNPAID");
            paid(context, resubmit(context, opened.workOrderNo(), "SALE-2", List.of(taskAt(2))).storeOrder()
                    .storeOrderNo(), 1000);
            startAt(context, opened.workOrderNo(), taskAt(2), 27);
            finishAt(context, opened.workOrderNo(), taskAt(2), 43);
            assertThat(workOrderStatus(opened)).isEqualTo("FINISHED");
        });
    }

    /** AC2：指定的技师那个时间排不出，什么都不改（未付的单也不取消）。 */
    @Test
    void itemThatDoesNotFitChangesNothing() {
        withTechnician().run(context -> {
            var opened = arrived(context, 1);
            resubmit(context, opened.workOrderNo(), "SALE", opened.taskNos());
            long revision = workOrderRevision(opened);
            int before = reserved();
            assertThatThrownBy(() -> add(context, opened, "P1", start, "ADD")).isInstanceOf(BizException.class);
            assertThat(count("SELECT COUNT(*) FROM bty_service_task")).isOne();
            assertThat(reserved()).isEqualTo(before);
            assertThat(cancels).isEmpty();
            assertThat(workOrderRevision(opened)).isEqualTo(revision);
        });
    }

    /** AC3：出过账没付的单先取消，再结账是连新项目一起的一张单。 */
    @Test
    void unpaidOrderIsReplacedByOneCoveringTheAddedItem() {
        withTechnician().run(context -> {
            var opened = arrived(context, 1);
            String first = resubmit(context, opened.workOrderNo(), "SALE", opened.taskNos()).storeOrder()
                    .storeOrderNo();
            add(context, opened, null, null, "ADD");
            assertThat(cancels).hasSize(1);
            assertThat(tradeState(first)).isEqualTo(TradeState.CANCELLED);

            var second = resubmit(context, opened.workOrderNo(), "SALE-2", List.of(taskAt(1), taskAt(2)))
                    .storeOrder();
            assertThat(second.storeOrderNo()).isNotEqualTo(first);
            assertThat(creates.getLast().lines()).singleElement()
                    .satisfies(line -> assertThat(line.amountMinor()).isEqualTo(2000));
        });
    }

    /** 延长过的那一项还没做完，新加的从它现在的预计结束往后排（TDD-美业全店排程与超时 AC9）；没延长的看预约的结束。 */
    @Test
    void itemFollowsTheExtendedOne() {
        assertThat(addedWhileRunning(true)).isEqualTo(60);
    }

    @Test
    void itemFollowsTheRunningOne() {
        assertThat(addedWhileRunning(false)).isEqualTo(25);
    }

    /** 第一项做着时加一项：新项目从第几分占起。 */
    private int addedWhileRunning(boolean extended) {
        var from = new AtomicInteger();
        withTechnician().run(context -> {
            var booked = book(context, 1, CreateMyAppointmentReq.ONLINE, "BOOK");
            paid(context, booked.payment().storeOrderNo(), 1000);
            var opened = arrive(context, booked.appointmentNo());
            String task = taskAt(1);
            startAt(context, opened.workOrderNo(), task, 1);
            if (extended) {
                context.getBean(ServiceTaskWorkflowService.class).updateExtension("E", "S", "A",
                        opened.workOrderNo(), task, new UpdateServiceTaskExtensionReq(
                                taskRevision(task).expectedTaskRevision(), start.plusMinutes(60), false), "EXTEND");
            }
            add(context, opened, null, null, "ADD");
            from.set(sql.queryForObject("SELECT TIMESTAMPDIFF(MINUTE,?,MIN(start_at)) FROM rsv_booking_unit"
                    + " WHERE status='CONFIRMED'", Integer.class, start.toLocalDateTime()));
        });
        return from.get();
    }

    /** AC3：零售正在收款时不能加，什么都不改。 */
    @Test
    void itemCannotBeAddedWhileRetailIsCollecting() {
        withTechnician().run(context -> {
            var opened = arrived(context, 1);
            String order = resubmit(context, opened.workOrderNo(), "SALE", opened.taskNos()).storeOrder()
                    .storeOrderNo();
            refuseCancel = true;
            conflict(() -> add(context, opened, null, null, "ADD"), StoreSaleCheckout.PAYMENT_IN_PROGRESS);
            assertThat(count("SELECT COUNT(*) FROM bty_service_task")).isOne();
            assertThat(tradeState(order)).isEqualTo(TradeState.AWAITING_PAYMENT);
        });
    }

    /** 同键重放只加一项；同键换内容冲突；旧版本冲突。 */
    @Test
    void sameKeyAddsOnce() {
        withTechnician().run(context -> {
            var opened = arrived(context, 1);
            var service = context.getBean(WorkOrderItemService.class);
            var request = new AddWorkOrderItemReq(workOrderRevision(opened), "SKU", null, null);
            service.addItem("E", "S", "A", opened.workOrderNo(), request, "ADD");
            var replay = service.addItem("E", "S", "A", opened.workOrderNo(), request, "ADD");
            assertThat(replay.tasks()).hasSize(2);
            assertThat(audits).filteredOn(entry -> entry.startsWith("BEAUTY_WORK_ORDER_ADD_ITEM")).hasSize(1);
            assertThatThrownBy(() -> service.addItem("E", "S", "A", opened.workOrderNo(),
                    new AddWorkOrderItemReq(request.expectedRevision(), "SKU", "P1", null), "ADD"))
                    .isInstanceOf(BizException.class);
            assertThatThrownBy(() -> service.addItem("E", "S", "A", opened.workOrderNo(), request, "OTHER"))
                    .isInstanceOf(BizException.class);
            assertThat(count("SELECT COUNT(*) FROM bty_service_task")).isEqualTo(2);
        });
    }

    /** 以前不经预约开的工单（已不能再开）没有占用可加；没有权限的不能加。 */
    @Test
    void workOrderWithoutAppointmentCannotTakeMoreItems() {
        business().run(context -> {
            var opened = open(context, 1, "OPEN");
            sql.update("UPDATE bty_work_order SET appointment_no=NULL");
            conflict(() -> add(context, opened, null, null, "ADD"), WorkOrderItemServiceImpl.RESOURCE_PLAN_REQUIRED);
            allowed = false;
            assertThatThrownBy(() -> add(context, opened, null, null, "ADD-2"))
                    .isInstanceOfSatisfying(BizException.class,
                            failure -> assertThat(failure.errorCode()).isEqualTo(ErrorCode.FORBIDDEN));
        });
    }

    // ------------------------------------------------------------------ 撤单、撤项

    /** AC5、AC8：到店没付就走，整单撤掉，时段放出来别人能约；报表仍算到店。 */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void arrivedCustomerWhoLeavesUnpaidIsCancelled(boolean billed) {
        withTechnician().run(context -> {
            var booked = book(context, 2, CreateMyAppointmentReq.AT_STORE, "BOOK");
            var opened = arrive(context, booked.appointmentNo());
            String order = !billed ? null
                    : resubmit(context, opened.workOrderNo(), "SALE", opened.taskNos()).storeOrder().storeOrderNo();
            var request = new CancelWorkOrderReq(workOrderRevision(opened), List.of(), "顾客临时有事");
            var service = context.getBean(WorkOrderItemService.class);
            service.cancel("E", "S", "A", opened.workOrderNo(), request, "CANCEL");
            assertThat(workOrderStatus(opened)).isEqualTo("VOIDED");
            assertThat(taskStatus(taskAt(1))).isEqualTo("VOIDED");
            assertThat(appointmentStatus(booked.appointmentNo())).isEqualTo("CANCELLED");
            assertThat(sql.queryForObject("SELECT cancel_reason FROM bty_appointment", String.class))
                    .isEqualTo("顾客临时有事");
            assertThat(holdStatus()).isEqualTo("RELEASED");
            assertThat(reserved()).isZero();
            if (billed) assertThat(tradeState(order)).isEqualTo(TradeState.CANCELLED);
            // 同键重放：不再改动
            long revision = workOrderRevision(opened);
            service.cancel("E", "S", "A", opened.workOrderNo(), request, "CANCEL");
            assertThat(workOrderRevision(opened)).isEqualTo(revision);
            // 审计只记一条，重放不多记
            assertThat(audits).filteredOn(entry -> entry.startsWith("BEAUTY_WORK_ORDER_CANCEL"))
                    .containsExactly("BEAUTY_WORK_ORDER_CANCEL|" + opened.workOrderNo() + "|撤單：顾客临时有事|!");

            var report = context.getBean(SchedulingReportService.class).scheduling("E", "S", "A",
                    new SchedulingReportQuery(start.minusHours(1), start.plusHours(1)));
            assertThat(report.arrivals()).isOne();
            assertThat(report.cancellations()).isZero();
            assertThat(book(context, 1, CreateMyAppointmentReq.AT_STORE, "NEXT").status()).isEqualTo("CONFIRMED");
        });
    }

    /** TDD-美业关键动作审计 AC2：顾客自己预约不记，店员代客取消记一条，同键重放不多记。 */
    @Test
    void onlyStaffActionsOnAppointmentsAreAudited() {
        withTechnician().run(context -> {
            var booked = book(context, 1, CreateMyAppointmentReq.AT_STORE, "BOOK");
            assertThat(audits).isEmpty();
            login(LoginUser.merchant("A", "operator"));
            var request = new CancelAppointmentReq(appointmentRevision(booked.appointmentNo()), "客人改期");
            for (int i = 0; i < 2; i++) {
                context.getBean(AppointmentService.class).cancelAppointment("E", "S", "A", booked.appointmentNo(),
                        request, "CANCEL");
            }
            assertThat(audits).containsExactly(
                    "BEAUTY_APPOINTMENT_CANCEL|" + booked.appointmentNo() + "|代客取消預約：客人改期");
        });
    }

    /** AC5：H5 选了线上付但没付就到店的，同样能撤。 */
    @Test
    void unpaidPrepayOrderIsCancelledWithTheVisit() {
        withTechnician().run(context -> {
            var booked = book(context, 1, CreateMyAppointmentReq.ONLINE, "BOOK");
            var opened = arrive(context, booked.appointmentNo());
            cancel(context, opened, "CANCEL");
            assertThat(tradeState(booked.payment().storeOrderNo())).isEqualTo(TradeState.CANCELLED);
            assertThat(appointmentStatus(booked.appointmentNo())).isEqualTo("CANCELLED");
        });
    }

    /** AC6：只撤一项，它的时段放出来；同一张未付单上的另一项回到未结，付清后照常做完。 */
    @Test
    void oneItemCanBeDroppedFromAnUnpaidOrder() {
        withTechnician().run(context -> {
            var opened = arrived(context, 2);
            resubmit(context, opened.workOrderNo(), "SALE", opened.taskNos());
            cancel(context, opened, "CANCEL", taskAt(2));
            assertThat(taskStatus(taskAt(2))).isEqualTo("VOIDED");
            assertThat(unitStatuses(taskAt(2))).containsExactly("RELEASED");
            assertThat(unitStatuses(taskAt(1))).containsExactly("CONFIRMED");
            assertThat(workOrderStatus(opened)).isEqualTo("OPEN");

            var second = resubmit(context, opened.workOrderNo(), "SALE-2", List.of(taskAt(1))).storeOrder();
            paid(context, second.storeOrderNo(), 1000);
            startAt(context, opened.workOrderNo(), taskAt(1), 1);
            finishAt(context, opened.workOrderNo(), taskAt(1), 18);
            assertThat(workOrderStatus(opened)).isEqualTo("FINISHED");
        });
    }

    /** AC6：别的都做完了，撤掉最后一项，工单随即收尾。 */
    @Test
    void droppingTheLastOpenItemFinishesTheWorkOrder() {
        withTechnician().run(context -> {
            var opened = arrived(context, 1);
            paid(context, resubmit(context, opened.workOrderNo(), "SALE", opened.taskNos()).storeOrder()
                    .storeOrderNo(), 1000);
            startAt(context, opened.workOrderNo(), taskAt(1), 1);
            add(context, opened, null, null, "ADD");
            finishAt(context, opened.workOrderNo(), taskAt(1), 18);
            cancel(context, opened, "CANCEL", taskAt(2));
            assertThat(workOrderStatus(opened)).isEqualTo("FINISHED");
            assertThat(holdStatus()).isEqualTo("FINISHED");
            assertThat(reserved()).isZero();
        });
    }

    /** 5.45：没收过钱的单取消被拒，不说「已收款」；收过一部分的才说。被拒时一项都不撤，之后能取消了照常撤。 */
    @Test
    void refusedCancelSaysPaidOnlyWhenMoneyWasReceived() {
        withTechnician().run(context -> {
            var opened = arrived(context, 1);
            String order = resubmit(context, opened.workOrderNo(), "SALE", opened.taskNos()).storeOrder()
                    .storeOrderNo();
            cancelFailure = BizException.of(ErrorCode.PAY_FORBIDDEN);
            unavailable(() -> cancel(context, opened, "C1"));
            cancelFailure = new IllegalStateException("controlled pay timeout");
            unavailable(() -> cancel(context, opened, "C2"));
            assertThat(tradeState(order)).isEqualTo(TradeState.AWAITING_PAYMENT);

            retailMoves(order, View.AWAITING_PAYMENT, 400);
            cancelFailure = BizException.of(ErrorCode.STORE_ORDER_STATE_INVALID);
            conflict(() -> cancel(context, opened, "C3"), StoreSaleCheckout.ALREADY_PAID);
            assertThat(taskStatus(taskAt(1))).isEqualTo("PENDING");

            retailMoves(order, View.AWAITING_PAYMENT, 0);
            cancelFailure = null;
            cancel(context, opened, "C4");
            assertThat(tradeState(order)).isEqualTo(TradeState.CANCELLED);
            assertThat(taskStatus(taskAt(1))).isEqualTo("VOIDED");
        });
    }

    private static void unavailable(org.assertj.core.api.ThrowableAssert.ThrowingCallable call) {
        assertThatThrownBy(call).isInstanceOfSatisfying(BizException.class, failure -> {
            assertThat(failure.errorCode()).isEqualTo(ErrorCode.BEAUTY_DEPENDENCY_UNAVAILABLE);
            assertThat(failure.args()).containsExactly(BeautyReasons.DEPENDENCY_UNAVAILABLE);
        });
    }

    /** AC7：付了的走退款、开工了的撤不了、正在收款的等收完；一项都不改。 */
    @Test
    void paidStartedOrCollectingItemsAreNotCancelled() {
        withTechnician().run(context -> {
            var opened = arrived(context, 2);
            String order = resubmit(context, opened.workOrderNo(), "SALE", List.of(taskAt(1))).storeOrder()
                    .storeOrderNo();
            refuseCancel = true;
            conflict(() -> cancel(context, opened, "C1", taskAt(1)), StoreSaleCheckout.PAYMENT_IN_PROGRESS);
            refuseCancel = false;
            paid(context, order, 1000);
            conflict(() -> cancel(context, opened, "C2", taskAt(1)), StoreSaleCheckout.ALREADY_PAID);
            conflict(() -> cancel(context, opened, "C3"), StoreSaleCheckout.ALREADY_PAID);
            startAt(context, opened.workOrderNo(), taskAt(1), 1);
            conflict(() -> cancel(context, opened, "C4"), WorkOrderItemServiceImpl.TASK_STARTED);
            assertThat(List.of(taskStatus(taskAt(1)), taskStatus(taskAt(2)))).containsExactly("IN_SERVICE", "PENDING");
        });
    }

    /** 占用放不掉时整笔回滚：任务还在，不留下撤了一半的单。 */
    @Test
    void cancelRollsBackWhenTheHoldCannotBeReleased() {
        withTechnician().run(context -> {
            var opened = arrived(context, 1);
            sql.update("UPDATE rsv_booking SET is_current=0");
            assertThatThrownBy(() -> cancel(context, opened, "CANCEL")).isInstanceOf(BizException.class);
            assertThat(taskStatus(taskAt(1))).isEqualTo("PENDING");
            assertThat(workOrderStatus(opened)).isEqualTo("OPEN");
        });
    }

    // ------------------------------------------------------------------ 共用

    /** 加项时标明是顾客指定的：只写在新加的那一项；没另说由谁做就排这一位。 */
    @Test
    void addedItemCanBeTheCustomersChoice() {
        withTechnician().run(context -> {
            var opened = arrived(context, 1);
            sql.update("UPDATE bty_appointment_item SET requested_personnel_no=NULL");
            login(LoginUser.merchant("A", "operator"));
            var request = new AddWorkOrderItemReq(workOrderRevision(opened), "SKU", null, null, "P1");
            context.getBean(WorkOrderItemService.class).addItem("E", "S", "A", opened.workOrderNo(), request, "ADD");
            assertThat(sql.queryForList("SELECT requested_personnel_no FROM bty_appointment_item ORDER BY sequence_no",
                    String.class)).containsExactly(null, "P1");
            // 同一个键换了指定就不是同一次请求
            assertThatThrownBy(() -> context.getBean(WorkOrderItemService.class).addItem("E", "S", "A",
                    opened.workOrderNo(), new AddWorkOrderItemReq(request.expectedRevision(), "SKU", null, null), "ADD"))
                    .isInstanceOf(BizException.class);
        });
    }

    private WorkOrderVO arrived(ApplicationContext context, int items) {
        return arrive(context, book(context, items, CreateMyAppointmentReq.AT_STORE, "BOOK").appointmentNo());
    }

    private WorkOrderDetailVO add(ApplicationContext context, WorkOrderVO opened, String personnel, OffsetDateTime at,
            String key) {
        login(LoginUser.merchant("A", "operator"));
        return context.getBean(WorkOrderItemService.class).addItem("E", "S", "A", opened.workOrderNo(),
                new AddWorkOrderItemReq(workOrderRevision(opened), "SKU", personnel, at), key);
    }

    private WorkOrderDetailVO cancel(ApplicationContext context, WorkOrderVO opened, String key, String... taskNos) {
        login(LoginUser.merchant("A", "operator"));
        return context.getBean(WorkOrderItemService.class).cancel("E", "S", "A", opened.workOrderNo(),
                new CancelWorkOrderReq(workOrderRevision(opened), List.of(taskNos), "不做了"), key);
    }

    private List<String> unitStatuses(String task) {
        return sql.queryForList("SELECT DISTINCT u.status FROM rsv_booking_unit u JOIN bty_service_task t"
                + " ON u.source_line_ref LIKE CONCAT(t.appointment_item_no, ':%') WHERE t.task_no=?", String.class,
                task);
    }
}
