package ai.neargo.shop.beauty.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.beauty.BeautyReasons;
import ai.neargo.shop.beauty.dto.AddWorkOrderItemReq;
import ai.neargo.shop.beauty.dto.AppointmentItemReq;
import ai.neargo.shop.beauty.dto.AppointmentSummaryVO;
import ai.neargo.shop.beauty.dto.AppointmentVO;
import ai.neargo.shop.beauty.dto.ApproveServiceAftersaleReq;
import ai.neargo.shop.beauty.dto.CancelAppointmentReq;
import ai.neargo.shop.beauty.dto.CancelWorkOrderReq;
import ai.neargo.shop.beauty.dto.ChangeAppointmentReq;
import ai.neargo.shop.beauty.dto.CloseWorkOrderReq;
import ai.neargo.shop.beauty.dto.CreateAppointmentReq;
import ai.neargo.shop.beauty.dto.CreateMyAppointmentReq;
import ai.neargo.shop.beauty.dto.CreateServiceAftersaleReq;
import ai.neargo.shop.beauty.dto.PreviewAppointmentChangeReq;
import ai.neargo.shop.beauty.dto.PreviewAppointmentReq;
import ai.neargo.shop.beauty.dto.ServiceAftersaleActionReq;
import ai.neargo.shop.beauty.dto.ServiceAftersaleVO;
import ai.neargo.shop.beauty.dto.StopServiceTaskReq;
import ai.neargo.shop.beauty.entity.BtyServiceAftersale;
import ai.neargo.shop.beauty.entity.BtyWorkOrder;
import ai.neargo.shop.beauty.mapper.BeautyMappers;
import ai.neargo.shop.beauty.dto.MyWorkOrderBillVO;
import ai.neargo.shop.beauty.service.CustomerCheckoutService;
import ai.neargo.shop.beauty.service.AppointmentService;
import ai.neargo.shop.beauty.service.ReceptionService;
import ai.neargo.shop.beauty.service.ServiceAftersaleService;
import ai.neargo.shop.beauty.service.ServiceTaskWorkflowService;
import ai.neargo.shop.beauty.service.WorkOrderBillService;
import ai.neargo.shop.beauty.service.WorkOrderItemService;
import ai.neargo.shop.beauty.service.WorkOrderService;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.spi.approval.LightApprovalPort;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Set;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.ApplicationContext;

/** 批准了的补做免费排一次（TDD-美业核心流程补齐-第二批 5.29；真实 MySQL）。 */
class RedoAppointmentIT extends StoreSaleFixture {
    /** 第二次来比第一次晚几分钟。 */
    private static final int LATER = 180;

    private ApplicationContextRunner redo() {
        aftersaleHandlers = Set.of("B");
        return withTechnician().withBean(LightApprovalPort.class, ServiceAftersaleIT.Approvals::new);
    }

    /** 付清、做完一项，再批准补做。 */
    private ServiceAftersaleVO approved(ApplicationContext context) {
        var booked = book(context, 1, CreateMyAppointmentReq.ONLINE, "BOOK");
        paid(context, booked.payment().storeOrderNo(), 1000);
        var order = arrive(context, booked.appointmentNo()).workOrderNo();
        startAt(context, order, taskAt(1), 1);
        finishAt(context, order, taskAt(1), 15);
        var service = context.getBean(ServiceAftersaleService.class);
        var applied = service.create("E", "S", "A", new CreateServiceAftersaleReq(order, taskAt(1),
                ServiceAftersaleVO.REDO, null, "颜色不匀", List.of()), "APPLY");
        login(LoginUser.merchant("B", "manager"));
        var row = service.approve("E", "S", "B",
                new ApproveServiceAftersaleReq(applied.aftersaleNo(), applied.revision(), null));
        login(LoginUser.merchant("A", "operator"));
        return row;
    }

    private PreviewAppointmentReq plan(String aftersaleNo, int qty, OffsetDateTime at) {
        return new PreviewAppointmentReq("S", null, List.of(new AppointmentItemReq("SKU", qty)), List.of(), at, null,
                "P1", null, aftersaleNo);
    }

    private AppointmentVO schedule(ApplicationContext context, String aftersaleNo, String key) {
        return schedule(context, aftersaleNo, key, LATER);
    }

    private AppointmentVO schedule(ApplicationContext context, String aftersaleNo, String key, int minute) {
        var service = context.getBean(AppointmentService.class);
        var preview = service.previewAppointment("E", "S", "A", plan(aftersaleNo, 1, start.plusMinutes(minute)));
        return service.createAppointment("E", "S", "A", new CreateAppointmentReq(preview.previewNo(), null, List.of(),
                null, null, null, aftersaleNo), key);
    }

    private AppointmentSummaryVO summary(ApplicationContext context, String number) {
        return context.getBean(AppointmentService.class).getAppointment("E", "S", "A", number).appointment();
    }

    private ServiceAftersaleVO aftersale(ApplicationContext context) {
        return context.getBean(ServiceAftersaleService.class).list("E", "S", "A", false, null).getFirst();
    }

    /** AC9、AC10、AC12、AC13：排、开工、完工、关单都不收钱，也不建零售订单；做完售后自己了结，技师算做了一项。 */
    @Test
    void redoIsFreeFromBookingToClosing() {
        redo().run(context -> {
            var row = approved(context);
            int retailOrders = creates.size();
            var booked = schedule(context, row.aftersaleNo(), "REDO");
            assertThat(schedule(context, row.aftersaleNo(), "REDO", booked)).isEqualTo(booked.appointmentNo());
            assertThat(sql.queryForObject("SELECT customer_ref FROM bty_appointment WHERE appointment_no=?",
                    String.class, booked.appointmentNo())).isEqualTo("USR1");
            assertThat(aftersale(context).redoAppointmentNo()).isEqualTo(booked.appointmentNo());
            assertThat(summary(context, booked.appointmentNo())).satisfies(seen -> {
                assertThat(seen.aftersaleNo()).isEqualTo(row.aftersaleNo());
                assertThat(seen.paymentState()).isEqualTo(AppointmentSummaryVO.PAID);
            });

            login(LoginUser.consumer("USR1", "customer"));
            assertThat(context.getBean(AppointmentService.class).getMyAppointment("USR1", booked.appointmentNo())
                    .booking()).satisfies(mine -> {
                        assertThat(mine.priceMinor()).isZero();
                        assertThat(mine.paymentState()).isEqualTo(AppointmentSummaryVO.PAID);
                        assertThat(mine.availableActions()).doesNotContain("PAY").contains("CHANGE");
                    });

            var order = arrive(context, booked.appointmentNo()).workOrderNo();
            // 补做是另一笔预约、另一张单：顾客从补做的预约进的是补做那张
            login(LoginUser.consumer("USR1", "customer"));
            assertThat(context.getBean(AppointmentService.class).getMyAppointment("USR1", booked.appointmentNo())
                    .appointment().workOrderNo()).isEqualTo(order).isNotEqualTo(row.workOrderNo());
            login(LoginUser.merchant("A", "operator"));
            var workflow = context.getBean(ServiceTaskWorkflowService.class);
            assertThat(workflow.myTasks("E", "S", "A")).singleElement()
                    .satisfies(task -> assertThat(task.aftersaleNo()).isEqualTo(row.aftersaleNo()));
            assertThat(context.getBean(WorkOrderService.class).getWorkOrder("E", "S", "A", order).tasks())
                    .singleElement().satisfies(task -> assertThat(task.aftersaleNo()).isEqualTo(row.aftersaleNo()));
            startAt(context, order, taskAt(2), LATER + 1);
            finishAt(context, order, taskAt(2), LATER + 15);
            var done = aftersale(context);
            assertThat(done.status()).isEqualTo(BtyServiceAftersale.REDO_DONE);
            assertThat(done.redoneAt()).isNotNull();
            assertThat(summary(context, booked.appointmentNo()).paymentState()).isEqualTo(AppointmentSummaryVO.PAID);
            var bill = context.getBean(WorkOrderBillService.class).getBill("E", "S", "A", order);
            assertThat(bill.blockingReasons()).isEmpty();
            assertThat(bill.complete()).isTrue();
            login(LoginUser.consumer("USR1", "customer"));
            assertThat(context.getBean(CustomerCheckoutService.class).bill("USR1", order).payState())
                    .isEqualTo(MyWorkOrderBillVO.NONE);
            login(LoginUser.merchant("A", "operator"));

            workflow.closeWorkOrder("E", "S", "A", order, new CloseWorkOrderReq(version(order)), "CLOSE");
            assertThat(orderStatus(order)).isEqualTo(BtyWorkOrder.CLOSED);
            assertThat(creates).hasSize(retailOrders);
            // 原来做的一项照算，补做的又算一项
            assertThat(context.getBean(BeautyMappers.ServiceParticipationMapper.class).reportPersonnelWork("E", "S",
                    LocalDateTime.of(2000, 1, 1, 0, 0), LocalDateTime.of(2100, 1, 1, 0, 0))).singleElement()
                    .satisfies(work -> assertThat(((Number) work.get("n")).intValue()).isEqualTo(2));
            assertThat(audits).filteredOn(line -> line.startsWith("BEAUTY_AFTERSALE_REDO_")).hasSize(2);
        });
    }

    /** AC11：一条售后同时只能排一笔，排着的时候也不能手工点已补做；取消了、撤单了可以重排。 */
    @Test
    void oneRedoAtATime() {
        redo().run(context -> {
            var row = approved(context);
            var service = context.getBean(ServiceAftersaleService.class);
            var first = schedule(context, row.aftersaleNo(), "FIRST");
            reason(BeautyReasons.REDO_SCHEDULED, () -> schedule(context, row.aftersaleNo(), "SECOND"));
            reason(BeautyReasons.REDO_SCHEDULED, () -> service.complete("E", "S", "A",
                    new ServiceAftersaleActionReq(row.aftersaleNo(), aftersale(context).revision())));

            context.getBean(AppointmentService.class).cancelAppointment("E", "S", "A", first.appointmentNo(),
                    new CancelAppointmentReq(first.revision(), "改天"), "CANCEL");
            assertThat(aftersale(context).redoAppointmentNo()).isNull();
            // 签到了没开服务单就走的，取消后也能再排
            var gone = schedule(context, row.aftersaleNo(), "GONE");
            long seen = context.getBean(ReceptionService.class).checkIn("E", "S", "A",
                    request(gone.appointmentNo(), gone.revision()), "ARRIVE").revision();
            context.getBean(AppointmentService.class).cancelAppointment("E", "S", "A", gone.appointmentNo(),
                    new CancelAppointmentReq(seen, "走了"), "CANCEL_GONE");
            assertThat(aftersale(context).redoAppointmentNo()).isNull();
            var second = schedule(context, row.aftersaleNo(), "SECOND");
            assertThat(aftersale(context).redoAppointmentNo()).isEqualTo(second.appointmentNo());

            var order = arrive(context, second.appointmentNo()).workOrderNo();
            context.getBean(WorkOrderItemService.class).cancel("E", "S", "A", order,
                    new CancelWorkOrderReq(version(order), List.of(), "顾客走了"), "VOID");
            assertThat(aftersale(context).status()).isEqualTo(BtyServiceAftersale.REDO_PENDING);
            assertThat(aftersale(context).redoAppointmentNo()).isNull();
            schedule(context, row.aftersaleNo(), "THIRD");
        });
    }

    /** AC11、AC12：开了工一点没做的还能再排；做了一部分就提前结束的算补做过。 */
    @Test
    void stoppedRedoCountsOnlyWhenSomethingWasDone() {
        redo().run(context -> {
            var row = approved(context);
            var order = arrive(context, schedule(context, row.aftersaleNo(), "FIRST").appointmentNo()).workOrderNo();
            startAt(context, order, taskAt(2), LATER + 1);
            stop(context, order, taskAt(2), BigDecimal.ZERO);
            assertThat(aftersale(context).status()).isEqualTo(BtyServiceAftersale.REDO_PENDING);

            var again = arrive(context, schedule(context, row.aftersaleNo(), "AGAIN", LATER + 120).appointmentNo())
                    .workOrderNo();
            startAt(context, again, taskAt(3), LATER + 121);
            stop(context, again, taskAt(3), new BigDecimal("0.5"));
            assertThat(aftersale(context).status()).isEqualTo(BtyServiceAftersale.REDO_DONE);
        });
    }

    /** AC10：只放行那一项。换项目、多做、另收钱都不行；到店后加的照旧先付清才能开工。 */
    @Test
    void onlyTheApprovedServiceIsFree() {
        redo().run(context -> {
            var row = approved(context);
            var appointments = context.getBean(AppointmentService.class);
            reason(BeautyReasons.REDO_ITEMS_FIXED, () -> appointments.previewAppointment("E", "S", "A",
                    plan(row.aftersaleNo(), 2, start.plusMinutes(LATER))));
            // 照补做试排的预览，建的时候不说是补做就不成
            var preview = appointments.previewAppointment("E", "S", "A",
                    plan(row.aftersaleNo(), 1, start.plusMinutes(LATER)));
            assertThatThrownBy(() -> appointments.createAppointment("E", "S", "A",
                    new CreateAppointmentReq(preview.previewNo(), null, List.of(), null), "PLAIN"))
                    .isInstanceOf(BizException.class);

            var booked = schedule(context, row.aftersaleNo(), "REDO");
            reason(BeautyReasons.REDO_ITEMS_FIXED, () -> appointments.previewAppointmentChange("E", "S", "A",
                    booked.appointmentNo(), new PreviewAppointmentChangeReq(booked.revision(),
                            List.of(new AppointmentItemReq("SKU", 2)), start.plusMinutes(LATER), List.of())));
            login(LoginUser.consumer("USR1", "customer"));
            reason(BeautyReasons.REDO_FREE,
                    () -> appointments.payMyAppointment("USR1", booked.appointmentNo(), "PAY"));
            login(LoginUser.merchant("A", "operator"));
            var moved = appointments.previewAppointmentChange("E", "S", "A", booked.appointmentNo(),
                    new PreviewAppointmentChangeReq(booked.revision(), List.of(new AppointmentItemReq("SKU", 1)),
                            start.plusMinutes(LATER + 60), List.of()));
            appointments.changeAppointment("E", "S", "A", booked.appointmentNo(),
                    new ChangeAppointmentReq(moved.previewNo(), booked.revision(), null, null), "MOVE");

            var opened = arrive(context, booked.appointmentNo());
            String order = opened.workOrderNo();
            reason(BeautyReasons.REDO_FREE, () -> resubmit(context, order, "SALE", List.of(taskAt(2))));
            context.getBean(WorkOrderItemService.class).addItem("E", "S", "A", order,
                    new AddWorkOrderItemReq(version(order), "SKU", "P1", start.plusMinutes(LATER + 180)), "ADD");
            assertThat(context.getBean(WorkOrderBillService.class).getBill("E", "S", "A", order).blockingReasons())
                    .contains(BeautyReasons.UNBOUND_TASKS);
            // 顾客自己付：补做的那一项不算钱，只收到店后加的（TDD-美业顾客自助付款与加项确认 §2.4）
            customersMayPay();
            login(LoginUser.consumer("USR1", "customer"));
            var mine = context.getBean(CustomerCheckoutService.class).bill("USR1", order);
            assertThat(mine.dueMinor()).isEqualTo(1000);
            assertThat(mine.items()).extracting(MyWorkOrderBillVO.Item::state)
                    .containsExactly(MyWorkOrderBillVO.Item.UNPAID, MyWorkOrderBillVO.Item.FREE);
            login(LoginUser.merchant("A", "operator"));
            assertThat(summary(context, booked.appointmentNo()).paymentState())
                    .isEqualTo(AppointmentSummaryVO.PARTLY_PAID);
            startAt(context, order, taskAt(2), LATER + 61);
            finishAt(context, order, taskAt(2), LATER + 75);
            reason(BeautyReasons.TRADE_ORDER_UNPAID, () -> startAt(context, order, taskAt(3), LATER + 181));
        });
    }

    /** 5.56：原项目后来标成 0 元，补做照样能排、能改时间。 */
    @Test
    void redoIgnoresAZeroPrice() {
        redo().run(context -> {
            var row = approved(context);
            quotePrice = 0;
            storePrice = 0;
            var booked = schedule(context, row.aftersaleNo(), "REDO");
            var appointments = context.getBean(AppointmentService.class);
            var moved = appointments.previewAppointmentChange("E", "S", "A", booked.appointmentNo(),
                    new PreviewAppointmentChangeReq(booked.revision(), List.of(new AppointmentItemReq("SKU", 1)),
                            start.plusMinutes(LATER + 60), List.of()));
            assertThat(appointments.changeAppointment("E", "S", "A", booked.appointmentNo(),
                    new ChangeAppointmentReq(moved.previewNo(), booked.revision(), null, null), "MOVE")
                    .operationState()).isEqualTo("SUCCEEDED");
        });
    }

    private String schedule(ApplicationContext context, String aftersaleNo, String key, AppointmentVO booked) {
        String preview = sql.queryForObject("SELECT preview_no FROM bty_appointment_revision WHERE appointment_no=?",
                String.class, booked.appointmentNo());
        return context.getBean(AppointmentService.class).createAppointment("E", "S", "A", new CreateAppointmentReq(
                preview, null, List.of(), null, null, null, aftersaleNo), key).appointmentNo();
    }

    private void stop(ApplicationContext context, String order, String task, BigDecimal done) {
        clockAt = clockAt.plusSeconds(300);
        context.getBean(ServiceTaskWorkflowService.class).stopTask("E", "S", "A", order, task,
                new StopServiceTaskReq(taskRevision(task).expectedTaskRevision(), done, "顾客先走"), "STOP-" + task);
    }

    private long version(String order) {
        return sql.queryForObject("SELECT version FROM bty_work_order WHERE work_order_no=?", Long.class, order);
    }

    private String orderStatus(String order) {
        return sql.queryForObject("SELECT status FROM bty_work_order WHERE work_order_no=?", String.class, order);
    }

    private static void reason(String expected, ThrowingCallable call) {
        assertThatThrownBy(call).isInstanceOfSatisfying(BizException.class,
                failure -> assertThat(failure.args()).contains(expected));
    }
}
