package ai.neargo.shop.beauty.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.beauty.dto.PrepareServiceTaskReq;
import ai.neargo.shop.beauty.dto.ServiceTaskActionReq;
import ai.neargo.shop.beauty.dto.SubmitServicesReq;
import ai.neargo.shop.beauty.dto.WorkOrderVO;
import ai.neargo.shop.beauty.entity.BtyServiceSubmission.TradeState;
import ai.neargo.shop.beauty.service.ServiceSubmissionService;
import ai.neargo.shop.beauty.service.ServiceTaskPreparationService;
import ai.neargo.shop.beauty.service.ServiceTaskWorkflowService;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.pay.MarketPort;
import ai.neargo.shop.spi.personnel.PersonnelOperatorFactsPort;
import ai.neargo.shop.spi.product.ServiceProductFactsPort;
import ai.neargo.shop.spi.trade.IndustryStoreOrderPort;
import ai.neargo.shop.spi.trade.IndustryStoreOrderPort.View;
import ai.neargo.shop.spi.trade.ManualServiceAdmissionPort.CounterCustomerRef;
import ai.neargo.shop.spi.user.MerchantQueryPort;

import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.ApplicationContext;

import java.lang.reflect.Proxy;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 开工闸门按任务当前绑定的准入类型分流（TDD-美业结账改走零售门店订单 S5：AC4、AC5、AC10；规则 5、评审修订 R9）。
 * 柜台送审建出零售门店销售单（零售是受控的假端口，与 {@link StoreSaleCheckoutIT} 同一语义）；任务的技师安排直接写进执行快照，
 * 本人关联是受控夹具（技师 P1）。
 */
class ServiceTaskStartGateIT extends SourceFixture {
    /** 零售那边的门店订单，按 clientOrderNo（送审号）只建一张。 */
    final Map<String, View> retail = new ConcurrentHashMap<>();
    final AtomicInteger gets = new AtomicInteger();

    @Override
    ApplicationContextRunner business() {
        return super.business()
                .withBean(IndustryStoreOrderPort.class, this::storeOrders)
                .withBean(ServiceProductFactsPort.class, () -> (entity, store, sku) ->
                        new ServiceProductFactsPort.Fact(entity, store, sku, "G", 1000, 17, 7L, 0L))
                .withBean(MerchantQueryPort.class, () -> (MerchantQueryPort) Proxy.newProxyInstance(
                        MerchantQueryPort.class.getClassLoader(), new Class<?>[] {MerchantQueryPort.class},
                        (proxy, method, args) -> "TW"))
                .withBean(MarketPort.class, () -> (MarketPort) Proxy.newProxyInstance(
                        MarketPort.class.getClassLoader(), new Class<?>[] {MarketPort.class},
                        (proxy, method, args) -> Optional.of(
                                new MarketPort.MarketBrief("TW", "台灣", "TWD", 0, "Asia/Taipei", 1, true))))
                .withBean(PersonnelOperatorFactsPort.class, () -> query -> new PersonnelOperatorFactsPort.Observation(
                        PersonnelOperatorFactsPort.LinkState.LINKED, Instant.parse("2026-01-01T00:00:00Z"),
                        new PersonnelOperatorFactsPort.OperatorPersonnelFact("P1", "AP1", 1, 1, 1,
                                Instant.parse("2020-01-01T00:00:00Z"), null)));
    }

    IndustryStoreOrderPort storeOrders() {
        return new IndustryStoreOrderPort() {
            @Override
            public View create(CreateCommand command) {
                outside();
                long total = command.lines().stream().mapToLong(Line::amountMinor).sum();
                return retail.computeIfAbsent(command.clientOrderNo(), client -> new View(
                        "SO" + (retail.size() + 1), client, View.AWAITING_PAYMENT, command.currency(), total, 0));
            }

            @Override
            public View get(String entityNo, String storeNo, String storeOrderNo) {
                outside();
                gets.incrementAndGet();
                return retail.values().stream().filter(v -> v.storeOrderNo().equals(storeOrderNo)).findFirst()
                        .orElseThrow(() -> BizException.of(ErrorCode.NOT_FOUND));
            }

            @Override
            public View cancel(String entityNo, String storeNo, String operatorNo, String storeOrderNo, String reason) {
                throw new AssertionError("no cancel in start gate");
            }
        };
    }

    int count(String query, Object... args) {
        return sql.queryForObject(query, Integer.class, args);
    }

    /** 单任务工单送审建单，并把任务安排给 P1（到店开单才有的安排，这里直接写快照）。 */
    String storeSaleTask(ApplicationContext context) {
        WorkOrderVO root = open(context, 1, "OPEN");
        String task = root.taskNos().getFirst();
        context.getBean(ServiceSubmissionService.class).submitForWorkOrder("E", "S", "A", root.workOrderNo(),
                new SubmitServicesReq(0, root.scopeRevision(), List.of(new SubmitServicesReq.TaskSelection(task, 0, 0)),
                        List.of(), new SubmitServicesReq.SourceSelection(SubmitServicesReq.SourceSelection.STORE_SALE,
                                null, null, null, Map.of(), null, null, null, null, null, List.of(),
                                new CounterCustomerRef("USER", "M1", null, null))), "SALE");
        sql.update("UPDATE bty_service_task SET appointment_item_no='ITEM1', execution_snapshot=JSON_SET("
                + "execution_snapshot, '$.assignmentState', 'ASSIGNED', '$.assignments', JSON_ARRAY(JSON_OBJECT("
                + "'appointmentItemNo', 'ITEM1', 'personnelNo', 'P1'))) WHERE task_no=?", task);
        gets.set(0);
        return task;
    }

    void paidAtRetail() {
        retail.replaceAll((client, v) -> new View(v.storeOrderNo(), client, View.PAID, v.currency(), v.totalMinor(),
                v.totalMinor()));
    }

    String workOrder() {
        return sql.queryForObject("SELECT work_order_no FROM bty_work_order", String.class);
    }

    long version(String task) {
        return sql.queryForObject("SELECT version FROM bty_service_task WHERE task_no=?", Long.class, task);
    }

    String status(String task) {
        return sql.queryForObject("SELECT status FROM bty_service_task WHERE task_no=?", String.class, task);
    }

    void start(ApplicationContext context, String task, String key) {
        login(LoginUser.merchant("A", "operator"));
        context.getBean(ServiceTaskWorkflowService.class).startTask("E", "S", "A", workOrder(), task,
                new ServiceTaskActionReq(version(task)), key);
    }

    static void conflict(ThrowingCallable call, String reason) {
        assertThatThrownBy(call).isInstanceOfSatisfying(BizException.class, failure -> {
            assertThat(failure.errorCode()).isEqualTo(ErrorCode.CONFLICT);
            assertThat(failure.args()).containsExactly(reason);
        });
    }

    @Test
    void startRefreshesFromRetailWhenEventLost() {
        business().run(context -> {
            String task = storeSaleTask(context);
            // 付款事件丢了：零售已付，行业库还记着待付
            paidAtRetail();
            assertThat(count("SELECT COUNT(*) FROM bty_service_submission WHERE trade_state='AWAITING_PAYMENT'"))
                    .isOne();

            start(context, task, "K-START");

            assertThat(gets).hasValue(1);
            assertThat(status(task)).isEqualTo("IN_SERVICE");
            assertThat(count("SELECT COUNT(*) FROM bty_service_submission WHERE trade_state='PAID'")).isOne();
            assertThat(count("SELECT COUNT(*) FROM bty_service_step WHERE task_no=?", task)).isOne();
        });
    }

    @Test
    void unpaidStoreSaleRejectedWithTradeOrderUnpaid() {
        business().run(context -> {
            String task = storeSaleTask(context);

            conflict(() -> start(context, task, "K-START"), "TRADE_ORDER_UNPAID");

            // 开工前向零售查过一次，仍未付：拒绝，任务不动
            assertThat(gets).hasValue(1);
            assertThat(status(task)).isEqualTo("PENDING");
            assertThat(count("SELECT COUNT(*) FROM bty_service_step")).isZero();
            assertThat(count("SELECT COUNT(*) FROM bty_service_submission WHERE trade_state=?",
                    TradeState.AWAITING_PAYMENT)).isOne();
        });
    }

    @Test
    void paidAppointmentOrderStartsWithoutCounterCheckout() {
        business().run(context -> {
            // H5 预约线上付（AC12、AC15）：预约即建单，顾客在链接上付清
            login(LoginUser.consumer("USR1", "customer"));
            var appointments = context.getBean(ai.neargo.shop.beauty.service.AppointmentService.class);
            var preview = appointments.previewMyAppointment("USR1", preview(1));
            var booked = appointments.createMyAppointment("USR1", new ai.neargo.shop.beauty.dto.CreateMyAppointmentReq(
                    preview.previewNo(), List.of(), null, ai.neargo.shop.beauty.dto.CreateMyAppointmentReq.ONLINE),
                    "BOOK");
            String order = booked.payment().storeOrderNo();
            paidAtRetail();
            context.getBean(ai.neargo.shop.beauty.service.impl.StoreSaleCheckout.class).onPaid("E", order, 1000);

            // 到店开单：任务直接绑到这张已付的单，不经柜台送审
            login(LoginUser.merchant("A", "operator"));
            var arrival = context.getBean(ai.neargo.shop.beauty.service.ReceptionService.class).checkIn("E", "S", "A",
                    request(booked.appointmentNo(), booked.revision()), "ARRIVE");
            var opened = appointments.openWorkOrderFromAppointment("E", "S", "A", booked.appointmentNo(),
                    new ai.neargo.shop.beauty.dto.OpenAppointmentWorkOrderReq(arrival.revision(), List.of()), "OPEN");
            String task = opened.taskNos().getFirst();
            assertThat(count("SELECT COUNT(*) FROM bty_service_submission WHERE action='STORE_SALE'")).isZero();
            gets.set(0);
            // 资源占用到预约时间才能开始（引擎按门店时钟）
            clockAt = start.toInstant().plusSeconds(60);

            start(context, task, "K-START");

            assertThat(gets).hasValue(0);
            assertThat(status(task)).isEqualTo("IN_SERVICE");
            assertThat(count("SELECT COUNT(*) FROM bty_service_execution_fence")).isZero();
        });
    }

    @Test
    void paidStoreSaleStartsWithoutPreparation() {
        business().run(context -> {
            String task = storeSaleTask(context);
            sql.update("UPDATE bty_service_submission SET trade_state='PAID' WHERE action='STORE_SALE'");

            start(context, task, "K-START");

            // 已付：不再向零售查，也不需要执行准备（没有执行围栏）
            assertThat(gets).hasValue(0);
            assertThat(status(task)).isEqualTo("IN_SERVICE");
            assertThat(count("SELECT COUNT(*) FROM bty_service_execution_fence")).isZero();
        });
    }

    @Test
    void manualOfflineBindingStillRequiresPreparation() {
        business().run(context -> {
            String task = storeSaleTask(context);
            // 旧 V4 单：绑定是人工准入（MANUAL_OFFLINE）。交易进度即使是已付也不看，仍要执行准备
            sql.update("UPDATE bty_service_submission SET trade_state='PAID' WHERE action='STORE_SALE'");
            sql.update("UPDATE bty_source_allocation_guard SET admission_kind='MANUAL_OFFLINE', customer_kind='USER',"
                    + " buyer_no='M1', manual_source_revision=1, manual_source_hash=REPEAT('a',64)");
            sql.update("UPDATE bty_trade_binding SET admission_kind='MANUAL_OFFLINE', customer_kind='USER',"
                    + " buyer_no='M1', manual_source_revision=1, manual_source_hash=REPEAT('a',64)");

            conflict(() -> start(context, task, "K-START"), "EXECUTION_NOT_PREPARED");

            assertThat(gets).hasValue(0);
            assertThat(status(task)).isEqualTo("PENDING");
        });
    }

    @Test
    void preparationNotRequiredForStoreSale() {
        business().run(context -> {
            String task = storeSaleTask(context);
            login(LoginUser.merchant("A", "operator"));

            conflict(() -> context.getBean(ServiceTaskPreparationService.class).prepareTask("E", "S", "A",
                    workOrder(), task, new PrepareServiceTaskReq(version(task), 1, 1), "K-PREP"), "NOT_REQUIRED");

            assertThat(count("SELECT COUNT(*) FROM bty_service_execution_fence")).isZero();
        });
    }
}
