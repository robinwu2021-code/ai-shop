package ai.neargo.shop.beauty.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.beauty.BeautyReasons;
import ai.neargo.shop.beauty.dto.OpenAppointmentWorkOrderReq;
import ai.neargo.shop.beauty.dto.ServiceSubmissionVO;
import ai.neargo.shop.beauty.dto.SubmissionTaskVO;
import ai.neargo.shop.beauty.dto.WorkOrderVO;
import ai.neargo.shop.beauty.entity.BtyServiceSubmission.TradeState;
import ai.neargo.shop.beauty.service.AppointmentService;
import ai.neargo.shop.beauty.service.ReceptionService;
import ai.neargo.shop.beauty.service.ServiceSubmissionService;
import ai.neargo.shop.beauty.service.impl.StoreSaleCheckout;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.trade.IndustryStoreOrderPort;
import ai.neargo.shop.spi.trade.IndustryStoreOrderPort.View;
import ai.neargo.shop.beauty.dto.AppointmentItemReq;
import ai.neargo.shop.beauty.dto.AppointmentPaymentVO;
import ai.neargo.shop.beauty.dto.CancelAppointmentReq;
import ai.neargo.shop.beauty.dto.ChangeAppointmentReq;
import ai.neargo.shop.beauty.dto.CreateMyAppointmentReq;
import ai.neargo.shop.beauty.dto.MyAppointmentQuery;
import ai.neargo.shop.beauty.dto.MyAppointmentVO;
import ai.neargo.shop.beauty.dto.PreviewMyAppointmentChangeReq;
import ai.neargo.shop.beauty.dto.RecordNoShowReq;
import ai.neargo.shop.beauty.dto.CloseWorkOrderReq;
import ai.neargo.shop.beauty.dto.SourceBillVO;
import ai.neargo.shop.beauty.service.ServiceTaskWorkflowService;
import ai.neargo.shop.beauty.service.WorkOrderBillService;
import ai.neargo.shop.beauty.service.WorkOrderService;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.context.ApplicationContext;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;

/**
 * 送审即建零售门店销售单（TDD-美业结账改走零售门店订单 S3：AC1、AC2、AC9；规则 1–3、R1、R6–R8）。
 * 零售是受控的假端口：按 {@code clientOrderNo} 只建一张、再送回原单，与真实门店订单同一幂等语义。
 */
class StoreSaleCheckoutIT extends StoreSaleFixture {
    @Test
    void submitCreatesOneStoreOrderAndBindsEveryTask() {
        business().run(context -> {
            assertThat(context).hasNotFailed();
            var root = open(context, 2, "OPEN");
            var result = submit(context, root, "SALE", root.taskNos().toArray(String[]::new));

            assertThat(creates).singleElement().satisfies(command -> {
                assertThat(command.caller()).isEqualTo("BEAUTY");
                assertThat(command.fulfillment()).isEqualTo("STORE_VERIFY");
                assertThat(command.clientOrderNo()).isEqualTo(result.submissionNo());
                assertThat(command.idempotencyKey()).isEqualTo(result.submissionNo());
                assertThat(command.currency()).isEqualTo("TWD");
                assertThat(command.discountMinor()).isZero();
                assertThat(command.memberNo()).isEqualTo("M1");
                assertThat(command.buyerUserNo()).isNull();
                // 两个同 SKU 的任务合成一行，行金额 = 门店价 × 数量
                assertThat(command.lines()).singleElement().satisfies(line -> {
                    assertThat(line.skuNo()).isEqualTo("SKU");
                    assertThat(line.quantity()).isEqualTo(2);
                    assertThat(line.amountMinor()).isEqualTo(2000);
                    assertThat(line.sourceBatchNo()).startsWith("BTSL");
                });
            });
            assertThat(result.action()).isEqualTo("STORE_SALE");
            assertThat(result.status()).isEqualTo("BOUND");
            assertThat(result.tradeState()).isEqualTo(TradeState.AWAITING_PAYMENT);
            assertThat(result.blockingReasons()).isEmpty();
            assertThat(result.storeOrder()).isEqualTo(new ai.neargo.shop.beauty.dto.StoreOrderVO(
                    "SO1", View.AWAITING_PAYMENT, "TWD", 2000, 0));
            assertThat(result.tasks()).hasSize(2).allSatisfy(task -> assertThat(task.bindingRevision()).isOne());

            assertThat(count("SELECT COUNT(*) FROM bty_trade_binding WHERE admission_kind='STORE_SALE'"
                    + " AND source_kind='STORE_ORDER' AND source_no='SO1' AND binding_revision=1")).isEqualTo(2);
            assertThat(count("SELECT COUNT(*) FROM bty_source_allocation_guard WHERE admission_kind='STORE_SALE'"
                    + " AND source_no='SO1' AND source_qty=2 AND allocated_qty=2")).isOne();
            assertThat(count("SELECT COUNT(*) FROM bty_service_task WHERE binding_revision=1")).isEqualTo(2);
            assertThat(count("SELECT COUNT(*) FROM bty_service_submission WHERE action='STORE_SALE' AND status='BOUND'"
                    + " AND trade_state='AWAITING_PAYMENT' AND store_order_no='SO1' AND next_retry_at IS NULL"))
                    .isOne();
            assertThat(sql.queryForObject("SELECT frozen_command FROM bty_service_submission WHERE action='STORE_SALE'",
                    String.class)).contains("\"schemaVersion\": 4").doesNotContain(customerReference);

            // 查询只读：不写库
            var version = sql.queryForObject("SELECT version FROM bty_service_submission WHERE action='STORE_SALE'",
                    Long.class);
            var read = context.getBean(ServiceSubmissionService.class).listActive("E", "S", "A",
                    result.workOrderNo()).getFirst();
            assertThat(read.submissionNo()).isEqualTo(result.submissionNo());
            assertThat(read.storeOrder()).isEqualTo(result.storeOrder());
            assertThat(read.tradeState()).isEqualTo(TradeState.AWAITING_PAYMENT);
            assertThat(sql.queryForObject("SELECT version FROM bty_service_submission WHERE action='STORE_SALE'",
                    Long.class)).isEqualTo(version);

            // 零售付清后按需刷新：前进到 PAID，记已收
            retail.computeIfPresent(result.submissionNo(),
                    (client, v) -> new View(v.storeOrderNo(), client, View.PAID, v.currency(), v.totalMinor(), 2000));
            assertThat(context.getBean(StoreSaleCheckout.class).refresh("E", "S", "SO1")).isEqualTo(TradeState.PAID);
            assertThat(count("SELECT COUNT(*) FROM bty_service_submission WHERE trade_state='PAID'"
                    + " AND trade_paid_amount=2000")).isOne();
        });
    }

    @Test
    void sameKeyReturnsSameStoreOrder() {
        business().run(context -> {
            var root = open(context, 2, "OPEN");
            var first = submit(context, root, "SALE", root.taskNos().getFirst());
            var replay = submit(context, root, "SALE", root.taskNos().getFirst());
            assertThat(replay.submissionNo()).isEqualTo(first.submissionNo());
            assertThat(replay.storeOrder().storeOrderNo()).isEqualTo(first.storeOrder().storeOrderNo());
            assertThat(creates).hasSize(1);
            // 同键换内容是另一件事：拒绝
            assertThatThrownBy(() -> submit(context, root, "SALE", root.taskNos().getLast()))
                    .isInstanceOf(BizException.class);
            assertThat(count("SELECT COUNT(*) FROM bty_service_submission WHERE action='STORE_SALE'")).isOne();
        });
    }

    @Test
    void unknownPlacementRecoversSameOrder() {
        business().run(context -> {
            var root = open(context, 1, "OPEN");
            loseResponse = true;
            var pending = submit(context, root, "SALE", root.taskNos().getFirst());
            assertThat(pending.tradeState()).isEqualTo(TradeState.UNKNOWN);
            assertThat(pending.storeOrder()).isNull();
            assertThat(pending.blockingReasons()).containsExactly(TradeState.UNKNOWN);
            assertThat(count("SELECT COUNT(*) FROM bty_trade_binding")).isZero();
            assertThat(count("SELECT COUNT(*) FROM bty_service_submission WHERE trade_state='UNKNOWN'"
                    + " AND store_order_no IS NULL")).isOne();

            loseResponse = false;
            login(LoginUser.merchant("B", "another operator"));
            assertThat(context.getBean(StoreSaleCheckout.class).recover("E", pending.submissionNo())).isTrue();
            // 用同一 clientOrderNo 再调，零售送回原单：只有一张
            assertThat(creates).hasSize(2).extracting(IndustryStoreOrderPort.CreateCommand::clientOrderNo)
                    .containsOnly(pending.submissionNo());
            assertThat(retail).hasSize(1);
            assertThat(count("SELECT COUNT(*) FROM bty_trade_binding WHERE source_no='SO1'")).isOne();
            assertThat(count("SELECT COUNT(*) FROM bty_service_submission WHERE trade_state='AWAITING_PAYMENT'"
                    + " AND store_order_no='SO1'")).isOne();
            // 已建好的再恢复不再调零售建单
            assertThat(context.getBean(StoreSaleCheckout.class).recover("E", pending.submissionNo())).isFalse();
            assertThat(creates).hasSize(2);
        });
    }

    @Test
    void retailRejectionMarksRejectedAndKeepsTasksUnbound() {
        business().run(context -> {
            var root = open(context, 1, "OPEN");
            rejectWith = BizException.of(ErrorCode.PRICE_CHANGED);
            var rejected = submit(context, root, "SALE", root.taskNos().getFirst());
            assertThat(rejected.tradeState()).isEqualTo(TradeState.REJECTED);
            assertThat(rejected.status()).isEqualTo("REJECTED");
            assertThat(rejected.blockingReasons()).containsExactly("PRICE_CHANGED");
            assertThat(count("SELECT COUNT(*) FROM bty_service_submission WHERE trade_state='REJECTED'"
                    + " AND failure_code='PRICE_CHANGED' AND store_order_no IS NULL")).isOne();
            assertThat(count("SELECT COUNT(*) FROM bty_trade_binding")).isZero();
            assertThat(count("SELECT COUNT(*) FROM bty_service_task WHERE binding_revision=0")).isOne();
            // 被拒是终态：恢复不再重试；任务未结，换个请求键可以再送审
            assertThat(context.getBean(StoreSaleCheckout.class).recover("E", rejected.submissionNo())).isFalse();
            assertThat(creates).hasSize(1);
            rejectWith = null;
            var again = submit(context, root, "SALE-2", root.taskNos().getFirst());
            assertThat(again.tradeState()).isEqualTo(TradeState.AWAITING_PAYMENT);
            assertThat(count("SELECT COUNT(*) FROM bty_trade_binding")).isOne();
        });
    }

    @Test
    void taskChangedBeforeBindingCancelsTheOrderInsteadOfLeavingItUnowned() {
        business().run(context -> {
            var root = open(context, 1, "OPEN");
            loseResponse = true;
            var pending = submit(context, root, "SALE", root.taskNos().getFirst());
            loseResponse = false;
            // 结果不明期间任务被作废：零售那张单绑不上，取消它，任务不绑
            sql.update("UPDATE bty_service_task SET voided_qty=qty, status='VOIDED'");
            assertThat(context.getBean(StoreSaleCheckout.class).recover("E", pending.submissionNo())).isTrue();
            assertThat(cancels).containsExactly("BEAUTY_TASK_CHANGED");
            assertThat(count("SELECT COUNT(*) FROM bty_service_submission WHERE trade_state='CANCELLED'"
                    + " AND failure_code='TASK_CHANGED' AND store_order_no='SO1'")).isOne();
            assertThat(count("SELECT COUNT(*) FROM bty_trade_binding")).isZero();
            assertThat(count("SELECT COUNT(*) FROM bty_source_allocation_guard")).isZero();
        });
    }

    /** TDD-美业核心流程补齐-第二批 AC14–AC16：结果不明时换个人、换台机器按服务端的标识接着做，只有一张单。 */
    @Test
    void anotherOperatorResumesTheUnknownCheckout() {
        business().run(context -> {
            var root = open(context, 1, "OPEN");
            var service = context.getBean(ServiceSubmissionService.class);
            assertThat(service.listActive("E", "S", "A", root.workOrderNo())).isEmpty();
            loseResponse = true;
            var pending = submit(context, root, "SALE", root.taskNos().getFirst());

            login(LoginUser.merchant("B", "another operator"));
            assertThat(service.listActive("E", "S", "B", root.workOrderNo())).singleElement().satisfies(row -> {
                assertThat(row.submissionNo()).isEqualTo(pending.submissionNo());
                assertThat(row.tradeState()).isEqualTo(TradeState.UNKNOWN);
                assertThat(row.tasks()).extracting(SubmissionTaskVO::taskNo).isEqualTo(root.taskNos());
            });
            // 还不通：仍是结果不明，不多出一次送审
            assertThat(service.resume("E", "S", "B", pending.submissionNo()).tradeState())
                    .isEqualTo(TradeState.UNKNOWN);
            loseResponse = false;
            var resumed = service.resume("E", "S", "B", pending.submissionNo());
            assertThat(resumed.tradeState()).isEqualTo(TradeState.AWAITING_PAYMENT);
            assertThat(resumed.storeOrder().storeOrderNo()).isEqualTo("SO1");
            assertThat(service.resume("E", "S", "B", pending.submissionNo())).isEqualTo(resumed);
            assertThat(retail).hasSize(1);
            assertThat(count("SELECT COUNT(*) FROM bty_service_submission WHERE action='STORE_SALE'")).isOne();
            assertThat(creates).extracting(IndustryStoreOrderPort.CreateCommand::clientOrderNo)
                    .containsOnly(pending.submissionNo());

            // 待付的还在清单里，另起一次说清正在结账；付清了就不在，再结说已付过
            assertThat(service.listActive("E", "S", "B", root.workOrderNo())).hasSize(1);
            login(LoginUser.merchant("A", "operator"));
            conflict(() -> submit(context, root, "OTHER", root.taskNos().getFirst()),
                    BeautyReasons.CHECKOUT_IN_PROGRESS);
            paid(context, "SO1", 1000);
            assertThat(service.listActive("E", "S", "A", root.workOrderNo())).isEmpty();
            conflict(() -> submit(context, root, "OTHER", root.taskNos().getFirst()), BeautyReasons.TASK_BILLED);
            assertThat(creates).allSatisfy(command ->
                    assertThat(command.clientOrderNo()).isEqualTo(pending.submissionNo()));

            assertThatThrownBy(() -> service.resume("E", "OTHER", "A", pending.submissionNo()))
                    .isInstanceOf(BizException.class);
            assertThatThrownBy(() -> service.resume("E", "S", "A", "NONE"))
                    .isInstanceOfSatisfying(BizException.class,
                            failure -> assertThat(failure.errorCode()).isEqualTo(ErrorCode.NOT_FOUND));
        });
    }

    /** AC14、AC16：顾客线上付的那张没建成就到了店，前台看得到、接得上，不会另建一张重复收。 */
    @Test
    void unknownAppointmentPaymentIsResumedInsteadOfBilledAgain() {
        business().run(context -> {
            loseResponse = true;
            var booked = book(context, 1, CreateMyAppointmentReq.ONLINE, "BOOK");
            String order = arrive(context, booked.appointmentNo()).workOrderNo();
            loseResponse = false;
            var service = context.getBean(ServiceSubmissionService.class);
            var active = service.listActive("E", "S", "A", order);
            assertThat(active).singleElement().satisfies(row -> {
                assertThat(row.action()).isEqualTo(ServiceSubmissionVO.APPOINTMENT_PREPAY);
                assertThat(row.tradeState()).isEqualTo(TradeState.UNKNOWN);
            });
            conflict(() -> resubmit(context, order, "SALE", List.of(taskAt(1))), BeautyReasons.CHECKOUT_IN_PROGRESS);

            var resumed = service.resume("E", "S", "A", active.getFirst().submissionNo());
            assertThat(resumed.tradeState()).isEqualTo(TradeState.AWAITING_PAYMENT);
            assertThat(resumed.tasks()).extracting(SubmissionTaskVO::taskNo).containsExactly(taskAt(1));
            assertThat(retail).hasSize(1);
        });
    }

    @Test
    void overlapWithActiveStoreSaleRejected() {
        business().run(context -> {
            var root = open(context, 2, "OPEN");
            loseResponse = true;
            var pending = submit(context, root, "SALE", root.taskNos().getFirst());
            assertThat(pending.tradeState()).isEqualTo(TradeState.UNKNOWN);
            loseResponse = false;
            // 任务还没绑定，但送审行结果不明、仍占着它：同一任务再送审都拒绝
            assertThatThrownBy(() -> submit(context, root, "OTHER", root.taskNos().getFirst()))
                    .isInstanceOf(BizException.class)
                    .extracting(failure -> ((BizException) failure).errorCode()).isEqualTo(ErrorCode.CONFLICT);
            assertThat(creates).hasSize(1);
            // 别的任务不受影响
            var other = submit(context, root, "OTHER-TASK", root.taskNos().getLast());
            assertThat(other.tradeState()).isEqualTo(TradeState.AWAITING_PAYMENT);
        });
    }

    @Test
    void cancelledOrderReturnsTasksToUnbound() {
        business().run(context -> {
            var root = open(context, 2, "OPEN");
            var first = submit(context, root, "SALE", root.taskNos().toArray(String[]::new));
            assertThat(first.storeOrder().storeOrderNo()).isEqualTo("SO1");

            // 门店在零售那边取消这张未付单，零售提交后发 STORE_ORDER_CANCELLED
            context.getBean(IndustryStoreOrderPort.class).cancel("E", "S", "A", "SO1", "VOID");
            deliver(context, "STORE_ORDER_CANCELLED", "SO1", ",\"event\":\"CANCEL\",\"reason\":\"VOID\"");

            assertThat(tradeState("SO1")).isEqualTo(TradeState.CANCELLED);
            // 未开工任务推到没有绑定行的新版本：回到未结；旧版本的绑定行留作历史
            assertThat(count("SELECT COUNT(*) FROM bty_service_task WHERE binding_revision=2 AND status='PENDING'"))
                    .isEqualTo(2);
            assertThat(count("SELECT COUNT(*) FROM bty_trade_binding WHERE binding_revision=2")).isZero();
            assertThat(count("SELECT COUNT(*) FROM bty_trade_binding WHERE binding_revision=1 AND source_no='SO1'"))
                    .isEqualTo(2);

            // 重复投递：不再推进任何东西
            long versions = sql.queryForObject("SELECT SUM(version) FROM bty_service_task", Long.class);
            deliver(context, "STORE_ORDER_CANCELLED", "SO1", ",\"event\":\"CANCEL\",\"reason\":\"VOID\"");
            assertThat(sql.queryForObject("SELECT SUM(version) FROM bty_service_task", Long.class)).isEqualTo(versions);

            // 可以再送审：建第二张单，任务绑到新版本
            var again = resubmit(context, root.workOrderNo(), "SALE-2", root.taskNos());
            assertThat(again.tradeState()).isEqualTo(TradeState.AWAITING_PAYMENT);
            assertThat(again.storeOrder().storeOrderNo()).isEqualTo("SO2");
            assertThat(count("SELECT COUNT(*) FROM bty_service_task WHERE binding_revision=3")).isEqualTo(2);
            assertThat(count("SELECT COUNT(*) FROM bty_trade_binding WHERE binding_revision=3 AND source_no='SO2'"))
                    .isEqualTo(2);
        });
    }

    @Test
    void fullRefundVoidsUnstartedTasksAndReleasesResources() {
        withTechnician().run(context -> {
            var appointment = create(context);
            login(LoginUser.merchant("A", "operator"));
            var arrival = context.getBean(ReceptionService.class).checkIn("E", "S", "A",
                    request(appointment.appointmentNo(), appointment.revision()), "ARRIVE");
            var opened = context.getBean(AppointmentService.class).openWorkOrderFromAppointment("E", "S", "A",
                    appointment.appointmentNo(), new OpenAppointmentWorkOrderReq(arrival.revision(), List.of()), "OPEN");
            var sale = resubmit(context, opened.workOrderNo(), "SALE", opened.taskNos());
            String order = sale.storeOrder().storeOrderNo();
            paid(context, order, 1000);
            assertThat(tradeState(order)).isEqualTo(TradeState.PAID);
            String hold = sql.queryForObject("SELECT hold_no FROM bty_appointment WHERE appointment_no=?", String.class,
                    appointment.appointmentNo());
            assertThat(sql.queryForObject("SELECT status FROM rsv_booking WHERE hold_no=?", String.class, hold))
                    .isEqualTo("CONFIRMED");

            refundedInFull(context, order, 1000);

            assertThat(tradeState(order)).isEqualTo(TradeState.REFUNDED);
            assertThat(count("SELECT COUNT(*) FROM bty_service_task WHERE status='VOIDED' AND voided_qty=qty"
                    + " AND done_qty=0 AND started_at IS NULL")).isOne();
            // 工单没有剩余任务：预约取消，资源占用释放
            assertThat(sql.queryForObject("SELECT status FROM bty_appointment WHERE appointment_no=?", String.class,
                    appointment.appointmentNo())).isEqualTo("CANCELLED");
            assertThat(sql.queryForObject("SELECT status FROM rsv_booking WHERE hold_no=?", String.class, hold))
                    .isEqualTo("RELEASED");
            assertVoided(context, opened, order);

            // 开单同键重放：照旧回原工单
            assertThat(context.getBean(AppointmentService.class).openWorkOrderFromAppointment("E", "S", "A",
                    appointment.appointmentNo(), new OpenAppointmentWorkOrderReq(arrival.revision(), List.of()), "OPEN")
                    .workOrderNo()).isEqualTo(opened.workOrderNo());

            // 重复投递：幂等
            long orderVersion = workOrderRevision(opened);
            long version = sql.queryForObject("SELECT version FROM bty_appointment WHERE appointment_no=?", Long.class,
                    appointment.appointmentNo());
            refundedInFull(context, order, 1000);
            assertThat(sql.queryForObject("SELECT version FROM bty_appointment WHERE appointment_no=?", Long.class,
                    appointment.appointmentNo())).isEqualTo(version);
            assertThat(workOrderRevision(opened)).isEqualTo(orderVersion);
        });
    }

    /** 没有预约的现场单整单退款：工单同样作废；分两张单付的，退完最后一张才作废。 */
    @Test
    void refundingEverySaleOfAnUnstartedWalkInVoidsTheWorkOrder() {
        withTechnician().run(context -> {
            var root = open(context, 2, "OPEN");
            String first = resubmit(context, root.workOrderNo(), "SALE1", List.of(root.taskNos().getFirst()))
                    .storeOrder().storeOrderNo();
            paid(context, first, 1000);
            refundedInFull(context, first, 1000);
            // 还有未结的任务
            assertThat(workOrderStatus(root)).isEqualTo("OPEN");

            String second = resubmit(context, root.workOrderNo(), "SALE2", List.of(root.taskNos().getLast()))
                    .storeOrder().storeOrderNo();
            paid(context, second, 1000);
            refundedInFull(context, second, 1000);
            assertVoided(context, root, second);
            long revision = workOrderRevision(root);
            refundedInFull(context, second, 1000);
            assertThat(workOrderRevision(root)).isEqualTo(revision);
        });
    }

    /** 工单已作废：范围冻结；开工、送审、关单都被拒；详情、账单、追踪、我的任务照常能读。 */
    void assertVoided(ApplicationContext context, WorkOrderVO opened, String storeOrderNo) {
        assertThat(workOrderStatus(opened)).isEqualTo("VOIDED");
        assertThat(count("SELECT COUNT(*) FROM bty_work_order WHERE work_order_no=? AND scope_frozen=1"
                + " AND started_at IS NULL AND finished_at IS NULL AND closed_at IS NULL", opened.workOrderNo())).isOne();
        login(LoginUser.merchant("A", "operator"));
        String task = opened.taskNos().getFirst();
        long revision = workOrderRevision(opened);
        assertThatThrownBy(() -> context.getBean(ServiceTaskWorkflowService.class).startTask("E", "S", "A",
                opened.workOrderNo(), task, taskRevision(task), "K-VOID-START"))
                .isInstanceOf(BizException.class);
        int sales = creates.size();
        assertThatThrownBy(() -> resubmit(context, opened.workOrderNo(), "VOID-SALE", List.of(task)))
                .isInstanceOf(BizException.class);
        assertThat(creates).hasSize(sales);
        assertThatThrownBy(() -> context.getBean(ServiceTaskWorkflowService.class).closeWorkOrder("E", "S", "A",
                opened.workOrderNo(), new CloseWorkOrderReq(revision), "K-VOID-CLOSE")).isInstanceOf(BizException.class);
        assertThat(workOrderStatus(opened)).isEqualTo("VOIDED");
        assertThat(workOrderRevision(opened)).isEqualTo(revision);

        assertThat(context.getBean(WorkOrderService.class).getWorkOrder("E", "S", "A", opened.workOrderNo())
                .workOrder().status()).isEqualTo("VOIDED");
        assertThat(context.getBean(ServiceTaskWorkflowService.class).myTasks("E", "S", "A")).isEmpty();
        var bills = context.getBean(WorkOrderBillService.class);
        assertThat(bills.getBill("E", "S", "A", opened.workOrderNo())).isNotNull();
        assertThat(bills.getTrace("E", "S", "A", storeOrderNo)).isNotNull();
    }

    @Test
    void startedTaskUntouchedOnRefund() {
        business().run(context -> {
            var root = open(context, 2, "OPEN");
            submit(context, root, "SALE", root.taskNos().toArray(String[]::new));
            paid(context, "SO1", 2000);
            String started = root.taskNos().getFirst(), waiting = root.taskNos().getLast();
            sql.update("UPDATE bty_service_task SET status='IN_SERVICE', started_at=? WHERE task_no=?",
                    LocalDateTime.now(ZoneOffset.UTC), started);

            refundedInFull(context, "SO1", 2000);

            assertThat(tradeState("SO1")).isEqualTo(TradeState.REFUNDED);
            // 已开工的不动（售后第二期）；未开工的作废
            assertThat(count("SELECT COUNT(*) FROM bty_service_task WHERE task_no=? AND status='IN_SERVICE'"
                    + " AND voided_qty=0 AND binding_revision=1", started)).isOne();
            assertThat(count("SELECT COUNT(*) FROM bty_service_task WHERE task_no=? AND status='VOIDED'"
                    + " AND voided_qty=qty AND binding_revision=1", waiting)).isOne();
            assertThat(count("SELECT COUNT(*) FROM bty_work_order WHERE status='OPEN'")).isOne();
        });
    }

    @Test
    void recoveryJobRetriesCancelling() {
        business().run(context -> {
            var root = open(context, 1, "OPEN");
            var first = submit(context, root, "SALE", root.taskNos().getFirst());
            // 爽约、改约取消时零售正有一笔收款尝试：送审行记 CANCELLING，等恢复任务再取消（R10）
            sql.update("UPDATE bty_service_submission SET trade_state='CANCELLING' WHERE submission_no=?",
                    first.submissionNo());
            observedAgo(first.submissionNo(), java.time.Duration.ofMinutes(1));

            refuseCancel = true;
            runRecoveryJob(context);
            assertThat(cancels).hasSize(1);
            assertThat(tradeState("SO1")).isEqualTo(TradeState.CANCELLING);
            assertThat(count("SELECT COUNT(*) FROM bty_service_task WHERE binding_revision=1")).isOne();

            refuseCancel = false;
            runRecoveryJob(context);
            assertThat(cancels).hasSize(2);
            assertThat(tradeState("SO1")).isEqualTo(TradeState.CANCELLED);
            assertThat(count("SELECT COUNT(*) FROM bty_service_task WHERE binding_revision=2")).isOne();

            // 已取消是终态：恢复任务不再碰它
            observedAgo(first.submissionNo(), java.time.Duration.ofMinutes(10));
            runRecoveryJob(context);
            assertThat(cancels).hasSize(2);
        });
    }

    @Test
    void recoveryJobRedrivesUnknownAndPollsAwaitingPayment() {
        business().run(context -> {
            var root = open(context, 1, "OPEN");
            loseResponse = true;
            var pending = submit(context, root, "SALE", root.taskNos().getFirst());
            loseResponse = false;
            assertThat(pending.tradeState()).isEqualTo(TradeState.UNKNOWN);

            // 不到 30 秒：不动（可能还在建单）
            runRecoveryJob(context);
            assertThat(creates).hasSize(1);
            observedAgo(pending.submissionNo(), java.time.Duration.ofSeconds(31));
            runRecoveryJob(context);
            assertThat(creates).hasSize(2);
            assertThat(tradeState("SO1")).isEqualTo(TradeState.AWAITING_PAYMENT);

            // 付款事件丢了：待付不到 5 分钟不查，过了就向零售查一次
            retailMoves("SO1", View.PAID, 1000);
            runRecoveryJob(context);
            assertThat(tradeState("SO1")).isEqualTo(TradeState.AWAITING_PAYMENT);
            observedAgo(pending.submissionNo(), java.time.Duration.ofMinutes(6));
            runRecoveryJob(context);
            assertThat(tradeState("SO1")).isEqualTo(TradeState.PAID);
            assertThat(count("SELECT COUNT(*) FROM bty_service_submission WHERE trade_paid_amount=1000")).isOne();
        });
    }

    // ------------------------------------------------------------------ H5 预约线上付（S10、S11）

    @Test
    void onlineAppointmentCreatesStoreOrderForBuyer() {
        business().run(context -> {
            var booked = book(context, 2, CreateMyAppointmentReq.ONLINE, "BOOK");
            assertThat(booked.status()).isEqualTo("CONFIRMED");

            // 一项一行（不按 SKU 合并），门店价；买家是顾客本人，没有店员
            assertThat(creates).singleElement().satisfies(command -> {
                assertThat(command.caller()).isEqualTo("BEAUTY");
                assertThat(command.fulfillment()).isEqualTo("STORE_VERIFY");
                assertThat(command.operatorNo()).isEqualTo("SYSTEM");
                assertThat(command.buyerUserNo()).isEqualTo("USR1");
                assertThat(command.memberNo()).isNull();
                assertThat(command.currency()).isEqualTo("TWD");
                assertThat(command.lines()).hasSize(2).allSatisfy(line -> {
                    assertThat(line.sourceBatchNo()).startsWith("BTAP").hasSizeLessThanOrEqualTo(32);
                    assertThat(line.skuNo()).isEqualTo("SKU");
                    assertThat(line.quantity()).isOne();
                    assertThat(line.amountMinor()).isEqualTo(1000);
                });
                assertThat(command.lines()).extracting(IndustryStoreOrderPort.Line::sourceBatchNo)
                        .doesNotHaveDuplicates();
            });
            String submission = creates.getFirst().clientOrderNo();
            assertThat(booked.payment()).isEqualTo(new AppointmentPaymentVO("SO1", TradeState.AWAITING_PAYMENT, "TWD",
                    2000L, 0L));
            assertThat(count("SELECT COUNT(*) FROM bty_service_submission WHERE submission_no=?"
                    + " AND action='APPOINTMENT_PREPAY' AND appointment_no=? AND work_order_no IS NULL"
                    + " AND status='BOUND' AND trade_state='AWAITING_PAYMENT' AND store_order_no='SO1'"
                    + " AND next_retry_at IS NULL", submission, booked.appointmentNo())).isOne();
            // 订单每一行都有仲裁行（账单「已付未用」按它算），还没分配
            assertThat(count("SELECT COUNT(*) FROM bty_source_allocation_guard WHERE source_no='SO1'"
                    + " AND admission_kind='STORE_SALE' AND source_qty=1 AND allocated_qty=0")).isEqualTo(2);

            // H5 详情、列表与 Pocket 预约详情都带 payment；待付的 H5 详情会先向零售查一次，另外两个只读、不写库
            var service = context.getBean(AppointmentService.class);
            assertThat(service.getMyAppointment("USR1", booked.appointmentNo()).payment())
                    .isEqualTo(booked.payment());
            long version = sql.queryForObject("SELECT version FROM bty_service_submission", Long.class);
            assertThat(service.listMyAppointments("USR1", new MyAppointmentQuery(null, null, null, 1, 20, null)).records())
                    .singleElement().extracting(MyAppointmentVO::payment).isEqualTo(booked.payment());
            login(LoginUser.merchant("A", "operator"));
            assertThat(service.getAppointment("E", "S", "A", booked.appointmentNo()).payment())
                    .isEqualTo(booked.payment());
            assertThat(sql.queryForObject("SELECT version FROM bty_service_submission", Long.class)).isEqualTo(version);

            // 同键重放建约：不再建单
            login(LoginUser.consumer("USR1", "customer"));
            var replay = service.createMyAppointment("USR1", lastBooking, "BOOK");
            assertThat(replay.appointmentNo()).isEqualTo(booked.appointmentNo());
            assertThat(creates).hasSize(1);
            assertThat(count("SELECT COUNT(*) FROM bty_service_submission")).isOne();
        });
    }

    @Test
    void atStoreAppointmentHasNoStoreOrder() {
        business().run(context -> {
            var booked = book(context, 1, null, "BOOK");
            assertThat(booked.payment()).isNull();
            assertThat(creates).isEmpty();
            assertThat(context.getBean(AppointmentService.class).getMyAppointment("USR1", booked.appointmentNo())
                    .payment()).isNull();
        });
    }

    @Test
    void placementFailureKeepsAppointment() {
        business().run(context -> {
            customersMayPay();
            loseResponse = true;
            var booked = book(context, 1, CreateMyAppointmentReq.ONLINE, "BOOK");
            assertThat(booked.status()).isEqualTo("CONFIRMED");
            assertThat(appointmentStatus(booked.appointmentNo())).isEqualTo("CONFIRMED");
            assertThat(booked.payment().tradeState()).isEqualTo(TradeState.UNKNOWN);
            assertThat(booked.payment().storeOrderNo()).isNull();
            assertThat(count("SELECT COUNT(*) FROM bty_service_submission WHERE trade_state='UNKNOWN'"
                    + " AND action='APPOINTMENT_PREPAY'")).isOne();

            // 零售确定性拒绝：记 REJECTED，预约照样在；去付款时按新一代再建
            loseResponse = false;
            rejectWith = BizException.of(ErrorCode.PRICE_CHANGED);
            var rejected = book(context, 1, CreateMyAppointmentReq.ONLINE, "BOOK-2", start.plusHours(3));
            assertThat(rejected.status()).isEqualTo("CONFIRMED");
            assertThat(rejected.payment().tradeState()).isEqualTo(TradeState.REJECTED);
            rejectWith = null;
            login(LoginUser.consumer("USR1", "customer"));
            var link = context.getBean(AppointmentService.class).payMyAppointment("USR1", rejected.appointmentNo(),
                    "PAY");
            assertThat(link.storeOrderNo()).isNotNull();
            assertThat(count("SELECT COUNT(*) FROM bty_service_submission WHERE appointment_no=?",
                    rejected.appointmentNo())).isEqualTo(2);
        });
    }

    @Test
    void recoveryPlacesUnknownPrepay() {
        business().run(context -> {
            loseResponse = true;
            var booked = book(context, 1, CreateMyAppointmentReq.ONLINE, "BOOK");
            loseResponse = false;
            String submission = creates.getFirst().clientOrderNo();
            observedAgo(submission, java.time.Duration.ofSeconds(31));
            runRecoveryJob(context);
            // 同一 clientOrderNo 再调，零售送回原单
            assertThat(creates).hasSize(2).extracting(IndustryStoreOrderPort.CreateCommand::clientOrderNo)
                    .containsOnly(submission);
            assertThat(retail).hasSize(1);
            assertThat(tradeState("SO1")).isEqualTo(TradeState.AWAITING_PAYMENT);
            assertThat(count("SELECT COUNT(*) FROM bty_source_allocation_guard WHERE source_no='SO1'")).isOne();
            login(LoginUser.consumer("USR1", "customer"));
            assertThat(context.getBean(AppointmentService.class).getMyAppointment("USR1", booked.appointmentNo())
                    .payment().storeOrderNo()).isEqualTo("SO1");
        });
    }

    @Test
    void paymentLinkReplaysSameKey() {
        business().run(context -> {
            customersMayPay();
            // 到店付的预约也能去付款：没建单先建
            var booked = book(context, 1, null, "BOOK");
            assertThat(creates).isEmpty();
            var service = context.getBean(AppointmentService.class);
            var first = service.payMyAppointment("USR1", booked.appointmentNo(), "PAY-1");
            assertThat(creates).hasSize(1);
            assertThat(first.storeOrderNo()).isEqualTo("SO1");
            assertThat(first.payUrl()).startsWith("https://pay.example/");
            var replay = service.payMyAppointment("USR1", booked.appointmentNo(), "PAY-1");
            assertThat(replay).isEqualTo(first);
            assertThat(creates).hasSize(1);
            assertThat(linkCalls).hasSize(2).allSatisfy(call -> {
                assertThat(call.storeOrderNo()).isEqualTo("SO1");
                assertThat(call.expireMinutes()).isEqualTo(30);
                assertThat(call.entityNo()).isEqualTo("E");
                assertThat(call.storeNo()).isEqualTo("S");
            });
            assertThat(linkCalls.get(0).requestKey()).isEqualTo(linkCalls.get(1).requestKey());
            // 新键换一条
            var other = service.payMyAppointment("USR1", booked.appointmentNo(), "PAY-2");
            assertThat(linkCalls.get(2).requestKey()).isNotEqualTo(linkCalls.get(0).requestKey());
            assertThat(other.payUrl()).isNotEqualTo(first.payUrl());
            // 别人的预约不能代付
            login(LoginUser.consumer("USR2", "other"));
            assertThatThrownBy(() -> service.payMyAppointment("USR2", booked.appointmentNo(), "PAY-3"))
                    .isInstanceOf(BizException.class);
            assertThat(linkCalls).hasSize(3);
        });
    }

    @Test
    void paidMarksAppointmentSubmissionPaid() {
        business().run(context -> {
            customersMayPay();
            var booked = book(context, 1, CreateMyAppointmentReq.ONLINE, "BOOK");
            paid(context, "SO1", 1000);
            assertThat(tradeState("SO1")).isEqualTo(TradeState.PAID);
            var service = context.getBean(AppointmentService.class);
            login(LoginUser.consumer("USR1", "customer"));
            assertThat(service.getMyAppointment("USR1", booked.appointmentNo()).payment())
                    .isEqualTo(new AppointmentPaymentVO("SO1", TradeState.PAID, "TWD", 1000L, 1000L));
            conflict(() -> service.payMyAppointment("USR1", booked.appointmentNo(), "PAY"),
                    StoreSaleCheckout.ALREADY_PAID);
            assertThat(linkCalls).isEmpty();
        });
    }

    @Test
    void arrivalBindsTasksToAppointmentOrder() {
        business().run(context -> {
            var booked = book(context, 2, CreateMyAppointmentReq.ONLINE, "BOOK");
            String submission = creates.getFirst().clientOrderNo();
            var opened = arrive(context, booked.appointmentNo());

            assertThat(opened.taskNos()).hasSize(2);
            assertThat(count("SELECT COUNT(*) FROM bty_trade_binding WHERE submission_no=? AND source_no='SO1'"
                    + " AND admission_kind='STORE_SALE' AND binding_revision=1", submission)).isEqualTo(2);
            assertThat(count("SELECT COUNT(*) FROM bty_service_task WHERE binding_revision=1")).isEqualTo(2);
            assertThat(count("SELECT COUNT(*) FROM bty_service_submission WHERE submission_no=? AND work_order_no=?",
                    submission, opened.workOrderNo())).isOne();
            assertThat(count("SELECT COUNT(*) FROM bty_source_allocation_guard WHERE source_no='SO1'"
                    + " AND allocated_qty=1")).isEqualTo(2);
            // 绑定行按预约项号对上订单行
            assertThat(sql.queryForList("SELECT b.source_line_ref FROM bty_trade_binding b JOIN bty_service_task t"
                    + " ON t.task_no=b.task_no ORDER BY t.task_no", String.class))
                    .containsExactlyElementsOf(sql.queryForList("SELECT appointment_item_no FROM bty_service_task"
                            + " ORDER BY task_no", String.class).stream()
                            .map(item -> "BTAP" + ai.neargo.shop.idem.IdempotencyScope.requestHash("BTAP", item)
                                    .substring(0, 28)).toList());

            // 重调只补缺的：不重复绑、不重复分配
            long versions = sql.queryForObject("SELECT SUM(version) FROM bty_service_task", Long.class);
            context.getBean(StoreSaleCheckout.class).bindAppointmentOrder("E", "S", opened.workOrderNo());
            assertThat(count("SELECT COUNT(*) FROM bty_trade_binding")).isEqualTo(2);
            assertThat(sql.queryForObject("SELECT SUM(version) FROM bty_service_task", Long.class)).isEqualTo(versions);
            assertThat(count("SELECT COUNT(*) FROM bty_source_allocation_guard WHERE allocated_qty=1")).isEqualTo(2);

            // 已绑定的任务柜台不能再送审（不会双收）
            assertThatThrownBy(() -> resubmit(context, opened.workOrderNo(), "SALE", opened.taskNos()))
                    .isInstanceOf(BizException.class);
            assertThat(creates).hasSize(1);
        });
    }

    /** 到店绑定失败、钱已经付了：恢复任务补绑，补不上的隔 5 分钟再试；绑上之后柜台收不了第二次。 */
    @Test
    void recoveryBindsThePaidOrderThatFailedToBindAtArrival() {
        business().run(context -> {
            var booked = book(context, 2, CreateMyAppointmentReq.ONLINE, "BOOK");
            String submission = creates.getFirst().clientOrderNo();
            paid(context, "SO1", 2000);
            String frozen = sql.queryForObject("SELECT frozen_command FROM bty_service_submission", String.class);
            sql.update("UPDATE bty_service_submission SET frozen_command='[]'");
            var opened = arrive(context, booked.appointmentNo());
            assertThat(count("SELECT COUNT(*) FROM bty_trade_binding")).isZero();

            observedAgo(submission, Duration.ofMinutes(6));
            runRecoveryJob(context);
            assertThat(count("SELECT COUNT(*) FROM bty_trade_binding")).isZero();
            sql.update("UPDATE bty_service_submission SET frozen_command=? WHERE submission_no=?", frozen, submission);
            // 刚试过，这一轮不挑
            runRecoveryJob(context);
            assertThat(count("SELECT COUNT(*) FROM bty_trade_binding")).isZero();

            observedAgo(submission, Duration.ofMinutes(6));
            runRecoveryJob(context);
            assertThat(count("SELECT COUNT(*) FROM bty_trade_binding WHERE submission_no=? AND binding_revision=1",
                    submission)).isEqualTo(2);
            assertThatThrownBy(() -> resubmit(context, opened.workOrderNo(), "SALE", opened.taskNos()))
                    .isInstanceOf(BizException.class);
            assertThat(creates).hasSize(1);
        });
    }

    @Test
    void arrivalBindsOnlyMatchingItems() {
        business().run(context -> {
            var booked = book(context, 2, CreateMyAppointmentReq.ONLINE, "BOOK");
            // 预约里有一项与到店实际做的对不上（订单那一行是别的项目、别的预约项）
            sql.update("UPDATE bty_service_submission SET frozen_command=JSON_SET(frozen_command,"
                    + " '$.tasks[1].skuNo', 'OTHER', '$.tasks[1].selectionRef', 'GONE')");
            var opened = arrive(context, booked.appointmentNo());

            assertThat(count("SELECT COUNT(*) FROM bty_trade_binding")).isOne();
            assertThat(count("SELECT COUNT(*) FROM bty_service_task WHERE binding_revision=0")).isOne();
            // 对不上的行：仲裁行在、没分配（账单「已付未用」）
            assertThat(count("SELECT COUNT(*) FROM bty_source_allocation_guard WHERE source_no='SO1'"
                    + " AND source_qty - allocated_qty > 0")).isOne();
            // 没对上的任务走柜台送审，另建一张单
            String unbound = sql.queryForObject("SELECT task_no FROM bty_service_task WHERE binding_revision=0",
                    String.class);
            var counter = resubmit(context, opened.workOrderNo(), "SALE", List.of(unbound));
            assertThat(counter.storeOrder().storeOrderNo()).isEqualTo("SO2");
        });
    }

    @Test
    void paidTimeChangeKeepsOrderAndStillBindsAtArrival() {
        business().run(context -> {
            var booked = book(context, 1, CreateMyAppointmentReq.ONLINE, "BOOK");
            paid(context, "SO1", 1000);
            login(LoginUser.consumer("USR1", "customer"));
            var service = context.getBean(AppointmentService.class);
            // 已付：只改时间照常（预约项号会换），门店订单不动
            var shifted = service.previewMyAppointmentChange("USR1", booked.appointmentNo(),
                    new PreviewMyAppointmentChangeReq(booked.revision(), start.plusHours(2),
                            List.of(new AppointmentItemReq("SKU", 1)), "P1"));
            var changed = service.changeMyAppointment("USR1", booked.appointmentNo(),
                    new ChangeAppointmentReq(shifted.previewNo(), booked.revision(), "later", null), "SHIFT");
            assertThat(changed.status()).isEqualTo("CONFIRMED");
            assertThat(cancels).isEmpty();
            assertThat(tradeState("SO1")).isEqualTo(TradeState.PAID);

            arrive(context, booked.appointmentNo());
            // 预约项号换了，同 SKU 仍对上那一行
            assertThat(count("SELECT COUNT(*) FROM bty_trade_binding WHERE source_no='SO1'")).isOne();
        });
    }

    @Test
    void unpaidAppointmentCancelCancelsOrder() {
        business().run(context -> {
            var booked = book(context, 1, CreateMyAppointmentReq.ONLINE, "BOOK");
            var service = context.getBean(AppointmentService.class);
            var cancelled = service.cancelMyAppointment("USR1", booked.appointmentNo(),
                    new CancelAppointmentReq(booked.revision(), "busy"), "CANCEL");
            assertThat(cancelled.status()).isEqualTo("CANCELLED");
            assertThat(cancels).containsExactly(StoreSaleCheckout.APPOINTMENT_CANCELLED);
            assertThat(tradeState("SO1")).isEqualTo(TradeState.CANCELLED);
            assertThat(service.getMyAppointment("USR1", booked.appointmentNo()).payment().tradeState())
                    .isEqualTo(TradeState.CANCELLED);
        });
    }

    /** 选了线上付却一直没付：不自动取消预约，也不取消订单；到店在柜台收同一张单（12-21 用户定） */
    @Test
    void onlineAppointmentLeftUnpaidIsNeverCancelledAutomatically() {
        business().run(context -> {
            var booked = book(context, 1, CreateMyAppointmentReq.ONLINE, "BOOK");
            String submission = sql.queryForObject(
                    "SELECT submission_no FROM bty_service_submission WHERE store_order_no='SO1'", String.class);
            for (int round = 0; round < 3; round++) {
                observedAgo(submission, java.time.Duration.ofDays(2));
                runRecoveryJob(context);
            }
            assertThat(cancels).isEmpty();
            assertThat(tradeState("SO1")).isEqualTo(TradeState.AWAITING_PAYMENT);
            assertThat(sql.queryForObject("SELECT status FROM bty_appointment WHERE appointment_no=?", String.class,
                    booked.appointmentNo())).isEqualTo("CONFIRMED");

            arrive(context, booked.appointmentNo());
            assertThat(creates).hasSize(1);
            assertThat(count("SELECT COUNT(*) FROM bty_trade_binding WHERE source_no='SO1'")).isOne();
        });
    }

    @Test
    void unpaidItemChangeReplacesOrder() {
        business().run(context -> {
            var booked = book(context, 1, CreateMyAppointmentReq.ONLINE, "BOOK");
            var service = context.getBean(AppointmentService.class);
            var preview = service.previewMyAppointmentChange("USR1", booked.appointmentNo(),
                    new PreviewMyAppointmentChangeReq(booked.revision(), start,
                            List.of(new AppointmentItemReq("SKU", 2)), "P1"));
            var changed = service.changeMyAppointment("USR1", booked.appointmentNo(),
                    new ChangeAppointmentReq(preview.previewNo(), booked.revision(), "more", null), "CHANGE");
            assertThat(changed.status()).isEqualTo("CONFIRMED");
            // 旧单取消，按新项目建新一代（请求键带代次，不撞唯一键）
            assertThat(cancels).containsExactly(StoreSaleCheckout.APPOINTMENT_CHANGED);
            assertThat(tradeState("SO1")).isEqualTo(TradeState.CANCELLED);
            assertThat(creates).hasSize(2);
            assertThat(creates.getLast().lines()).hasSize(2);
            assertThat(tradeState("SO2")).isEqualTo(TradeState.AWAITING_PAYMENT);
            assertThat(service.getMyAppointment("USR1", booked.appointmentNo()).payment().storeOrderNo())
                    .isEqualTo("SO2");
        });
    }

    @Test
    void cancelDuringCollectionReturnsPaymentInProgress() {
        business().run(context -> {
            var booked = book(context, 1, CreateMyAppointmentReq.ONLINE, "BOOK");
            var service = context.getBean(AppointmentService.class);
            refuseCancel = true;
            conflict(() -> service.cancelMyAppointment("USR1", booked.appointmentNo(),
                    new CancelAppointmentReq(booked.revision(), "busy"), "CANCEL"),
                    StoreSaleCheckout.PAYMENT_IN_PROGRESS);
            assertThat(appointmentStatus(booked.appointmentNo())).isEqualTo("CONFIRMED");
            assertThat(tradeState("SO1")).isEqualTo(TradeState.AWAITING_PAYMENT);

            // 爽约照常落定；零售正在收：记取消中，恢复任务下一轮再取消
            sql.update("UPDATE bty_appointment SET start_at=? WHERE appointment_no=?",
                    LocalDateTime.now(ZoneOffset.UTC).minusHours(2), booked.appointmentNo());
            login(LoginUser.merchant("A", "operator"));
            var noShow = service.recordNoShow("E", "S", "A", booked.appointmentNo(),
                    new RecordNoShowReq(appointmentRevision(booked.appointmentNo()), "not arrived", "EVIDENCE"),
                    "NO_SHOW");
            assertThat(noShow.status()).isEqualTo("NO_SHOW");
            assertThat(tradeState("SO1")).isEqualTo(TradeState.CANCELLING);

            refuseCancel = false;
            observedAgo(creates.getFirst().clientOrderNo(), java.time.Duration.ofMinutes(1));
            runRecoveryJob(context);
            assertThat(tradeState("SO1")).isEqualTo(TradeState.CANCELLED);
        });
    }

    /** 5.45：爽约时零售因别的原因拒绝取消、又没收过钱：记取消中等恢复，不当成已付留着那张单 */
    @Test
    void noShowKeepsRetryingWhenAnUnpaidOrderCannotBeCancelledYet() {
        business().run(context -> {
            var booked = book(context, 1, CreateMyAppointmentReq.ONLINE, "BOOK");
            sql.update("UPDATE bty_appointment SET start_at=? WHERE appointment_no=?",
                    LocalDateTime.now(ZoneOffset.UTC).minusHours(2), booked.appointmentNo());
            login(LoginUser.merchant("A", "operator"));
            cancelFailure = BizException.of(ErrorCode.PAY_FORBIDDEN);
            context.getBean(AppointmentService.class).recordNoShow("E", "S", "A", booked.appointmentNo(),
                    new RecordNoShowReq(appointmentRevision(booked.appointmentNo()), "not arrived", "EVIDENCE"),
                    "NO_SHOW");
            assertThat(tradeState("SO1")).isEqualTo(TradeState.CANCELLING);

            cancelFailure = null;
            observedAgo(creates.getFirst().clientOrderNo(), java.time.Duration.ofMinutes(1));
            runRecoveryJob(context);
            assertThat(tradeState("SO1")).isEqualTo(TradeState.CANCELLED);
        });
    }

    @Test
    void paidAppointmentCancelRejected() {
        business().run(context -> {
            var booked = book(context, 1, CreateMyAppointmentReq.ONLINE, "BOOK");
            paid(context, "SO1", 1000);
            var service = context.getBean(AppointmentService.class);
            login(LoginUser.consumer("USR1", "customer"));
            conflict(() -> service.cancelMyAppointment("USR1", booked.appointmentNo(),
                    new CancelAppointmentReq(booked.revision(), "busy"), "CANCEL"),
                    StoreSaleCheckout.APPOINTMENT_PAID_CONTACT_STORE);
            var preview = service.previewMyAppointmentChange("USR1", booked.appointmentNo(),
                    new PreviewMyAppointmentChangeReq(booked.revision(), start,
                            List.of(new AppointmentItemReq("SKU", 2)), "P1"));
            conflict(() -> service.changeMyAppointment("USR1", booked.appointmentNo(),
                    new ChangeAppointmentReq(preview.previewNo(), booked.revision(), "more", null), "CHANGE"),
                    StoreSaleCheckout.APPOINTMENT_PAID_CONTACT_STORE);
            assertThat(appointmentStatus(booked.appointmentNo())).isEqualTo("CONFIRMED");
            assertThat(cancels).isEmpty();
            assertThat(tradeState("SO1")).isEqualTo(TradeState.PAID);

            // 门店退款、还没到店：取消预约、释放占用（规则 12）
            refundedInFull(context, "SO1", 1000);
            assertThat(appointmentStatus(booked.appointmentNo())).isEqualTo("CANCELLED");
        });
    }

    // ------------------------------------------------------------------ 组合：预约线上付 × 账单与追踪 × 开工闸门

    /** H5 线上付预约 2 项，到店只有 1 项对得上（另一项订单行是别的项目），到店绑定只绑 1 个任务。 */
    WorkOrderVO arriveWithOneOfTwo(ApplicationContext context, MyAppointmentVO booked) {
        sql.update("UPDATE bty_service_submission SET frozen_command=JSON_SET(frozen_command,"
                + " '$.tasks[1].skuNo', 'OTHER', '$.tasks[1].selectionRef', 'GONE')");
        return arrive(context, booked.appointmentNo());
    }

    @Test
    void prepaidAppointmentArrivalShowsInBillWithUnusedLines() {
        withTechnician().run(context -> {
            var booked = book(context, 2, CreateMyAppointmentReq.ONLINE, "BOOK");
            String order = booked.payment().storeOrderNo();
            paid(context, order, 2000);
            assertThat(tradeState(order)).isEqualTo(TradeState.PAID);

            var opened = arriveWithOneOfTwo(context, booked);
            String bound = sql.queryForObject("SELECT task_no FROM bty_service_task WHERE binding_revision=1",
                    String.class);
            String boundLine = sql.queryForObject("SELECT source_line_ref FROM bty_trade_binding WHERE task_no=?",
                    String.class, bound);
            String unusedLine = creates.getFirst().lines().stream().map(IndustryStoreOrderPort.Line::sourceBatchNo)
                    .filter(line -> !line.equals(boundLine)).findFirst().orElseThrow();

            login(LoginUser.merchant("A", "operator"));
            var bill = context.getBean(WorkOrderBillService.class).getBill("E", "S", "A", opened.workOrderNo());
            assertThat(bill.sources()).singleElement().satisfies(source -> {
                assertThat(source.kind()).isEqualTo(SourceBillVO.KIND_STORE_SALE);
                assertThat(source.storeOrderNo()).isEqualTo(order);
                assertThat(source.status()).isEqualTo(View.PAID);
                assertThat(source.tradeState()).isEqualTo(TradeState.PAID);
                assertThat(source.dueMinor()).isEqualTo(2000);
                assertThat(source.paidMinor()).isEqualTo(2000);
                // 来源只列当前绑在这张单上的任务；已付即完整
                assertThat(source.tasks()).singleElement().satisfies(task -> {
                    assertThat(task.taskNo()).isEqualTo(bound);
                    assertThat(task.sourceState()).isEqualTo("BOUND_OBSERVED");
                });
                assertThat(source.complete()).isTrue();
                assertThat(source.blockingReasons()).isEmpty();
                // 没做的那一项：已付未用，由前台在零售那张单上退
                assertThat(source.unusedLines()).singleElement().satisfies(line -> {
                    assertThat(line.sourceLineNo()).isEqualTo(unusedLine).startsWith("BTAP");
                    assertThat(line.qty()).isEqualByComparingTo(java.math.BigDecimal.ONE);
                });
            });
            // 另一个任务没绑：整张账单还不完整，但不是未付
            assertThat(bill.blockingReasons()).contains("UNBOUND_TASKS").doesNotContain("SOURCE_UNPAID");
            assertThat(bill.complete()).isFalse();

            // 追踪：按预约那张门店订单号找回工单
            var trace = context.getBean(WorkOrderBillService.class).getTrace("E", "S", "A", order);
            assertThat(trace.workOrderNo()).isEqualTo(opened.workOrderNo());
            assertThat(trace.submissions()).singleElement().satisfies(s -> {
                assertThat(s.action()).isEqualTo("APPOINTMENT_PREPAY");
                assertThat(s.storeOrder().storeOrderNo()).isEqualTo(order);
                assertThat(s.storeOrder().status()).isEqualTo(View.PAID);
            });

            // 开工闸门：已绑的任务凭预约那张已付单过闸，不经柜台送审，也不要执行准备；资源占用随之开始。
            // 对照 unpaidPrepaidAppointmentBillShowsSourceUnpaid：同一步未付时停在交易闸门（TRADE_ORDER_UNPAID）。
            assertThat(count("SELECT COUNT(*) FROM bty_service_submission WHERE action='STORE_SALE'")).isZero();
            startBound(context, opened.workOrderNo(), bound);
            assertThat(taskStatus(bound)).isEqualTo("IN_SERVICE");
            assertThat(holdStatus()).isEqualTo("IN_USE");
            assertThat(creates).hasSize(1);
        });
    }

    /** 同一技师先后两项（占用 09:57–10:21、10:27–10:51）：各在自己那段里开工，都完工后占用结束。 */
    @Test
    void prepaidAppointmentStartsBothItemsInTheirOwnWindows() {
        withTechnician().run(context -> {
            var booked = book(context, 2, CreateMyAppointmentReq.ONLINE, "BOOK");
            paid(context, booked.payment().storeOrderNo(), 2000);
            var opened = arrive(context, booked.appointmentNo());
            String first = taskAt(1);
            String second = taskAt(2);

            // 早于预约开始：整笔回滚
            conflict(() -> startAt(context, opened.workOrderNo(), first, -10), "ACTUAL_OUTSIDE_BOOKING");
            assertThat(taskStatus(first)).isEqualTo("PENDING");
            assertThat(holdStatus()).isEqualTo("CONFIRMED");

            startAt(context, opened.workOrderNo(), first, 1);
            assertThat(taskStatus(first)).isEqualTo("IN_SERVICE");
            assertThat(holdStatus()).isEqualTo("IN_USE");
            // 只消耗第一项，第二项还按预约时段占着
            assertThat(unitStatuses(first)).containsExactly("CONSUMED");
            assertThat(unitStatuses(second)).containsExactly("CONFIRMED");
            finishAt(context, opened.workOrderNo(), first, 20);
            assertThat(holdStatus()).isEqualTo("IN_USE");

            startAt(context, opened.workOrderNo(), second, 31);
            assertThat(taskStatus(second)).isEqualTo("IN_SERVICE");
            finishAt(context, opened.workOrderNo(), second, 50);
            assertThat(List.of(taskStatus(first), taskStatus(second))).containsOnly("DONE");
            assertThat(holdStatus()).isEqualTo("FINISHED");
        });
    }

    /** 第一项超时到第二项时段之后：第二项照常开工。 */
    @Test
    void secondItemStartsLateAfterFirstOverruns() {
        withTechnician().run(context -> {
            var booked = book(context, 2, CreateMyAppointmentReq.ONLINE, "BOOK");
            paid(context, booked.payment().storeOrderNo(), 2000);
            var opened = arrive(context, booked.appointmentNo());
            startAt(context, opened.workOrderNo(), taskAt(1), 1);
            finishAt(context, opened.workOrderNo(), taskAt(1), 60);
            startAt(context, opened.workOrderNo(), taskAt(2), 61);
            assertThat(taskStatus(taskAt(2))).isEqualTo("IN_SERVICE");
        });
    }

    /** 第一项做着时整单退款，没开工的第二项作废：它的时段立刻放出来、别人能约；第一项照常做完、工单收尾。 */
    @Test
    void voidedItemIsReleasedAtOnceWhileTheOtherIsInService() {
        withTechnician().run(context -> {
            var booked = book(context, 2, CreateMyAppointmentReq.ONLINE, "BOOK");
            String order = booked.payment().storeOrderNo();
            paid(context, order, 2000);
            var opened = arrive(context, booked.appointmentNo());
            startAt(context, opened.workOrderNo(), taskAt(1), 1);

            refundedInFull(context, order, 2000);
            assertThat(taskStatus(taskAt(2))).isEqualTo("VOIDED");
            assertThat(unitStatuses(taskAt(2))).containsExactly("RELEASED");
            assertThat(unitStatuses(taskAt(1))).containsExactly("CONSUMED");
            assertThat(reserved()).isZero();
            assertThat(workOrderStatus(opened)).isEqualTo("IN_SERVICE");
            assertThat(holdStatus()).isEqualTo("IN_USE");
            // 重复的退款事件：不再动占用
            refundedInFull(context, order, 2000);
            assertThat(reserved()).isZero();

            // 同一技师放出来的时段，别的预约马上能约
            var next = book(context, 1, CreateMyAppointmentReq.ONLINE, "NEXT", start.plusMinutes(30));
            assertThat(next.status()).isEqualTo("CONFIRMED");
            assertThat(reserved()).isPositive();
        });
    }

    /** 还没开工，两项分两张单付，先退第一张：只作废、只放第一项，另一项照常开工做完。 */
    @Test
    void voidingOneItemBeforeAnyStartLeavesTheOtherStartable() {
        withTechnician().run(context -> {
            var split = splitOrders(context);
            refundedInFull(context, split.first(), 2000);
            assertThat(taskStatus(split.bound())).isEqualTo("VOIDED");
            assertThat(unitStatuses(split.bound())).containsExactly("RELEASED");
            assertThat(unitStatuses(split.other())).containsExactly("CONFIRMED");
            assertThat(holdStatus()).isEqualTo("CONFIRMED");
            assertThat(appointmentStatus(split.appointmentNo())).isEqualTo("ARRIVED");
            assertThat(workOrderStatus(split.opened())).isEqualTo("OPEN");

            int minute = split.other().equals(taskAt(1)) ? 1 : 31;
            startAt(context, split.opened().workOrderNo(), split.other(), minute);
            assertThat(taskStatus(split.other())).isEqualTo("IN_SERVICE");
            finishAt(context, split.opened().workOrderNo(), split.other(), minute + 15);
            assertThat(workOrderStatus(split.opened())).isEqualTo("FINISHED");
            assertThat(holdStatus()).isEqualTo("FINISHED");
            assertThat(reserved()).isZero();
        });
    }

    /** 两张单先后全额退款：第一张只放一项，第二张之后全部作废，仍走整单释放、预约取消，不重复扣。 */
    @Test
    void voidingItemsOneByOneStillReleasesTheWholeBooking() {
        withTechnician().run(context -> {
            var split = splitOrders(context);
            refundedInFull(context, split.first(), 2000);
            refundedInFull(context, split.second(), 1000);
            assertThat(tradeState(split.second())).isEqualTo(TradeState.REFUNDED);
            assertThat(appointmentStatus(split.appointmentNo())).isEqualTo("CANCELLED");
            assertThat(workOrderStatus(split.opened())).isEqualTo("VOIDED");
            assertThat(holdStatus()).isEqualTo("RELEASED");
            assertThat(unitStatuses(split.other())).containsExactly("RELEASED");
            assertThat(reserved()).isZero();
        });
    }

    /** 同一预约的两项分在两张已付的单上：{@code bound} 用预约那张 {@code first}，{@code other} 用柜台那张 {@code second}。 */
    record Split(String appointmentNo, WorkOrderVO opened, String first, String bound, String second, String other) {}

    Split splitOrders(ApplicationContext context) {
        var booked = book(context, 2, CreateMyAppointmentReq.ONLINE, "BOOK");
        String first = booked.payment().storeOrderNo();
        paid(context, first, 2000);
        var opened = arriveWithOneOfTwo(context, booked);
        String bound = sql.queryForObject("SELECT task_no FROM bty_service_task WHERE binding_revision=1",
                String.class);
        String other = opened.taskNos().stream().filter(task -> !task.equals(bound)).findFirst().orElseThrow();
        String second = resubmit(context, opened.workOrderNo(), "SALE", List.of(other)).storeOrder().storeOrderNo();
        paid(context, second, 1000);
        return new Split(booked.appointmentNo(), opened, first, bound, second, other);
    }

    /** 第一项已完工、第二项还没开工时整单退款：作废第二项的同时工单收尾，能关单；重复的退款事件不再动它。 */
    @Test
    void refundAfterTheRestIsDoneFinishesTheWorkOrder() {
        withTechnician().run(context -> {
            var booked = book(context, 2, CreateMyAppointmentReq.ONLINE, "BOOK");
            String order = booked.payment().storeOrderNo();
            paid(context, order, 2000);
            var opened = arrive(context, booked.appointmentNo());
            startAt(context, opened.workOrderNo(), taskAt(1), 1);
            finishAt(context, opened.workOrderNo(), taskAt(1), 20);
            assertThat(workOrderStatus(opened)).isEqualTo("IN_SERVICE");

            refundedInFull(context, order, 2000);
            assertThat(List.of(taskStatus(taskAt(1)), taskStatus(taskAt(2)))).containsExactly("DONE", "VOIDED");
            assertServiceFinished(opened);
            long revision = workOrderRevision(opened);
            refundedInFull(context, order, 2000);
            assertThat(workOrderRevision(opened)).isEqualTo(revision);

            login(LoginUser.merchant("A", "operator"));
            context.getBean(ServiceTaskWorkflowService.class).closeWorkOrder("E", "S", "A", opened.workOrderNo(),
                    new CloseWorkOrderReq(revision), "K-CLOSE");
            assertThat(workOrderStatus(opened)).isEqualTo("CLOSED");
            assertThat(appointmentStatus(booked.appointmentNo())).isEqualTo("COMPLETED");
        });
    }

    // ------------------------------------------------------------------ 只退一项（TDD-美业只退一项作废对应任务）

    /** 做着第一项时按行退掉第二项：只作废第二项、放它的时段，单仍是已付；重复通知不动；第一项做完工单收尾。 */
    @Test
    void refundingOneLineVoidsOnlyItsTask() {
        withTechnician().run(context -> {
            var booked = book(context, 2, CreateMyAppointmentReq.ONLINE, "BOOK");
            String order = booked.payment().storeOrderNo();
            paid(context, order, 2000);
            var opened = arrive(context, booked.appointmentNo());
            startAt(context, opened.workOrderNo(), taskAt(1), 1);

            retailRefundsPieceOf(order, taskAt(2));
            for (int i = 0; i < 2; i++) partRefundNotice(context, order, 2000);
            assertThat(taskStatus(taskAt(1))).isEqualTo("IN_SERVICE");
            assertThat(taskStatus(taskAt(2))).isEqualTo("VOIDED");
            assertThat(unitStatuses(taskAt(2))).containsExactly("RELEASED");
            assertThat(tradeState(order)).isEqualTo(TradeState.PAID);

            finishAt(context, opened.workOrderNo(), taskAt(1), 20);
            assertServiceFinished(opened);
        });
    }

    /** 第一项已完工，再退掉没做的第二项：工单随即收尾。 */
    @Test
    void refundingTheLastOpenLineFinishesTheWorkOrder() {
        withTechnician().run(context -> {
            var booked = book(context, 2, CreateMyAppointmentReq.ONLINE, "BOOK");
            String order = booked.payment().storeOrderNo();
            paid(context, order, 2000);
            var opened = arrive(context, booked.appointmentNo());
            startAt(context, opened.workOrderNo(), taskAt(1), 1);
            finishAt(context, opened.workOrderNo(), taskAt(1), 20);
            retailRefundsPieceOf(order, taskAt(2));
            partRefundNotice(context, order, 2000);
            assertThat(taskStatus(taskAt(2))).isEqualTo("VOIDED");
            assertServiceFinished(opened);
        });
    }

    /** 柜台单同一服务两份是一行：退一份只作废排在后面的那项，再退一份全部作废、工单作废、预约取消。 */
    @Test
    void refundingPiecesOfAMergedLineVoidsTheLastTaskFirst() {
        withTechnician().run(context -> {
            var booked = book(context, 2, CreateMyAppointmentReq.AT_STORE, "BOOK");
            var opened = arrive(context, booked.appointmentNo());
            String order = resubmit(context, opened.workOrderNo(), "SALE", List.of(taskAt(1), taskAt(2))).storeOrder()
                    .storeOrderNo();
            assertThat(creates.getLast().lines()).hasSize(1);
            paid(context, order, 2000);

            retailRefundsPieceOf(order, taskAt(1));
            partRefundNotice(context, order, 2000);
            assertThat(List.of(taskStatus(taskAt(1)), taskStatus(taskAt(2)))).containsExactly("PENDING", "VOIDED");
            assertThat(appointmentStatus(booked.appointmentNo())).isEqualTo("ARRIVED");

            retailRefundsPieceOf(order, taskAt(1));
            partRefundNotice(context, order, 2000);
            assertThat(taskStatus(taskAt(1))).isEqualTo("VOIDED");
            assertThat(workOrderStatus(opened)).isEqualTo("VOIDED");
            assertThat(appointmentStatus(booked.appointmentNo())).isEqualTo("CANCELLED");
            assertThat(reserved()).isZero();
        });
    }

    /** 只按金额退、或退的是做着的那一项：任务都不动。 */
    @Test
    void amountOnlyOrStartedLineRefundLeavesTasksAlone() {
        withTechnician().run(context -> {
            var booked = book(context, 2, CreateMyAppointmentReq.ONLINE, "BOOK");
            String order = booked.payment().storeOrderNo();
            paid(context, order, 2000);
            var opened = arrive(context, booked.appointmentNo());
            partRefundNotice(context, order, 2000);
            assertThat(taskStatus(taskAt(2))).isEqualTo("PENDING");
            startAt(context, opened.workOrderNo(), taskAt(1), 1);
            retailRefundsPieceOf(order, taskAt(1));
            partRefundNotice(context, order, 2000);
            assertThat(List.of(taskStatus(taskAt(1)), taskStatus(taskAt(2)))).containsExactly("IN_SERVICE", "PENDING");
        });
    }

    /** 退款通知丢了：退掉的那项开工时被拦下并作废，另一项照常。零售暂时查不到时不挡已付的开工。 */
    @Test
    void refundedTaskCannotStartEvenWithoutTheNotice() {
        withTechnician().run(context -> {
            var booked = book(context, 2, CreateMyAppointmentReq.ONLINE, "BOOK");
            String order = booked.payment().storeOrderNo();
            paid(context, order, 2000);
            var opened = arrive(context, booked.appointmentNo());
            retailRefundsPieceOf(order, taskAt(2));
            assertThatThrownBy(() -> startAt(context, opened.workOrderNo(), taskAt(2), 31))
                    .isInstanceOf(BizException.class);
            assertThat(taskStatus(taskAt(2))).isEqualTo("VOIDED");
            refundLookupFailure = new IllegalStateException("retail down");
            startAt(context, opened.workOrderNo(), taskAt(1), 1);
            assertThat(taskStatus(taskAt(1))).isEqualTo("IN_SERVICE");
        });
    }

    /** 通知比零售记份数早到（刷卡退款抢先回报）：恢复任务 5 分钟后复查，退掉的那项作废、时段放出。 */
    @Test
    void recoveryVoidsTheLineWhoseNoticeCameBeforeItsQuantity() {
        withTechnician().run(context -> {
            var booked = book(context, 2, CreateMyAppointmentReq.ONLINE, "BOOK");
            String order = booked.payment().storeOrderNo();
            String submission = creates.getFirst().clientOrderNo();
            paid(context, order, 2000);
            arrive(context, booked.appointmentNo());
            partRefundNotice(context, order, 2000);
            retailRefundsPieceOf(order, taskAt(2));
            assertThat(taskStatus(taskAt(2))).isEqualTo("PENDING");

            observedAgo(submission, Duration.ofMinutes(6));
            refundLookupFailure = new IllegalStateException("retail down");
            runRecoveryJob(context);
            assertThat(taskStatus(taskAt(2))).isEqualTo("PENDING");
            refundLookupFailure = null;
            // 刚查过，这一轮不挑
            runRecoveryJob(context);
            assertThat(taskStatus(taskAt(2))).isEqualTo("PENDING");

            observedAgo(submission, Duration.ofMinutes(6));
            runRecoveryJob(context);
            assertThat(List.of(taskStatus(taskAt(1)), taskStatus(taskAt(2)))).containsExactly("PENDING", "VOIDED");
            assertThat(unitStatuses(taskAt(2))).containsExactly("RELEASED");
            assertThat(tradeState(order)).isEqualTo(TradeState.PAID);
        });
    }

    /** 退款通知丢了、其余都已做完的门店现价单：恢复任务作废退掉的那项，工单随之收尾。 */
    @Test
    void recoveryFinishesTheWorkOrderWhenTheRefundNoticeIsLost() {
        withTechnician().run(context -> {
            var booked = book(context, 2, CreateMyAppointmentReq.ONLINE, "BOOK");
            String order = booked.payment().storeOrderNo();
            paid(context, order, 2000);
            var opened = arrive(context, booked.appointmentNo());
            startAt(context, opened.workOrderNo(), taskAt(1), 1);
            finishAt(context, opened.workOrderNo(), taskAt(1), 20);
            retailRefundsPieceOf(order, taskAt(2));

            observedAgo(creates.getFirst().clientOrderNo(), Duration.ofMinutes(6));
            runRecoveryJob(context);
            assertThat(taskStatus(taskAt(2))).isEqualTo("VOIDED");
            assertServiceFinished(opened);
        });
    }

    /** 线上付的预约到店前就退掉一项：到店开单后那一项直接作废。 */
    @Test
    void lineRefundedBeforeArrivalIsVoidedOnArrival() {
        withTechnician().run(context -> {
            var booked = book(context, 2, CreateMyAppointmentReq.ONLINE, "BOOK");
            String order = booked.payment().storeOrderNo();
            paid(context, order, 2000);
            refundedPieces.put(order + "|" + creates.getLast().lines().getLast().sourceBatchNo(), 1);
            partRefundNotice(context, order, 2000);
            assertThat(appointmentStatus(booked.appointmentNo())).isEqualTo("CONFIRMED");
            var opened = arrive(context, booked.appointmentNo());
            assertThat(List.of(taskStatus(taskAt(1)), taskStatus(taskAt(2)))).containsExactly("PENDING", "VOIDED");
            assertThat(workOrderStatus(opened)).isEqualTo("OPEN");
        });
    }

    /** 占用已经不在或不是当前的：退款照记，工单照样收尾，占用留给门店处理；没开工的工单则与预约一起保持原状。 */
    @ParameterizedTest
    @ValueSource(strings = {"deleted=1", "is_current=0"})
    void refundIsRecordedEvenWhenTheHoldIsGone(String broken) {
        withTechnician().run(context -> {
            var booked = book(context, 2, CreateMyAppointmentReq.ONLINE, "BOOK");
            String order = booked.payment().storeOrderNo();
            paid(context, order, 2000);
            var opened = arrive(context, booked.appointmentNo());
            startAt(context, opened.workOrderNo(), taskAt(1), 1);
            finishAt(context, opened.workOrderNo(), taskAt(1), 20);
            sql.update("UPDATE rsv_booking SET " + broken);

            refundedInFull(context, order, 2000);
            assertThat(tradeState(order)).isEqualTo(TradeState.REFUNDED);
            assertThat(taskStatus(taskAt(2))).isEqualTo("VOIDED");
            assertThat(workOrderStatus(opened)).isEqualTo("FINISHED");
        });
    }

    @Test
    void unstartedWorkOrderStaysWithItsAppointmentWhenTheHoldCannotBeReleased() {
        withTechnician().run(context -> {
            var booked = book(context, 2, CreateMyAppointmentReq.ONLINE, "BOOK");
            String order = booked.payment().storeOrderNo();
            paid(context, order, 2000);
            var opened = arrive(context, booked.appointmentNo());
            sql.update("UPDATE rsv_booking SET is_current=0");

            refundedInFull(context, order, 2000);
            assertThat(tradeState(order)).isEqualTo(TradeState.REFUNDED);
            assertThat(taskStatus(taskAt(1))).isEqualTo("VOIDED");
            assertThat(appointmentStatus(booked.appointmentNo())).isEqualTo("ARRIVED");
            assertThat(workOrderStatus(opened)).isEqualTo("OPEN");
        });
    }

    /** 工单服务完成；占用收掉，没开始的第二项的时段放出来。 */
    void assertServiceFinished(WorkOrderVO opened) {
        assertThat(workOrderStatus(opened)).isEqualTo("FINISHED");
        assertThat(holdStatus()).isEqualTo("FINISHED");
        assertThat(unitStatuses(taskAt(2))).containsExactly("RELEASED");
        assertThat(reserved()).isZero();
    }

    /** 任务所属预约项目的占用单元现在的状态（去重）。 */
    List<String> unitStatuses(String task) {
        return sql.queryForList("SELECT DISTINCT u.status FROM rsv_booking_unit u JOIN bty_service_task t"
                + " ON u.source_line_ref LIKE CONCAT(t.appointment_item_no, ':%') WHERE t.task_no=?", String.class,
                task);
    }

    /** 预约开始后一分钟开工这一个任务（资源占用到预约时间才能开始，引擎按门店时钟）。 */
    void startBound(ApplicationContext context, String workOrderNo, String task) {
        startAt(context, workOrderNo, task, 1);
    }

    @Test
    void unpaidPrepaidAppointmentBillShowsSourceUnpaid() {
        withTechnician().run(context -> {
            var booked = book(context, 2, CreateMyAppointmentReq.ONLINE, "BOOK");
            String order = booked.payment().storeOrderNo();
            var opened = arrive(context, booked.appointmentNo());

            var bill = context.getBean(WorkOrderBillService.class).getBill("E", "S", "A", opened.workOrderNo());
            // 到店未付：来源是预约那张单，未付；Pocket 收款就收 sources[].storeOrderNo
            assertThat(bill.sources()).singleElement().satisfies(source -> {
                assertThat(source.kind()).isEqualTo(SourceBillVO.KIND_STORE_SALE);
                assertThat(source.storeOrderNo()).isEqualTo(order);
                assertThat(source.status()).isEqualTo(View.AWAITING_PAYMENT);
                assertThat(source.tradeState()).isEqualTo(TradeState.AWAITING_PAYMENT);
                assertThat(source.outstandingMinor()).isEqualTo(2000);
                assertThat(source.tasks()).hasSize(2);
                assertThat(source.complete()).isFalse();
                assertThat(source.blockingReasons()).containsExactly("SOURCE_UNPAID");
                // 未付不列已付未用
                assertThat(source.unusedLines()).isEmpty();
            });
            assertThat(bill.blockingReasons()).contains("SOURCE_UNPAID").doesNotContain("UNBOUND_TASKS");
            assertThat(bill.complete()).isFalse();

            // 开工闸门：到店绑定的任务按这张未付单拦下（向零售查过仍未付），任务不动
            String task = opened.taskNos().getFirst();
            conflict(() -> startBound(context, opened.workOrderNo(), task), "TRADE_ORDER_UNPAID");
            assertThat(taskStatus(task)).isEqualTo("PENDING");
            assertThat(tradeState(order)).isEqualTo(TradeState.AWAITING_PAYMENT);
        });
    }
}
