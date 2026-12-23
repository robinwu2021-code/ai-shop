package ai.neargo.shop.beauty.scenario;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.beauty.dto.CancelAppointmentReq;
import ai.neargo.shop.beauty.dto.CancelWorkOrderReq;
import ai.neargo.shop.beauty.dto.CreateMyAppointmentReq;
import ai.neargo.shop.beauty.dto.ServiceSubmissionVO;
import ai.neargo.shop.beauty.dto.WorkOrderVO;
import ai.neargo.shop.beauty.entity.BtyServiceSubmission.TradeState;
import ai.neargo.shop.beauty.service.AppointmentService;
import ai.neargo.shop.beauty.service.ServiceSubmissionService;
import ai.neargo.shop.beauty.service.WorkOrderItemService;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.trade.IndustryStoreOrderPort.CreateCommand;
import ai.neargo.shop.spi.trade.IndustryStoreOrderPort.View;

import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationContext;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;

/** 建单一直失败的结账怎么收场（TDD-美业卡住的结账收场；真实 MySQL，零售是受控假端口）。 */
class StuckCheckoutIT extends StoreSaleFixture {
    private static final String FAILED = "CHECKOUT_FAILED";
    private static final String UNCONFIRMED = "CHECKOUT_UNCONFIRMED";

    /** AC1、AC8：这次的内容每次都报错，撤单照样能成，时段放开，零售只留一张取消了的单。 */
    @Test
    void checkoutThatCanNeverBeBuiltIsClosedWithTheVisit() {
        withTechnician().run(context -> {
            var opened = arrived(context);
            var stuck = stuck(context, opened);
            assertThat(stuck.tradeState()).isEqualTo(TradeState.UNKNOWN);

            var request = new CancelWorkOrderReq(workOrderRevision(opened), List.of(), "客人走了");
            var service = context.getBean(WorkOrderItemService.class);
            service.cancel("E", "S", "A", opened.workOrderNo(), request, "CANCEL");
            assertThat(workOrderStatus(opened)).isEqualTo("VOIDED");
            assertThat(holdStatus()).isEqualTo("RELEASED");
            assertThat(reserved()).isZero();
            assertThat(retail.values()).singleElement().satisfies(order -> {
                assertThat(order.clientOrderNo()).isEqualTo(stuck.submissionNo());
                assertThat(order.status()).isEqualTo(View.CANCELLED);
            });
            assertThat(state(stuck)).isEqualTo(TradeState.CANCELLED);
            assertThat(failure(stuck)).isEqualTo(FAILED);

            int asked = creates.size();
            service.cancel("E", "S", "A", opened.workOrderNo(), request, "CANCEL");
            observedAgo(stuck.submissionNo(), Duration.ofHours(1));
            runRecoveryJob(context);
            assertThat(creates).hasSize(asked);
            assertThat(audits).filteredOn(entry -> entry.startsWith("BEAUTY_CHECKOUT_ABANDON|"
                    + opened.workOrderNo())).hasSize(1);
            assertThat(audits).filteredOn(entry -> entry.startsWith("BEAUTY_WORK_ORDER_CANCEL")).hasSize(1);
            // 时段真的放开了
            assertThat(book(context, 1, CreateMyAppointmentReq.AT_STORE, "NEXT").status()).isEqualTo("CONFIRMED");
        });
    }

    /** AC1：占号单被零售明确拒绝，也就是没有这张单、也没建出来：放开。 */
    @Test
    void refusedStandInAlsoReleasesTheCheckout() {
        withTechnician().run(context -> {
            var opened = arrived(context);
            var stuck = stuck(context, opened);
            onCreate = command -> {
                if (standIn(command)) throw BizException.of(ErrorCode.NOT_FOUND);
            };
            cancel(context, opened, "CANCEL");
            assertThat(workOrderStatus(opened)).isEqualTo("VOIDED");
            assertThat(reserved()).isZero();
            assertThat(retail).isEmpty();
            assertThat(state(stuck)).isEqualTo(TradeState.REJECTED);
            assertThat(failure(stuck)).isEqualTo(FAILED);
        });
    }

    /** AC5：零售对什么都报错，分不清有没有建成：不放开、什么都不改；零售好了，恢复任务自己收场，可以重新结账。 */
    @Test
    void nothingIsReleasedWhileRetailCannotAnswer() {
        withTechnician().run(context -> {
            var opened = arrived(context);
            unbuildable = command -> true;
            var stuck = resubmit(context, opened.workOrderNo(), "SALE", opened.taskNos());
            int held = reserved();
            for (String key : List.of("C1", "C2")) {
                conflict(() -> cancel(context, opened, key), UNCONFIRMED);
            }
            assertThat(state(stuck)).isEqualTo(TradeState.UNKNOWN);
            assertThat(workOrderStatus(opened)).isEqualTo("OPEN");
            assertThat(reserved()).isEqualTo(held);

            unbuildable = command -> false;
            observedAgo(stuck.submissionNo(), Duration.ofSeconds(31));
            runRecoveryJob(context);
            // 已经决定收场：来的单不绑任务，只取消
            assertThat(state(stuck)).isEqualTo(TradeState.CANCELLED);
            assertThat(count("SELECT COUNT(*) FROM bty_trade_binding")).isZero();
            assertThat(resubmit(context, opened.workOrderNo(), "SALE-2", opened.taskNos()).tradeState())
                    .isEqualTo(TradeState.AWAITING_PAYMENT);
        });
    }

    /** AC2、AC3：建单还在路上，取消被拒，续做不另送；那次建成后照常收款。 */
    @Test
    void cancelIsRefusedWhileTheOrderIsBeingPlaced() {
        withTechnician().run(context -> {
            var opened = arrived(context);
            var gate = new Gate();
            onCreate = command -> gate.hold();
            var placing = async(() -> resubmit(context, opened.workOrderNo(), "SALE", opened.taskNos()));
            gate.awaitArrival();

            conflict(() -> cancel(context, opened, "C1"), UNCONFIRMED);
            String number = creates.getFirst().clientOrderNo();
            assertThat(context.getBean(ServiceSubmissionService.class).resume("E", "S", "A", number).tradeState())
                    .isEqualTo(TradeState.PLACING);
            assertThat(creates).hasSize(1);

            gate.open();
            assertThat(placing.get(20, TimeUnit.SECONDS).tradeState()).isEqualTo(TradeState.AWAITING_PAYMENT);
            assertThat(workOrderStatus(opened)).isEqualTo("OPEN");
            cancel(context, opened, "C2");
            assertThat(retail.values()).singleElement().extracting(View::status).isEqualTo(View.CANCELLED);
        });
    }

    /** AC3：取消先到，续做只看到正在收场，不会把单又建起来。 */
    @Test
    void resumeDoesNotRevivePlacementBeingCancelled() {
        withTechnician().run(context -> {
            var opened = arrived(context);
            var stuck = stuck(context, opened);
            var gate = new Gate();
            onCreate = command -> { if (standIn(command)) gate.hold(); };
            var cancelling = async(() -> { cancel(context, opened, "CANCEL"); return true; });
            gate.awaitArrival();
            int asked = creates.size();

            var seen = context.getBean(ServiceSubmissionService.class).resume("E", "S", "A", stuck.submissionNo());
            assertThat(seen.tradeState()).isEqualTo(TradeState.PLACING);
            assertThat(seen.blockingReasons()).containsExactly(FAILED);
            assertThat(creates).hasSize(asked);

            gate.open();
            assertThat(cancelling.get(20, TimeUnit.SECONDS)).isTrue();
            assertThat(workOrderStatus(opened)).isEqualTo("VOIDED");
            assertThat(retail.values()).singleElement().extracting(View::status).isEqualTo(View.CANCELLED);
        });
    }

    /** AC3：认领过期后被接手、又被零售拒绝，原来那次才把单建成：这张单没人认，随即取消。 */
    @Test
    void orderArrivingAfterTheCheckoutEndedIsCancelled() {
        withTechnician().run(context -> {
            var opened = arrived(context);
            var gate = new Gate();
            onCreate = command -> gate.hold();
            var slow = async(() -> resubmit(context, opened.workOrderNo(), "SALE", opened.taskNos()));
            gate.awaitArrival();
            String number = creates.getFirst().clientOrderNo();
            observedAgo(number, Duration.ofSeconds(31));
            onCreate = command -> { throw BizException.of(ErrorCode.PRICE_CHANGED); };
            assertThat(context.getBean(ServiceSubmissionService.class).resume("E", "S", "A", number).tradeState())
                    .isEqualTo(TradeState.REJECTED);

            gate.open();
            assertThat(slow.get(20, TimeUnit.SECONDS).tradeState()).isEqualTo(TradeState.REJECTED);
            assertThat(retail.values()).singleElement().extracting(View::status).isEqualTo(View.CANCELLED);
            assertThat(count("SELECT COUNT(*) FROM bty_trade_binding")).isZero();
        });
    }

    /** AC4：零售建成了、只是没收到答复：续做认回那张。 */
    @Test
    void builtOrderIsRecognisedByResume() {
        withTechnician().run(context -> {
            var opened = arrived(context);
            var pending = lost(context, opened);
            var resumed = context.getBean(ServiceSubmissionService.class).resume("E", "S", "A",
                    pending.submissionNo());
            assertThat(resumed.tradeState()).isEqualTo(TradeState.AWAITING_PAYMENT);
            assertThat(retail).hasSize(1);
        });
    }

    /** AC4：建成又收了钱的，撤单被拒，记成已付并绑着任务；再撤还是一样。 */
    @Test
    void builtAndPaidOrderCannotBeCancelled() {
        withTechnician().run(context -> {
            var opened = arrived(context);
            var pending = lost(context, opened);
            retailMoves("SO1", View.PAID, 1000);
            for (String key : List.of("C1", "C2")) {
                conflict(() -> cancel(context, opened, key), "ALREADY_PAID");
            }
            assertThat(state(pending)).isEqualTo(TradeState.PAID);
            assertThat(cancels).isEmpty();
            assertThat(count("SELECT COUNT(*) FROM bty_trade_binding WHERE source_no='SO1'")).isOne();
            assertThat(workOrderStatus(opened)).isEqualTo("OPEN");
        });
    }

    /** AC4：收场时才发现号上那张已经付了：不放开，留给门店退款。 */
    @Test
    void paidOrderFoundWhileGivingUpIsKept() {
        withTechnician().run(context -> {
            var opened = arrived(context);
            var stuck = stuck(context, opened);
            onCreate = command -> {
                if (standIn(command)) retail.put(command.clientOrderNo(), new View("SO-OLD", command.clientOrderNo(),
                        View.PAID, command.currency(), 1000, 1000));
            };
            refuseCancel = true;
            conflict(() -> cancel(context, opened, "CANCEL"), "ALREADY_PAID");
            assertThat(state(stuck)).isEqualTo(TradeState.PAID);
            assertThat(workOrderStatus(opened)).isEqualTo("OPEN");
            assertThat(reserved()).isPositive();
        });
    }

    /** AC6：没人去取消也不会无限重试：满五次判定建不成，任务放开，可以重新结账。 */
    @Test
    void repeatedFailureEndsTheCheckout() {
        withTechnician().run(context -> {
            var opened = arrived(context);
            var stuck = stuck(context, opened);
            for (int attempt = 2; attempt <= 5; attempt++) {
                assertThat(state(stuck)).isEqualTo(TradeState.UNKNOWN);
                observedAgo(stuck.submissionNo(), Duration.ofSeconds(31));
                runRecoveryJob(context);
            }
            assertThat(state(stuck)).isEqualTo(TradeState.CANCELLED);
            assertThat(failure(stuck)).isEqualTo(FAILED);
            assertThat(creates).filteredOn(command -> !standIn(command)).hasSize(5);
            assertThat(context.getBean(ServiceSubmissionService.class).getSubmission("E", "S", "A",
                    stuck.submissionNo()).blockingReasons()).containsExactly(FAILED);

            unbuildable = command -> false;
            assertThat(resubmit(context, opened.workOrderNo(), "SALE-2", opened.taskNos()).tradeState())
                    .isEqualTo(TradeState.AWAITING_PAYMENT);
        });
    }

    /** AC7：旧包冻结的 64 位行号，续做时截成 32 位，建得成、绑得上；之后照常撤单。 */
    @Test
    void frozenLongLineRefsCanBeResumed() {
        withTechnician().run(context -> {
            var opened = arrived(context);
            var stuck = stuck(context, opened);
            String ref = creates.getFirst().lines().getFirst().sourceBatchNo();
            sql.update("UPDATE bty_service_submission SET frozen_command=REPLACE(frozen_command,?,?)"
                    + " WHERE submission_no=?", ref, ref + "0123456789abcdef0123456789abcdef", stuck.submissionNo());
            unbuildable = command -> false;

            assertThat(context.getBean(ServiceSubmissionService.class).resume("E", "S", "A", stuck.submissionNo())
                    .tradeState()).isEqualTo(TradeState.AWAITING_PAYMENT);
            assertThat(count("SELECT COUNT(*) FROM bty_trade_binding WHERE source_line_ref=?", ref)).isOne();
            cancel(context, opened, "CANCEL");
            assertThat(workOrderStatus(opened)).isEqualTo("VOIDED");
            assertThat(reserved()).isZero();
        });
    }

    /** AC9：顾客线上付的那张一直建不成，顾客自己也取消得了预约。 */
    @Test
    void customerCanCancelWhenThePrepaidOrderCannotBeBuilt() {
        withTechnician().run(context -> {
            unbuildable = command -> !standIn(command);
            var booked = book(context, 1, CreateMyAppointmentReq.ONLINE, "BOOK");
            assertThat(booked.payment().tradeState()).isEqualTo(TradeState.UNKNOWN);
            login(LoginUser.consumer("USR1", "customer"));
            context.getBean(AppointmentService.class).cancelMyAppointment("USR1", booked.appointmentNo(),
                    new CancelAppointmentReq(appointmentRevision(booked.appointmentNo()), "不来了"), "CANCEL");
            assertThat(appointmentStatus(booked.appointmentNo())).isEqualTo("CANCELLED");
            assertThat(reserved()).isZero();
            assertThat(retail.values()).singleElement().extracting(View::status).isEqualTo(View.CANCELLED);
        });
    }

    // ------------------------------------------------------------------ 共用

    /** 到店开了单，一项服务。 */
    private WorkOrderVO arrived(ApplicationContext context) {
        var booked = book(context, 1, CreateMyAppointmentReq.AT_STORE, "BOOK");
        var opened = arrive(context, booked.appointmentNo());
        login(LoginUser.merchant("A", "operator"));
        return opened;
    }

    /** 送审，零售对这次的内容每次都报错；最简单的占号单收得下。 */
    private ServiceSubmissionVO stuck(ApplicationContext context, WorkOrderVO opened) {
        unbuildable = command -> !standIn(command);
        return resubmit(context, opened.workOrderNo(), "SALE", opened.taskNos());
    }

    /** 零售建成了，答复丢了一次。 */
    private ServiceSubmissionVO lost(ApplicationContext context, WorkOrderVO opened) {
        loseResponse = true;
        var pending = resubmit(context, opened.workOrderNo(), "SALE", opened.taskNos());
        loseResponse = false;
        assertThat(pending.tradeState()).isEqualTo(TradeState.UNKNOWN);
        return pending;
    }

    private static boolean standIn(CreateCommand command) {
        return command.lines().size() == 1 && command.lines().getFirst().sourceBatchNo() == null;
    }

    private void cancel(ApplicationContext context, WorkOrderVO opened, String key) {
        context.getBean(WorkOrderItemService.class).cancel("E", "S", "A", opened.workOrderNo(),
                new CancelWorkOrderReq(workOrderRevision(opened), List.of(), "客人走了"), key);
    }

    private String state(ServiceSubmissionVO submission) {
        return column("trade_state", submission);
    }

    private String failure(ServiceSubmissionVO submission) {
        return column("failure_code", submission);
    }

    private String column(String name, ServiceSubmissionVO submission) {
        return sql.queryForObject("SELECT " + name + " FROM bty_service_submission WHERE submission_no=?",
                String.class, submission.submissionNo());
    }

    /** 另一台机器上的操作。 */
    private <T> CompletableFuture<T> async(Supplier<T> action) {
        return CompletableFuture.supplyAsync(() -> {
            login(LoginUser.merchant("A", "operator"));
            return action.get();
        });
    }

    /** 让一次请求停在零售那边，直到放行；只停第一次。 */
    private static final class Gate {
        private final CountDownLatch arrived = new CountDownLatch(1);
        private final CountDownLatch opened = new CountDownLatch(1);
        private final AtomicBoolean used = new AtomicBoolean();

        void hold() {
            if (!used.compareAndSet(false, true)) return;
            arrived.countDown();
            await(opened);
        }

        void awaitArrival() { await(arrived); }

        void open() { opened.countDown(); }

        private static void await(CountDownLatch latch) {
            try {
                assertThat(latch.await(20, TimeUnit.SECONDS)).isTrue();
            } catch (InterruptedException interrupted) {
                throw new IllegalStateException(interrupted);
            }
        }
    }
}
