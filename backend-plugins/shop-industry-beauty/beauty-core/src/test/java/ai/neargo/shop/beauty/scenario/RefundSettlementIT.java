package ai.neargo.shop.beauty.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.neargo.shop.beauty.dto.CreateMyAppointmentReq;
import ai.neargo.shop.beauty.entity.BtyServiceSubmission.TradeState;
import ai.neargo.shop.beauty.service.impl.StoreSaleCheckout;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.spi.trade.IndustryStoreOrderPort.View;

import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationContext;

import java.time.Duration;
import java.util.List;

/**
 * 收退款收不了尾时系统自己补（TDD-美业收退款异常待办 规则 3–6）：没人认的未付单一直取消到成功；整单退款的通知丢了能补上；
 * 时段放不掉时退款照样记下，之后重试。
 */
class RefundSettlementIT extends StoreSaleFixture {
    private static final Duration DUE = Duration.ofMinutes(6);

    /** AC3：绑不上又取消被拒的未付单，下一轮接着取消。 */
    @Test
    void unpaidOrderNobodyOwnsIsCancelledUntilRetailAgrees() {
        business().run(context -> {
            String submission = orphan(context);
            assertThat(tradeState("SO1")).isEqualTo(TradeState.CANCELLING);

            refuseCancel = false;
            observedAgo(submission, Duration.ofMinutes(1));
            runRecoveryJob(context);
            assertThat(tradeState("SO1")).isEqualTo(TradeState.CANCELLED);
        });
    }

    /** AC3：等着取消的时候被顾客付掉，照实记已付。 */
    @Test
    void orphanPaidWhileBeingCancelledBecomesPaid() {
        business().run(context -> {
            String submission = orphan(context);
            retailMoves("SO1", View.PAID, 1000);
            observedAgo(submission, Duration.ofMinutes(1));
            runRecoveryJob(context);
            assertThat(tradeState("SO1")).isEqualTo(TradeState.PAID);
            assertThat(count("SELECT COUNT(*) FROM bty_trade_binding")).isZero();
        });
    }

    /** AC4：整单按金额退（零售不记份数）、通知丢了：恢复任务补上，时段放出。 */
    @Test
    void recoveryPicksUpAFullRefundWhoseNoticeIsLost() {
        withTechnician().run(context -> {
            var booked = book(context, 2, CreateMyAppointmentReq.ONLINE, "BOOK");
            String order = booked.payment().storeOrderNo();
            paid(context, order, 2000);
            var opened = arrive(context, booked.appointmentNo());
            retailMoves(order, View.REFUNDED, 2000);

            observedAgo(creates.getFirst().clientOrderNo(), DUE);
            runRecoveryJob(context);
            assertThat(tradeState(order)).isEqualTo(TradeState.REFUNDED);
            assertThat(List.of(taskStatus(taskAt(1)), taskStatus(taskAt(2)))).containsOnly("VOIDED");
            assertThat(workOrderStatus(opened)).isEqualTo("VOIDED");
            assertThat(appointmentStatus(booked.appointmentNo())).isEqualTo("CANCELLED");
            assertThat(reserved()).isZero();
        });
    }

    /** AC4：补上之前也开不了工。 */
    @Test
    void fullyRefundedTaskCannotStartEvenWithoutTheNotice() {
        withTechnician().run(context -> {
            var booked = book(context, 1, CreateMyAppointmentReq.ONLINE, "BOOK");
            String order = booked.payment().storeOrderNo();
            paid(context, order, 1000);
            var opened = arrive(context, booked.appointmentNo());
            retailMoves(order, View.REFUNDED, 1000);

            assertThatThrownBy(() -> startAt(context, opened.workOrderNo(), taskAt(1), 1))
                    .isInstanceOf(BizException.class);
            assertThat(taskStatus(taskAt(1))).isEqualTo("VOIDED");
            assertThat(tradeState(order)).isEqualTo(TradeState.REFUNDED);
        });
    }

    /** 零售查不到时，已付的照常开工。 */
    @Test
    void paidTaskStillStartsWhileRetailIsUnreachable() {
        withTechnician().run(context -> {
            var booked = book(context, 1, CreateMyAppointmentReq.ONLINE, "BOOK");
            paid(context, booked.payment().storeOrderNo(), 1000);
            var opened = arrive(context, booked.appointmentNo());
            onRetailRead = () -> { throw new IllegalStateException("retail down"); };
            startAt(context, opened.workOrderNo(), taskAt(1), 1);
            assertThat(taskStatus(taskAt(1))).isEqualTo("IN_SERVICE");
        });
    }

    /** AC4：线上付、还没到店的预约，每 30 分钟查一次。 */
    @Test
    void recoveryPicksUpAFullRefundBeforeArrival() {
        business().run(context -> {
            var booked = book(context, 1, CreateMyAppointmentReq.ONLINE, "BOOK");
            String order = booked.payment().storeOrderNo();
            paid(context, order, 1000);
            retailMoves(order, View.REFUNDED, 1000);

            observedAgo(creates.getFirst().clientOrderNo(), Duration.ofMinutes(20));
            runRecoveryJob(context);
            assertThat(tradeState(order)).isEqualTo(TradeState.PAID);

            observedAgo(creates.getFirst().clientOrderNo(), Duration.ofMinutes(31));
            runRecoveryJob(context);
            assertThat(tradeState(order)).isEqualTo(TradeState.REFUNDED);
            assertThat(appointmentStatus(booked.appointmentNo())).isEqualTo("CANCELLED");
            assertThat(reserved()).isZero();
        });
    }

    /** AC5、AC6：占用引擎报错时退款照记；修好之后重试收尾，5 分钟内不重复试。 */
    @Test
    void fullRefundIsRecordedAndSettledLaterWhenTheSlotCannotBeReleased() {
        withTechnician().run(context -> {
            var booked = book(context, 2, CreateMyAppointmentReq.ONLINE, "BOOK");
            String order = booked.payment().storeOrderNo();
            paid(context, order, 2000);
            var opened = arrive(context, booked.appointmentNo());
            breakSlots();

            refundedInFull(context, order, 2000);
            assertThat(tradeState(order)).isEqualTo(TradeState.REFUNDED);
            assertThat(List.of(taskStatus(taskAt(1)), taskStatus(taskAt(2)))).containsOnly("VOIDED");
            assertThat(workOrderStatus(opened)).isEqualTo("OPEN");
            assertThat(appointmentStatus(booked.appointmentNo())).isEqualTo("ARRIVED");

            String submission = creates.getFirst().clientOrderNo();
            observedAgo(submission, DUE);
            runRecoveryJob(context);
            assertThat(workOrderStatus(opened)).isEqualTo("OPEN");
            repairSlots();
            // 刚试过，这一轮不试
            runRecoveryJob(context);
            assertThat(workOrderStatus(opened)).isEqualTo("OPEN");

            observedAgo(submission, DUE);
            runRecoveryJob(context);
            assertThat(workOrderStatus(opened)).isEqualTo("VOIDED");
            assertThat(appointmentStatus(booked.appointmentNo())).isEqualTo("CANCELLED");
            assertThat(reserved()).isZero();
        });
    }

    /** AC5、AC6：只退一项时也一样，另一项照常。 */
    @Test
    void lineRefundIsRecordedAndItsSlotReleasedLater() {
        withTechnician().run(context -> {
            var booked = book(context, 2, CreateMyAppointmentReq.ONLINE, "BOOK");
            String order = booked.payment().storeOrderNo();
            paid(context, order, 2000);
            var opened = arrive(context, booked.appointmentNo());
            breakSlots();
            retailRefundsPieceOf(order, taskAt(2));
            partRefundNotice(context, order, 2000);
            assertThat(List.of(taskStatus(taskAt(1)), taskStatus(taskAt(2)))).containsExactly("PENDING", "VOIDED");
            assertThat(reservedUnits()).isEqualTo(2);

            repairSlots();
            observedAgo(creates.getFirst().clientOrderNo(), DUE);
            runRecoveryJob(context);
            assertThat(reservedUnits()).isOne();
            assertThat(tradeState(order)).isEqualTo(TradeState.PAID);
            assertThat(workOrderStatus(opened)).isEqualTo("OPEN");
        });
    }

    /** AC5、AC6：还没到店就全额退，时段放不掉：预约留着，之后补取消。 */
    @Test
    void refundBeforeArrivalIsSettledLater() {
        business().run(context -> {
            var booked = book(context, 1, CreateMyAppointmentReq.ONLINE, "BOOK");
            String order = booked.payment().storeOrderNo();
            paid(context, order, 1000);
            breakSlots();
            refundedInFull(context, order, 1000);
            assertThat(tradeState(order)).isEqualTo(TradeState.REFUNDED);
            assertThat(appointmentStatus(booked.appointmentNo())).isEqualTo("CONFIRMED");

            repairSlots();
            observedAgo(creates.getFirst().clientOrderNo(), DUE);
            runRecoveryJob(context);
            assertThat(appointmentStatus(booked.appointmentNo())).isEqualTo("CANCELLED");
            assertThat(reserved()).isZero();
        });
    }

    // ------------------------------------------------------------------ 共用

    /** 建单结果不明期间任务没了，零售又不让取消：一张没人认的未付单。返回送审号。 */
    private String orphan(ApplicationContext context) {
        var root = open(context, 1, "OPEN");
        loseResponse = true;
        var pending = submit(context, root, "SALE", root.taskNos().getFirst());
        loseResponse = false;
        sql.update("UPDATE bty_service_task SET voided_qty=qty, status='VOIDED'");
        refuseCancel = true;
        context.getBean(StoreSaleCheckout.class).recover("E", pending.submissionNo());
        return pending.submissionNo();
    }
}
