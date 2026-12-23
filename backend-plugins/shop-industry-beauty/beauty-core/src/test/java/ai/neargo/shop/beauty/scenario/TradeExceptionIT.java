package ai.neargo.shop.beauty.scenario;

import org.springframework.test.util.AopTestUtils;
import org.springframework.test.util.ReflectionTestUtils;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.beauty.dto.CancelAppointmentReq;
import ai.neargo.shop.beauty.dto.CreateMyAppointmentReq;
import ai.neargo.shop.beauty.dto.RecordNoShowReq;
import ai.neargo.shop.beauty.dto.TradeExceptionVO;
import ai.neargo.shop.beauty.mapper.BeautyMappers;
import ai.neargo.shop.beauty.service.AppointmentService;
import ai.neargo.shop.beauty.service.TradeExceptionService;
import ai.neargo.shop.beauty.service.impl.StoreSaleCheckout;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.trade.IndustryStoreOrderPort.View;

import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationContext;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;

/** 收退款异常待办（TDD-美业收退款异常待办 AC1、AC2、AC6–AC8）：由现有状态查出来，处理好了自己消失。 */
class TradeExceptionIT extends StoreSaleFixture {
    /** AC1、AC7：付了却一项都没绑上；全额退掉就消失。 */
    @Test
    void paidOrderBoundToNothingIsListedUntilRefunded() {
        business().run(context -> {
            var root = paidButUnowned(context);
            assertThat(list(context)).singleElement().satisfies(item -> {
                assertThat(item.kind()).isEqualTo(TradeExceptionVO.PAID_UNUSED);
                assertThat(item.storeOrderNo()).isEqualTo("SO1");
                assertThat(item.workOrderNo()).isEqualTo(root);
                assertThat(item.currency()).isEqualTo("TWD");
                assertThat(item.paidMinor()).isEqualTo(1000);
                assertThat(item.refundedMinor()).isZero();
                assertThat(item.slotStartAt()).isNull();
                assertThat(item.observedAt()).isNotNull();
            });
            refundedInFull(context, "SO1", 1000);
            assertThat(list(context)).isEmpty();
        });
    }

    /**
     * 只退了一部分钱、这项服务没退的仍要列，退掉才算处理过；零售查不到时照样列出，只是没有金额。
     * （TDD-美业核心流程补齐 AC10）
     */
    @Test
    void listedUntilTheUnusedServiceItselfIsRefunded() {
        business().run(context -> {
            paidButUnowned(context);
            onRetailRead = () -> { throw new IllegalStateException("retail down"); };
            assertThat(list(context)).singleElement().satisfies(item -> {
                assertThat(item.storeOrderNo()).isEqualTo("SO1");
                assertThat(item.currency()).isNull();
                assertThat(item.paidMinor()).isNull();
            });
            onRetailRead = () -> {};
            retail.replaceAll((client, v) -> new View(v.storeOrderNo(), client, View.PAID, v.currency(),
                    v.totalMinor(), 1000, 300));
            assertThat(list(context)).singleElement()
                    .satisfies(item -> assertThat(item.refundedMinor()).isEqualTo(300));
            refundLookupFailure = new IllegalStateException("retail down");
            assertThat(list(context)).hasSize(1);
            refundLookupFailure = null;
            refundedPieces.put("SO1|" + creates.getFirst().lines().getFirst().sourceBatchNo(), 1);
            assertThat(list(context)).isEmpty();
        });
    }

    /** 两项都没用上，退了一项还剩一项：仍然列出，都退了才消失（TDD-美业核心流程补齐 AC10）。 */
    @Test
    void refundingOneOfTwoUnusedServicesKeepsItListed() {
        business().run(context -> {
            paidButUnowned(context, 2);
            // 同一个项目两份，零售是一行两份
            String line = "SO1|" + creates.getFirst().lines().getFirst().sourceBatchNo();
            refundedPieces.put(line, 1);
            retail.replaceAll((client, v) -> new View(v.storeOrderNo(), client, View.PAID, v.currency(),
                    v.totalMinor(), 2000, 1000));
            assertThat(list(context)).singleElement().satisfies(item -> {
                assertThat(item.kind()).isEqualTo(TradeExceptionVO.PAID_UNUSED);
                assertThat(item.refundedMinor()).isEqualTo(1000);
            });
            // 给店长的提醒走同一口径
            List<?> reminded = ReflectionTestUtils.invokeMethod((Object) AopTestUtils.getTargetObject(
                    context.getBean(TradeExceptionService.class)), "unhandled",
                    LocalDateTime.now(ZoneOffset.UTC).plusDays(1));
            assertThat(reminded).hasSize(1);
            refundedPieces.put(line, 2);
            assertThat(list(context)).isEmpty();
        });
    }

    /** 正常的不列：绑好的、还没到店的、到店绑上的。 */
    @Test
    void ordersInNormalUseAreNotListed() {
        withTechnician().run(context -> {
            var booked = book(context, 2, CreateMyAppointmentReq.ONLINE, "BOOK");
            String order = booked.payment().storeOrderNo();
            assertThat(list(context)).isEmpty();
            paid(context, order, 2000);
            assertThat(list(context)).isEmpty();
            arrive(context, booked.appointmentNo());
            assertThat(list(context)).isEmpty();
            retailRefundsPieceOf(order, taskAt(2));
            partRefundNotice(context, order, 2000);
            assertThat(taskStatus(taskAt(2))).isEqualTo("VOIDED");
            assertThat(list(context)).isEmpty();
        });
    }

    /** AC2：线上付过、门店取消了预约，款还没退。 */
    @Test
    void paidAppointmentCancelledByTheStoreIsListed() {
        business().run(context -> {
            var booked = book(context, 1, CreateMyAppointmentReq.ONLINE, "BOOK");
            paid(context, "SO1", 1000);
            login(LoginUser.merchant("A", "operator"));
            context.getBean(AppointmentService.class).cancelAppointment("E", "S", "A", booked.appointmentNo(),
                    new CancelAppointmentReq(appointmentRevision(booked.appointmentNo()), "store closed"), "CANCEL");
            assertThat(list(context)).singleElement().satisfies(item -> {
                assertThat(item.kind()).isEqualTo(TradeExceptionVO.PAID_UNUSED);
                assertThat(item.appointmentNo()).isEqualTo(booked.appointmentNo());
                assertThat(item.workOrderNo()).isNull();
            });
            refundedInFull(context, "SO1", 1000);
            assertThat(list(context)).isEmpty();
        });
    }

    /** 付过又爽约的不列：店里可能按规则不退。 */
    @Test
    void paidNoShowIsNotListed() {
        business().run(context -> {
            var booked = book(context, 1, CreateMyAppointmentReq.ONLINE, "BOOK");
            paid(context, "SO1", 1000);
            sql.update("UPDATE bty_appointment SET start_at=? WHERE appointment_no=?",
                    LocalDateTime.now(ZoneOffset.UTC).minusHours(2), booked.appointmentNo());
            login(LoginUser.merchant("A", "operator"));
            context.getBean(AppointmentService.class).recordNoShow("E", "S", "A", booked.appointmentNo(),
                    new RecordNoShowReq(appointmentRevision(booked.appointmentNo()), "not arrived", "EVIDENCE"),
                    "NO_SHOW");
            assertThat(list(context)).isEmpty();
        });
    }

    /** AC6、AC7：退了一项、时段没放出来，列出还占着的那一段；补上之后消失。 */
    @Test
    void refundedLineStillHoldingItsSlotIsListedUntilSettled() {
        withTechnician().run(context -> {
            var booked = book(context, 2, CreateMyAppointmentReq.ONLINE, "BOOK");
            String order = booked.payment().storeOrderNo();
            paid(context, order, 2000);
            var opened = arrive(context, booked.appointmentNo());
            breakSlots();
            retailRefundsPieceOf(order, taskAt(2));
            partRefundNotice(context, order, 2000);

            var second = sql.queryForMap("SELECT MIN(u.start_at) s, MAX(u.end_at) e FROM rsv_booking_unit u"
                    + " JOIN bty_service_task t ON u.source_line_ref LIKE CONCAT(t.appointment_item_no, ':%')"
                    + " WHERE t.task_no=?", taskAt(2));
            assertThat(list(context)).singleElement().satisfies(item -> {
                assertThat(item.kind()).isEqualTo(TradeExceptionVO.REFUND_UNSETTLED);
                assertThat(item.appointmentNo()).isEqualTo(booked.appointmentNo());
                assertThat(item.workOrderNo()).isEqualTo(opened.workOrderNo());
                assertThat(item.slotStartAt()).isEqualTo(((LocalDateTime) second.get("s")).toInstant(ZoneOffset.UTC));
                assertThat(item.slotEndAt()).isEqualTo(((LocalDateTime) second.get("e")).toInstant(ZoneOffset.UTC));
            });

            repairSlots();
            observedAgo(creates.getFirst().clientOrderNo(), Duration.ofMinutes(6));
            runRecoveryJob(context);
            assertThat(list(context)).isEmpty();
        });
    }

    /** AC6：还没到店就全额退、预约没取消掉。 */
    @Test
    void refundedAppointmentStillStandingIsListed() {
        business().run(context -> {
            var booked = book(context, 1, CreateMyAppointmentReq.ONLINE, "BOOK");
            paid(context, "SO1", 1000);
            breakSlots();
            refundedInFull(context, "SO1", 1000);
            assertThat(list(context)).singleElement().satisfies(item -> {
                assertThat(item.kind()).isEqualTo(TradeExceptionVO.REFUND_UNSETTLED);
                assertThat(item.appointmentNo()).isEqualTo(booked.appointmentNo());
                assertThat(item.slotStartAt()).isNotNull();
            });
            repairSlots();
            observedAgo(creates.getFirst().clientOrderNo(), Duration.ofMinutes(6));
            runRecoveryJob(context);
            assertThat(list(context)).isEmpty();
        });
    }

    /** AC8：没有查看订单权限的看不到；别的门店的不在里面。 */
    @Test
    void onlyThisStoreAndOnlyWithOrderPermission() {
        business().run(context -> {
            paidButUnowned(context);
            sql.update("UPDATE bty_service_submission SET store_no='OTHER'");
            assertThat(list(context)).isEmpty();
            sql.update("UPDATE bty_service_submission SET store_no='S'");
            assertThat(list(context)).hasSize(1);
            sourceAllowed = false;
            assertThatThrownBy(() -> list(context)).isInstanceOfSatisfying(BizException.class,
                    failure -> assertThat(failure.errorCode()).isEqualTo(ErrorCode.FORBIDDEN));
        });
    }

    /** TDD-美业通知提醒与单据打印 AC10：全店扫描与待办清单同一口径；刚核对过的先不算。 */
    @Test
    void sweepAcrossStoresSkipsRowsJustChecked() {
        business().run(context -> {
            paidButUnowned(context);
            var submissions = context.getBean(BeautyMappers.ServiceSubmissionMapper.class);
            var now = LocalDateTime.now(ZoneOffset.UTC);
            assertThat(submissions.selectPaidUnused(null, null, now.plusDays(1), 10)).hasSize(1);
            assertThat(submissions.selectPaidUnused(null, null, now.minusDays(1), 10)).isEmpty();
            assertThat(submissions.selectPaidUnused("E", "S", null, 10)).hasSize(1);
            assertThat(submissions.selectRefundUnsettled(null, null, now.plusDays(1), now, 10)).isEmpty();
        });
    }

    // ------------------------------------------------------------------ 共用

    private List<TradeExceptionVO> list(ApplicationContext context) {
        login(LoginUser.merchant("A", "operator"));
        return context.getBean(TradeExceptionService.class).list("E", "S", "A");
    }

    /** 建单结果不明期间任务没了，那张单又被付掉：返回工单号。 */
    private String paidButUnowned(ApplicationContext context) {
        return paidButUnowned(context, 1);
    }

    private String paidButUnowned(ApplicationContext context, int services) {
        var root = open(context, services, "OPEN");
        loseResponse = true;
        var pending = submit(context, root, "SALE", root.taskNos().toArray(String[]::new));
        loseResponse = false;
        sql.update("UPDATE bty_service_task SET voided_qty=qty, status='VOIDED'");
        refuseCancel = true;
        retailMoves("SO1", View.PAID, 1000L * services);
        context.getBean(StoreSaleCheckout.class).recover("E", pending.submissionNo());
        return root.workOrderNo();
    }
}
