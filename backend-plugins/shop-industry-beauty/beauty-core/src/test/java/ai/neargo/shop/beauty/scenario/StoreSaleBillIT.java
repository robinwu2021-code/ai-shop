package ai.neargo.shop.beauty.scenario;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.beauty.dto.SourceBillVO;
import ai.neargo.shop.beauty.dto.SubmitServicesReq;
import ai.neargo.shop.beauty.dto.UnusedLineVO;
import ai.neargo.shop.beauty.dto.WorkOrderVO;
import ai.neargo.shop.beauty.entity.BtyServiceSubmission.TradeState;
import ai.neargo.shop.beauty.service.ServiceSubmissionService;
import ai.neargo.shop.beauty.service.WorkOrderBillService;
import ai.neargo.shop.beauty.service.WorkOrderService;
import ai.neargo.shop.common.BizException;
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

import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 工单账单与追踪读零售门店订单（TDD-美业结账改走零售门店订单 S6：AC8、AC17）。零售是受控的假端口，
 * 与 {@code StoreSaleCheckoutIT} 同一幂等语义；账单只调它的 {@code get}，库里一行不写。
 */
class StoreSaleBillIT extends SourceFixture {
    final Map<String, View> retail = new ConcurrentHashMap<>();
    final AtomicInteger numbers = new AtomicInteger();
    final AtomicInteger reads = new AtomicInteger();

    @Override
    ApplicationContextRunner business() {
        return super.business()
                .withBean(IndustryStoreOrderPort.class, this::storeOrders)
                .withBean(ServiceProductFactsPort.class, () -> (entity, store, sku) ->
                        new ServiceProductFactsPort.Fact(entity, store, sku, "G", 1000, 17, 7L, 0L))
                .withBean(MerchantQueryPort.class, () -> (MerchantQueryPort) Proxy.newProxyInstance(
                        MerchantQueryPort.class.getClassLoader(), new Class<?>[] {MerchantQueryPort.class},
                        (proxy, method, args) -> "E".equals(args[0]) ? "TW" : null))
                .withBean(MarketPort.class, () -> (MarketPort) Proxy.newProxyInstance(
                        MarketPort.class.getClassLoader(), new Class<?>[] {MarketPort.class},
                        (proxy, method, args) -> Optional.of(
                                        new MarketPort.MarketBrief("TW", "台灣", "TWD", 0, "Asia/Taipei", 1, true))
                                .filter(m -> m.market().equals(args[0]))));
    }

    IndustryStoreOrderPort storeOrders() {
        return new IndustryStoreOrderPort() {
            @Override
            public View create(CreateCommand command) {
                outside();
                long total = command.lines().stream().mapToLong(Line::amountMinor).sum();
                return retail.computeIfAbsent(command.clientOrderNo(), client -> new View(
                        "SO" + numbers.incrementAndGet(), client, View.AWAITING_PAYMENT, command.currency(), total, 0));
            }

            @Override
            public View get(String entityNo, String storeNo, String storeOrderNo) {
                outside();
                reads.incrementAndGet();
                return retail.values().stream().filter(v -> v.storeOrderNo().equals(storeOrderNo)).findFirst()
                        .orElseThrow(() -> BizException.of(ErrorCode.NOT_FOUND));
            }

            @Override
            public View cancel(String entityNo, String storeNo, String operatorNo, String storeOrderNo, String reason) {
                throw new AssertionError("bill never cancels");
            }
        };
    }

    /** 每次按工单与任务的当前版本送审（前一次送审绑定后版本已变）。 */
    String sale(ApplicationContext context, WorkOrderVO root, String key, String... taskNos) {
        var current = context.getBean(WorkOrderService.class).getWorkOrder("E", "S", "A", root.workOrderNo());
        var request = new SubmitServicesReq(current.workOrder().revision(), current.workOrder().scopeRevision(),
                Arrays.stream(taskNos).map(task -> current.tasks().stream().filter(t -> t.taskNo().equals(task))
                        .findFirst().map(t -> new SubmitServicesReq.TaskSelection(task, t.taskRevision(),
                                t.bindingRevision())).orElseThrow()).toList(),
                List.of(),
                new SubmitServicesReq.SourceSelection(SubmitServicesReq.SourceSelection.STORE_SALE, null, null, null,
                        Map.of(), null, null, null, null, null, List.of(),
                        new CounterCustomerRef("USER", "M1", null, null)));
        return context.getBean(ServiceSubmissionService.class)
                .submitForWorkOrder("E", "S", "A", root.workOrderNo(), request, key).storeOrder().storeOrderNo();
    }

    void pay(String storeOrderNo) {
        retail.replaceAll((client, v) -> v.storeOrderNo().equals(storeOrderNo)
                ? new View(v.storeOrderNo(), client, View.PAID, v.currency(), v.totalMinor(), v.totalMinor()) : v);
    }

    /** 账单会碰到的本地表：每行的版本与更新时刻、各表行数。GET 前后必须逐字相同。 */
    List<Map<String, Object>> local() {
        return sql.queryForList("""
                SELECT 'submission' t, submission_no k, version v, updated_at u, trade_state s FROM bty_service_submission
                UNION ALL SELECT 'task', task_no, version, updated_at, CAST(binding_revision AS CHAR) FROM bty_service_task
                UNION ALL SELECT 'order', work_order_no, version, updated_at, status FROM bty_work_order
                UNION ALL SELECT 'binding', binding_no, version, updated_at, source_no FROM bty_trade_binding
                UNION ALL SELECT 'guard', guard_no, version, updated_at, CAST(allocated_qty AS CHAR)
                  FROM bty_source_allocation_guard
                UNION ALL SELECT 'observation', CAST(COUNT(*) AS CHAR), 0, NULL, NULL FROM bty_source_observation
                ORDER BY 1, 2
                """);
    }

    @Test
    void storeSaleSourceReadsRetailWithoutWriting() {
        business().run(context -> {
            var root = open(context, 2, "OPEN");
            String order = sale(context, root, "SALE", root.taskNos().toArray(String[]::new));
            var before = local();
            reads.set(0);

            var bill = context.getBean(WorkOrderBillService.class).getBill("E", "S", "A", root.workOrderNo());
            assertThat(bill.sources()).singleElement().satisfies(source -> {
                assertThat(source.kind()).isEqualTo("STORE_SALE");
                assertThat(source.storeOrderNo()).isEqualTo(order);
                assertThat(source.status()).isEqualTo(View.AWAITING_PAYMENT);
                assertThat(source.tradeState()).isEqualTo(TradeState.AWAITING_PAYMENT);
                assertThat(source.dueMinor()).isEqualTo(2000);
                assertThat(source.paidMinor()).isZero();
                assertThat(source.outstandingMinor()).isEqualTo(2000);
                assertThat(source.tasks()).hasSize(2).allSatisfy(t -> assertThat(t.sourceState())
                        .isEqualTo("BOUND_OBSERVED"));
                assertThat(source.complete()).isFalse();
                assertThat(source.blockingReasons()).containsExactly("SOURCE_UNPAID");
            });
            assertThat(bill.complete()).isFalse();
            assertThat(bill.blockingReasons()).contains("SOURCE_UNPAID").doesNotContain("UNBOUND_TASKS");
            // 读到了订单：币别汇总有应收与待收（未付不是未知）
            assertThat(bill.currencies()).singleElement().satisfies(total -> {
                assertThat(total.currency()).isEqualTo("TWD");
                assertThat(total.dueMinor()).isEqualTo(2000);
                assertThat(total.netReceivedMinor()).isZero();
                assertThat(total.outstandingMinor()).isEqualTo(2000);
            });

            pay(order);
            var paid = context.getBean(WorkOrderService.class).getBill("E", "S", "A", root.workOrderNo());
            assertThat(paid.complete()).isTrue();
            assertThat(paid.blockingReasons()).isEmpty();
            var source = paid.sources().getFirst();
            assertThat(source.status()).isEqualTo(View.PAID);
            // 送审行是观察值，账单不去刷新它
            assertThat(source.tradeState()).isEqualTo(TradeState.AWAITING_PAYMENT);
            assertThat(source.unusedLines()).isEmpty();
            assertThat(paid.currencies().getFirst().netReceivedMinor()).isEqualTo(2000);
            assertThat(paid.currencies().getFirst().outstandingMinor()).isZero();
            assertThat(paid.currencies().getFirst().financialVerification()).isEqualTo("RETAIL_STORE_ORDER");

            assertThat(reads).hasValue(2);
            assertThat(local()).isEqualTo(before);
        });
    }

    @Test
    void storeSaleUnpaidBlocksComplete() {
        business().run(context -> {
            var root = open(context, 2, "OPEN");
            String order = sale(context, root, "SALE", root.taskNos().getFirst());
            pay(order);
            // 另一个任务还没送审：已付也不完整
            var bill = context.getBean(WorkOrderBillService.class).getBill("E", "S", "A", root.workOrderNo());
            assertThat(bill.sources()).singleElement().extracting(SourceBillVO::complete).isEqualTo(true);
            assertThat(bill.blockingReasons()).contains("UNBOUND_TASKS").doesNotContain("SOURCE_UNPAID");
            assertThat(bill.complete()).isFalse();

            String second = sale(context, root, "SALE-2", root.taskNos().getLast());
            var unpaid = context.getBean(WorkOrderBillService.class).getBill("E", "S", "A", root.workOrderNo());
            assertThat(unpaid.sources()).hasSize(2);
            assertThat(unpaid.blockingReasons()).contains("SOURCE_UNPAID").doesNotContain("UNBOUND_TASKS");
            assertThat(unpaid.complete()).isFalse();
            assertThat(unpaid.currencies().getFirst().dueMinor()).isEqualTo(2000);
            assertThat(unpaid.currencies().getFirst().netReceivedMinor()).isEqualTo(1000);

            pay(second);
            var complete = context.getBean(WorkOrderBillService.class).getBill("E", "S", "A", root.workOrderNo());
            assertThat(complete.complete()).isTrue();
            assertThat(complete.currencies().getFirst().netReceivedMinor()).isEqualTo(2000);

            // 被拒、已取消的送审是历史，不进来源
            sql.update("UPDATE bty_service_submission SET trade_state='CANCELLED' WHERE store_order_no=?", second);
            var withHistory = context.getBean(WorkOrderBillService.class).getBill("E", "S", "A",
                    root.workOrderNo());
            assertThat(withHistory.sources()).singleElement().extracting(SourceBillVO::storeOrderNo)
                    .isEqualTo(order);
        });
    }

    @Test
    void mixedLegacyAndStoreSaleSources() {
        business().run(context -> {
            var root = open(context, 2, "OPEN");
            existingOwner("OP", 1);
            context.getBean(ServiceSubmissionService.class).submitForWorkOrder("E", "S", "A", root.workOrderNo(),
                    existing(root, root.taskNos().getFirst(), "OP"), "BIND");
            String order = sale(context, root, "SALE", root.taskNos().getLast());

            var bill = context.getBean(WorkOrderBillService.class).getBill("E", "S", "A", root.workOrderNo());
            assertThat(bill.sources()).hasSize(2);
            var legacy = bill.sources().stream().filter(s -> s.kind() == null).findFirst().orElseThrow();
            assertThat(legacy.admissionKind()).isEqualTo("LEGACY_FUNDED");
            assertThat(legacy.storeOrderNo()).isNull();
            assertThat(legacy.complete()).isTrue();
            assertThat(bill.blockingReasons()).containsExactly("SOURCE_INCOMPLETE", "SOURCE_UNPAID");

            pay(order);
            var paid = context.getBean(WorkOrderBillService.class).getBill("E", "S", "A", root.workOrderNo());
            assertThat(paid.complete()).isTrue();
            // 旧单 CNY、新单 TWD：分币别，各自完整
            assertThat(paid.currencies()).hasSize(2).allSatisfy(total -> assertThat(total.complete()).isTrue());
            assertThat(paid.currencies()).filteredOn(total -> "TWD".equals(total.currency())).singleElement()
                    .satisfies(total -> assertThat(total.netReceivedMinor()).isEqualTo(1000));
            assertThat(paid.currencies()).filteredOn(total -> "CNY".equals(total.currency())).singleElement()
                    .satisfies(total -> assertThat(total.financialVerification()).isEqualTo("VERIFIED_PAYMENT"));

            // 工单详情：两种绑定都是已结
            var detail = context.getBean(WorkOrderService.class).getWorkOrder("E", "S", "A", root.workOrderNo());
            assertThat(detail.tasks()).hasSize(2).allSatisfy(task -> assertThat(task.sourceState())
                    .isEqualTo("BOUND_OBSERVED"));
            // 追踪：按门店订单号找回工单，送审行带门店订单
            var trace = context.getBean(WorkOrderBillService.class).getTrace("E", "S", "A", order);
            assertThat(trace.workOrderNo()).isEqualTo(root.workOrderNo());
            assertThat(trace.submissions()).hasSize(2);
            assertThat(trace.submissions()).filteredOn(s -> "STORE_SALE".equals(s.action())).singleElement()
                    .satisfies(s -> assertThat(s.storeOrder().status()).isEqualTo(View.PAID));
            assertThat(trace.complete()).isTrue();
        });
    }

    @Test
    void unusedAppointmentPrepayLineShown() {
        business().run(context -> {
            var root = open(context, 1, "OPEN");
            String order = sale(context, root, "SALE", root.taskNos().getFirst());
            // 预约单的一行订了 2 次、到店只做了 1 次：仲裁行数量多于已绑（S11 到店绑定建的仲裁行即如此）
            sql.update("UPDATE bty_source_allocation_guard SET source_qty=2 WHERE source_no=?", order);
            sql.update("UPDATE bty_service_submission SET action='APPOINTMENT_PREPAY' WHERE store_order_no=?", order);
            var unpaid = context.getBean(WorkOrderBillService.class).getBill("E", "S", "A", root.workOrderNo());
            assertThat(unpaid.sources().getFirst().unusedLines()).isEmpty();

            pay(order);
            var bill = context.getBean(WorkOrderBillService.class).getBill("E", "S", "A", root.workOrderNo());
            var source = bill.sources().getFirst();
            assertThat(source.kind()).isEqualTo("STORE_SALE");
            assertThat(source.unusedLines()).singleElement().satisfies(line -> {
                assertThat(line.sourceLineNo()).startsWith("BTSL");
                assertThat(line.qty()).isEqualByComparingTo(BigDecimal.ONE);
            });
            assertThat(bill.complete()).isTrue();
            assertThat(source.unusedLines()).extracting(UnusedLineVO::sourceLineNo).hasSize(1);
        });
    }
}
