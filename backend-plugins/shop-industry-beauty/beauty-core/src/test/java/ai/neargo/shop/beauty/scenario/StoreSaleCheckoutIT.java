package ai.neargo.shop.beauty.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.neargo.job.api.JobInvocation;
import ai.neargo.job.api.TriggerType;
import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.beauty.dto.OpenAppointmentWorkOrderReq;
import ai.neargo.shop.beauty.dto.ServiceSubmissionVO;
import ai.neargo.shop.beauty.dto.SubmitServicesReq;
import ai.neargo.shop.beauty.dto.WorkOrderVO;
import ai.neargo.shop.beauty.entity.BtyServiceSubmission.TradeState;
import ai.neargo.shop.beauty.job.BeautyStoreOrderEventConsumer;
import ai.neargo.shop.beauty.job.BeautyStoreSaleRecoveryJob;
import ai.neargo.shop.beauty.service.AppointmentService;
import ai.neargo.shop.beauty.service.ReceptionService;
import ai.neargo.shop.beauty.service.ServiceSubmissionService;
import ai.neargo.shop.beauty.service.impl.StoreSaleCheckout;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.event.SysOutbox;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.pay.MarketPort;
import ai.neargo.shop.spi.product.ServiceProductFactsPort;
import ai.neargo.shop.spi.trade.IndustryStoreOrderPort;
import ai.neargo.shop.spi.trade.IndustryStoreOrderPort.View;
import ai.neargo.shop.spi.trade.ManualServiceAdmissionPort.CounterCustomerRef;
import ai.neargo.shop.spi.user.MerchantQueryPort;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.ApplicationContext;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.reflect.Proxy;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 送审即建零售门店销售单（TDD-美业结账改走零售门店订单 S3：AC1、AC2、AC9；规则 1–3、R1、R6–R8）。
 * 零售是受控的假端口：按 {@code clientOrderNo} 只建一张、再送回原单，与真实门店订单同一幂等语义。
 */
class StoreSaleCheckoutIT extends SourceFixture {
    final Map<String, View> retail = new ConcurrentHashMap<>();
    final List<IndustryStoreOrderPort.CreateCommand> creates = new CopyOnWriteArrayList<>();
    final AtomicInteger numbers = new AtomicInteger();
    final List<String> cancels = new CopyOnWriteArrayList<>();
    RuntimeException rejectWith;
    boolean loseResponse;
    /** 零售拒绝取消（收款尝试进行中，R10）。 */
    boolean refuseCancel;

    @Override
    ApplicationContextRunner business() {
        return super.business()
                .withBean(IndustryStoreOrderPort.class, this::storeOrders)
                .withBean(ServiceProductFactsPort.class, () -> (entity, store, sku) -> {
                    outside();
                    return new ServiceProductFactsPort.Fact(entity, store, sku, "G", 1000, 17, 7L, 0L);
                })
                .withBean(MerchantQueryPort.class, () -> (MerchantQueryPort) Proxy.newProxyInstance(
                        MerchantQueryPort.class.getClassLoader(), new Class<?>[] {MerchantQueryPort.class},
                        (proxy, method, args) -> {
                            if (!"marketOf".equals(method.getName())) throw new AssertionError(method.getName());
                            return "E".equals(args[0]) ? "TW" : null;
                        }))
                .withBean(MarketPort.class, () -> (MarketPort) Proxy.newProxyInstance(
                        MarketPort.class.getClassLoader(), new Class<?>[] {MarketPort.class},
                        (proxy, method, args) -> {
                            if (!"find".equals(method.getName())) throw new AssertionError(method.getName());
                            return Optional.of(new MarketPort.MarketBrief("TW", "台灣", "TWD", 0, "Asia/Taipei", 1, true))
                                    .filter(m -> m.market().equals(args[0]));
                        }));
    }

    IndustryStoreOrderPort storeOrders() {
        return new IndustryStoreOrderPort() {
            @Override
            public View create(CreateCommand command) {
                outside();
                creates.add(command);
                if (rejectWith != null) throw rejectWith;
                long total = command.lines().stream().mapToLong(Line::amountMinor).sum();
                var view = retail.computeIfAbsent(command.clientOrderNo(), client -> new View(
                        "SO" + numbers.incrementAndGet(), client, View.AWAITING_PAYMENT, command.currency(), total, 0));
                if (loseResponse) throw new UncheckedIOException(new IOException("controlled lost create response"));
                return view;
            }

            @Override
            public View get(String entityNo, String storeNo, String storeOrderNo) {
                outside();
                return retail.values().stream().filter(v -> v.storeOrderNo().equals(storeOrderNo)).findFirst()
                        .orElseThrow(() -> BizException.of(ErrorCode.NOT_FOUND));
            }

            @Override
            public View cancel(String entityNo, String storeNo, String operatorNo, String storeOrderNo, String reason) {
                outside();
                cancels.add(reason);
                if (refuseCancel) throw BizException.of(ErrorCode.STORE_ORDER_TERMINAL_PAYMENT_IN_PROGRESS);
                var order = get(entityNo, storeNo, storeOrderNo);
                var cancelled = new View(storeOrderNo, order.clientOrderNo(), View.CANCELLED, order.currency(),
                        order.totalMinor(), 0);
                retail.put(order.clientOrderNo(), cancelled);
                return cancelled;
            }
        };
    }

    SubmitServicesReq storeSale(WorkOrderVO root, long expectedRevision, String... taskNos) {
        return new SubmitServicesReq(expectedRevision, root.scopeRevision(),
                Arrays.stream(taskNos).map(task -> new SubmitServicesReq.TaskSelection(task, 0, 0)).toList(),
                List.of(),
                new SubmitServicesReq.SourceSelection(SubmitServicesReq.SourceSelection.STORE_SALE, null, null, null,
                        Map.of(), null, null, null, null, null, List.of(),
                        new CounterCustomerRef("USER", "M1", null, null)));
    }

    ServiceSubmissionVO submit(ApplicationContext context, WorkOrderVO root, String key, String... taskNos) {
        return context.getBean(ServiceSubmissionService.class)
                .submitForWorkOrder("E", "S", "A", root.workOrderNo(), storeSale(root, 0, taskNos), key);
    }

    int count(String query, Object... args) {
        return sql.queryForObject(query, Integer.class, args);
    }

    /** 按库里的当前版本组一次柜台送审（取消、退款之后任务版本与绑定版本都变了）。 */
    ServiceSubmissionVO resubmit(ApplicationContext context, String workOrderNo, String key, List<String> taskNos) {
        long revision = sql.queryForObject("SELECT version FROM bty_work_order WHERE work_order_no=?", Long.class,
                workOrderNo);
        long scope = sql.queryForObject("SELECT scope_revision FROM bty_work_order WHERE work_order_no=?", Long.class,
                workOrderNo);
        var selections = taskNos.stream().map(task -> new SubmitServicesReq.TaskSelection(task,
                sql.queryForObject("SELECT version FROM bty_service_task WHERE task_no=?", Long.class, task),
                sql.queryForObject("SELECT binding_revision FROM bty_service_task WHERE task_no=?", Long.class, task)))
                .toList();
        var req = new SubmitServicesReq(revision, scope, selections, List.of(),
                new SubmitServicesReq.SourceSelection(SubmitServicesReq.SourceSelection.STORE_SALE, null, null, null,
                        Map.of(), null, null, null, null, null, List.of(),
                        new CounterCustomerRef("USER", "M1", null, null)));
        return context.getBean(ServiceSubmissionService.class).submitForWorkOrder("E", "S", "A", workOrderNo, req,
                key);
    }

    /** 零售把这张单推到某个对外状态（付清、全额退款），已收按状态给。 */
    void retailMoves(String storeOrderNo, String status, long paidMinor) {
        retail.replaceAll((client, v) -> v.storeOrderNo().equals(storeOrderNo)
                ? new View(v.storeOrderNo(), client, status, v.currency(), v.totalMinor(), paidMinor) : v);
    }

    /** 零售在提交后发出的门店订单事件，经美业消费者收下（事务外，与 AfterCommit 通知同一形态）。 */
    void deliver(ApplicationContext context, String type, String storeOrderNo, String tail) {
        outside();
        var event = new SysOutbox();
        event.setEventType(type);
        event.setPayload("{\"storeOrderNo\":\"" + storeOrderNo + "\",\"payGroupNo\":\"G\",\"caller\":\"BEAUTY\","
                + "\"entityNo\":\"E\",\"storeNo\":\"S\"" + tail + "}");
        context.getBean(BeautyStoreOrderEventConsumer.class).consume(event);
    }

    void paid(ApplicationContext context, String storeOrderNo, long amount) {
        retailMoves(storeOrderNo, View.PAID, amount);
        deliver(context, "STORE_ORDER_PAID", storeOrderNo, ",\"payAmount\":" + amount + ",\"payChannel\":\"CASH\"");
    }

    void refundedInFull(ApplicationContext context, String storeOrderNo, long amount) {
        retailMoves(storeOrderNo, View.REFUNDED, amount);
        deliver(context, "STORE_ORDER_REFUNDED", storeOrderNo, ",\"refundNo\":\"R1\",\"refundMinor\":" + amount
                + ",\"refundedMinorTotal\":" + amount + ",\"full\":true");
    }

    String tradeState(String storeOrderNo) {
        return sql.queryForObject("SELECT trade_state FROM bty_service_submission WHERE store_order_no=?",
                String.class, storeOrderNo);
    }

    /** 让送审行看起来是 {@code age} 之前观察的（恢复任务按观察时刻挑到期的行，时刻一律 UTC）。 */
    void observedAgo(String submissionNo, java.time.Duration age) {
        sql.update("UPDATE bty_service_submission SET trade_observed_at=? WHERE submission_no=?",
                LocalDateTime.now(ZoneOffset.UTC).minus(age), submissionNo);
    }

    void runRecoveryJob(ApplicationContext context) {
        outside();
        new BeautyStoreSaleRecoveryJob(context.getBean(StoreSaleCheckout.class))
                .run(new JobInvocation("RUN", TriggerType.MANUAL, null, Map.of()));
    }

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
            var read = context.getBean(ServiceSubmissionService.class).getSubmission("E", "S", "A",
                    result.submissionNo());
            assertThat(read.storeOrder()).isEqualTo(result.storeOrder());
            assertThat(read.tradeState()).isEqualTo(TradeState.AWAITING_PAYMENT);
            assertThat(sql.queryForObject("SELECT version FROM bty_service_submission WHERE action='STORE_SALE'",
                    Long.class)).isEqualTo(version);

            // 零售付清后按需刷新：前进到 PAID，记已收
            retail.computeIfPresent(result.submissionNo(),
                    (client, v) -> new View(v.storeOrderNo(), client, View.PAID, v.currency(), v.totalMinor(), 2000));
            assertThat(context.getBean(StoreSaleCheckout.class).refresh("E", "S", "SO1")).isEqualTo(TradeState.PAID);
            assertThat(count("SELECT COUNT(*) FROM bty_service_submission WHERE trade_state='PAID'"
                    + " AND trade_paid_minor=2000")).isOne();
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

    @Test
    void overlapWithActiveStoreSaleRejected() {
        business().run(context -> {
            var root = open(context, 2, "OPEN");
            loseResponse = true;
            var pending = submit(context, root, "SALE", root.taskNos().getFirst());
            assertThat(pending.tradeState()).isEqualTo(TradeState.UNKNOWN);
            loseResponse = false;
            // 任务还没绑定，但送审行结果不明、仍占着它：同一任务再送审（任何方式）都拒绝
            assertThatThrownBy(() -> submit(context, root, "OTHER", root.taskNos().getFirst()))
                    .isInstanceOf(BizException.class)
                    .extracting(failure -> ((BizException) failure).errorCode()).isEqualTo(ErrorCode.CONFLICT);
            assertThatThrownBy(() -> context.getBean(ServiceSubmissionService.class).submitForWorkOrder("E", "S", "A",
                    root.workOrderNo(), selection(root, root.taskNos().getFirst()), "LEGACY"))
                    .isInstanceOf(BizException.class);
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
        business().run(context -> {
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

            // 重复投递：幂等
            long version = sql.queryForObject("SELECT version FROM bty_appointment WHERE appointment_no=?", Long.class,
                    appointment.appointmentNo());
            refundedInFull(context, order, 1000);
            assertThat(sql.queryForObject("SELECT version FROM bty_appointment WHERE appointment_no=?", Long.class,
                    appointment.appointmentNo())).isEqualTo(version);
        });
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
            assertThat(count("SELECT COUNT(*) FROM bty_service_submission WHERE trade_paid_minor=1000")).isOne();
        });
    }
}
