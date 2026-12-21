package ai.neargo.shop.beauty.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.inOrder;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;

import ai.neargo.shop.beauty.dto.CurrencyBillVO;
import ai.neargo.shop.beauty.dto.SourceBillVO;
import ai.neargo.shop.beauty.dto.SubmissionTaskVO;
import ai.neargo.shop.beauty.dto.UnusedLineVO;
import ai.neargo.shop.beauty.entity.BtyServiceSubmission;
import ai.neargo.shop.beauty.entity.BtyServiceSubmission.TradeState;
import ai.neargo.shop.beauty.entity.BtyServiceTask;
import ai.neargo.shop.beauty.entity.BtySourceAllocationGuard;
import ai.neargo.shop.beauty.entity.BtySourceObservation;
import ai.neargo.shop.beauty.entity.BtyTradeBinding;
import ai.neargo.shop.beauty.mapper.BeautyMappers;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.trade.IndustryStoreOrderPort;
import ai.neargo.shop.spi.trade.ManualServiceAdmissionPort;
import ai.neargo.shop.idem.IdempotencyScope;
import ai.neargo.shop.spi.trade.CheckoutPort;
import ai.neargo.shop.spi.trade.ManualServiceAdmissionPort.CustomerParty;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.time.Clock;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/** Pure DTO currency semantics; current real common owners provide CNY only. */
class WorkOrderBillServiceImplTest {
    /**
     * DTO-semantic evidence only: actual common owners currently produce CNY, never invented USD
     * owner facts.
     */
    @Test
    void currencyAggregationKeepsSeparateSubtotalsAndUnknownNull() throws Exception {
        Object bill =
                Arrays.stream(WorkOrderBillServiceImpl.class.getConstructors())
                        .filter(c -> c.getParameterCount() == 11)
                        .findFirst()
                        .orElseThrow()
                        .newInstance(
                                null,
                                null,
                                null,
                                null,
                                null,
                                null,
                                null,
                                null,
                                null,
                                null,
                                Clock.systemUTC());
        var aggregate = bill.getClass().getDeclaredMethod("currencies", List.class, boolean.class);
        aggregate.setAccessible(true);
        var json = JsonMapper.builder().build();
        Object cnyManual = source("CNY", true, "MANUAL_OFFLINE", 101L);
        Object usdManual = source("USD", true, "MANUAL_OFFLINE", 205L);
        var totals =
                json.readTree(
                        json.writeValueAsString(
                                aggregate.invoke(bill, List.of(cnyManual, usdManual), true)));
        assertThat(totals.size()).isEqualTo(2);
        assertThat(totals.get(0).path("currency").asText()).isEqualTo("CNY");
        assertThat(totals.get(0).path("manualDeclaredMinor").asLong()).isEqualTo(101);
        assertThat(totals.get(1).path("currency").asText()).isEqualTo("USD");
        assertThat(totals.get(1).path("manualDeclaredMinor").asLong()).isEqualTo(205);
        assertThat(totals.get(0).path("receivedMinor").isNull()).isTrue();
        // 订单领域 E4：柜台收款退了钱，币别汇总带已退，收款数不变
        var refunded =
                json.readTree(
                        json.writeValueAsString(
                                aggregate.invoke(
                                        bill,
                                        List.of(
                                                cnyManual,
                                                source("CNY", true, "MANUAL_OFFLINE", 200L, 200L)),
                                        true)));
        assertThat(refunded.get(0).path("complete").asBoolean(false)).isTrue();
        assertThat(refunded.get(0).path("manualDeclaredMinor").asLong()).isEqualTo(301);
        assertThat(refunded.get(0).path("manualRefundedMinor").asLong()).isEqualTo(200);
        var unknown =
                json.readTree(
                        json.writeValueAsString(
                                aggregate.invoke(
                                        bill,
                                        List.of(
                                                cnyManual,
                                                source("CNY", false, "MANUAL_OFFLINE", null)),
                                        true)));
        assertThat(unknown.get(0).path("complete").asBoolean(true)).isFalse();
        assertThat(unknown.get(0).path("manualDeclaredMinor").isNull()).isTrue();
        assertThat(unknown.get(0).path("receivedMinor").isNull()).isTrue();
    }

    /**
     * Only unavailable providers are used: this proves reader selection, never positive owner
     * readiness.
     */
    @Test
    @SuppressWarnings("unchecked")
    void manualIntentSelectsManualReaderAlongsideUnchangedHistoricalV2() throws Exception {
        var json = JsonMapper.builder().build();
        var db =
                new AppointmentPersistence(
                        null, null, null, null, json, null);
        var observations = mock(ServiceSourceObservation.class);
        ObjectProvider<CheckoutPort> financial = mock(ObjectProvider.class);
        var bill =
                new WorkOrderBillServiceImpl(
                        db,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        financial,
                        observations,
                        null,
                        Clock.systemUTC());
        var old = intent(2);
        var manual = intent(3);
        String oldBytes = old.getFrozenCommand();
        for (var rows : List.of(List.of(old, manual), List.of(manual, old))) {
            var view = reader(bill, rows);
            assertThat(view.admissionKind()).isEqualTo("MANUAL_OFFLINE");
            assertThat(view.financialVerification()).isEqualTo("NOT_APPLICABLE_MANUAL");
            assertThat(view.complete()).isFalse();
            assertThat(view.manualDeclaredMinor()).isNull();
            assertThat(old.getFrozenCommand()).isEqualTo(oldBytes);
        }
        verifyNoInteractions(financial);
        assertThat(reader(bill, List.of(old)).admissionKind()).isEqualTo("LEGACY_FUNDED");
        verify(financial).getIfAvailable();
    }

    private BtyServiceSubmission intent(int version) {
        var row = new BtyServiceSubmission();
        row.setEntityNo("E");
        row.setStoreNo("S");
        String key = "a".repeat(64);
        String namespace =
                version == 2
                        ? "legacy-namespace"
                        : IdempotencyScope.requestHash(
                                "BEAUTY_MANUAL_SUBMISSION_V1",
                                "MAIN",
                                "E",
                                "S",
                                "MERCHANT",
                                "MCH",
                                "A",
                                "BAPI-056",
                                key);
        row.setRequestKeyHash(namespace);
        var command =
                new ServiceSubmissionServiceImpl.Command(
                        version,
                        "MERCHANT",
                        "MCH",
                        "A",
                        "BAPI-056",
                        namespace,
                        key,
                        "D",
                        1,
                        "scope-hash",
                        "USER",
                        "U",
                        "U",
                        null,
                        null,
                        1,
                        0,
                        "OP",
                        "P",
                        version == 2 ? "EXISTING" : "MANUAL_EXISTING",
                        null,
                        null,
                        null,
                        Map.of(),
                        null,
                        "SO",
                        1L,
                        "b".repeat(64),
                        List.of(),
                        List.of(),
                        version == 3 ? "MANUAL_OFFLINE" : null,
                        version == 3 ? new CustomerParty("USER", "U", null, 1L) : null,
                        version == 3 ? "CONSUMER_SESSION" : null);
        row.setFrozenCommand(JsonMapper.builder().build().writeValueAsString(command));
        assertThat(ServiceSubmissionServiceImpl.validCommand(command, row)).isTrue();
        return row;
    }

    private SourceBillVO reader(WorkOrderBillServiceImpl bill, List<BtyServiceSubmission> rows)
            throws Exception {
        var type = WorkOrderBillServiceImpl.Manifest.class;
        var manifest =
                new WorkOrderBillServiceImpl.Manifest(
                        new ServiceSubmissionQuery.Root(null, null, null, null, List.of()),
                        rows,
                        List.of(),
                        List.of(),
                        "semantic-only");
        var method =
                WorkOrderBillServiceImpl.class.getDeclaredMethod(
                        "source", String.class, String.class, String.class, type, List.class);
        method.setAccessible(true);
        Object read = method.invoke(bill, "E", "S", "A", manifest, rows);
        var view = read.getClass().getDeclaredMethod("view");
        view.setAccessible(true);
        return (SourceBillVO) view.invoke(read);
    }

    private Object source(String currency, boolean complete, String kind, Long declared) {
        return source(currency, complete, kind, declared, null);
    }

    private Object source(
            String currency, boolean complete, String kind, Long declared, Long refunded) {
        return new SourceBillVO(
                "operation",
                "order",
                "source",
                currency,
                null,
                null,
                refunded,
                null,
                null,
                "WHOLE_SOURCE",
                List.of(),
                List.of(),
                null,
                complete,
                List.of(),
                kind,
                "NOT_APPLICABLE_MANUAL",
                null,
                declared);
    }
    /** Call order only; the native source tests prove the durable pending/suspension distinction. */
    @Test
    @SuppressWarnings("unchecked")
    void billReadRequestsRefreshBeforeOwnerRead() throws Exception {
        var mapper = JsonMapper.builder().build();
        var db = new AppointmentPersistence(null, null, null, null, mapper, null);
        var observations = mock(ServiceSourceObservation.class);
        ObjectProvider<CheckoutPort> checkout = mock(ObjectProvider.class);
        ObjectProvider<ManualServiceAdmissionPort> manual = mock(ObjectProvider.class);
        var canonical = new ServiceSourceObservation.ManualCanonical("E", "S",
                new CustomerParty("USER", "U", null, null), "OP", "ORDER", "SOURCE");
        var known = new BtySourceObservation(); known.setAdmissionKind("MANUAL_OFFLINE");
        when(observations.manualKnown(eq("E"), eq("S"), any(), any())).thenReturn(canonical);
        when(observations.manualHistory(canonical)).thenReturn(known);
        var bill = new WorkOrderBillServiceImpl(db, null, null, null, null, null, null, checkout,
                observations, null, Clock.systemUTC(), manual);
        assertThat(reader(bill, List.of(intent(3))).complete()).isFalse();
        var order = inOrder(observations, manual);
        order.verify(observations).manualKnown(eq("E"), eq("S"), any(), any());
        order.verify(observations).manualHistory(canonical);
        order.verify(observations).invalidateManual(canonical, "A");
        order.verify(manual).getIfAvailable();
        verifyNoInteractions(checkout);
    }


    // ------------------------------------------------------------------ 零售门店订单来源（S6）

    private final IndustryStoreOrderPort retail = mock(IndustryStoreOrderPort.class);
    private final BeautyMappers.ServiceSubmissionMapper submissionWrites =
            mock(BeautyMappers.ServiceSubmissionMapper.class);
    private final BeautyMappers.TradeBindingMapper bindingWrites = mock(BeautyMappers.TradeBindingMapper.class);
    private final BeautyMappers.SourceAllocationGuardMapper guardWrites =
            mock(BeautyMappers.SourceAllocationGuardMapper.class);
    private final ServiceSourceObservation observationWrites = mock(ServiceSourceObservation.class);

    @SuppressWarnings("unchecked")
    private WorkOrderBillServiceImpl storeSaleBill() {
        ObjectProvider<IndustryStoreOrderPort> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(retail);
        ObjectProvider<CheckoutPort> funded = mock(ObjectProvider.class);
        ObjectProvider<ManualServiceAdmissionPort> manual = mock(ObjectProvider.class);
        return new WorkOrderBillServiceImpl(
                new AppointmentPersistence(null, null, null, null, JsonMapper.builder().build(), null),
                null, null, null, null, submissionWrites, bindingWrites, funded, observationWrites, null,
                Clock.systemUTC(), manual, provider, guardWrites, null);
    }

    private static BtyServiceSubmission sale(String action, String storeOrderNo, String tradeState) {
        var row = new BtyServiceSubmission();
        row.setEntityNo("E");
        row.setStoreNo("S");
        row.setSubmissionNo("BTSU1");
        row.setAction(action);
        row.setStoreOrderNo(storeOrderNo);
        row.setTradeState(tradeState);
        return row;
    }

    private static BtyServiceTask task(String taskNo) {
        var task = new BtyServiceTask();
        task.setTaskNo(taskNo);
        task.setSkuNo("SKU");
        task.setQty(BigDecimal.ONE);
        task.setUom("COUNT");
        task.setVersion(1L);
        task.setBindingRevision(1L);
        return task;
    }

    private static BtyTradeBinding binding(String taskNo, String line) {
        var binding = new BtyTradeBinding();
        binding.setSubmissionNo("BTSU1");
        binding.setTaskNo(taskNo);
        binding.setBindingRevision(1L);
        binding.setSourceKind(BtyTradeBinding.SOURCE_STORE_ORDER);
        binding.setSourceNo("SO1");
        binding.setSourceLineRef(line);
        binding.setAdmissionKind(BtyTradeBinding.ADMISSION_STORE_SALE);
        binding.setQty(BigDecimal.ONE);
        return binding;
    }

    private static BtySourceAllocationGuard guard(String line, int sourceQty, int allocatedQty) {
        var guard = new BtySourceAllocationGuard();
        guard.setSourceKind(BtyTradeBinding.SOURCE_STORE_ORDER);
        guard.setSourceNo("SO1");
        guard.setSourceLineRef(line);
        guard.setAdmissionKind(BtyTradeBinding.ADMISSION_STORE_SALE);
        guard.setSourceQty(BigDecimal.valueOf(sourceQty));
        guard.setAllocatedQty(BigDecimal.valueOf(allocatedQty));
        return guard;
    }

    private static WorkOrderBillServiceImpl.Manifest manifest(
            BtyServiceSubmission row, List<BtyTradeBinding> bindings, List<BtySourceAllocationGuard> guards) {
        return new WorkOrderBillServiceImpl.Manifest(
                new ServiceSubmissionQuery.Root(null, null, null, null, List.of(task("T1"), task("T2"))),
                List.of(row), bindings, guards, "semantic-only");
    }

    @SuppressWarnings("unchecked")
    private static List<CurrencyBillVO> totals(WorkOrderBillServiceImpl bill, List<SourceBillVO> sources)
            throws Exception {
        var aggregate = WorkOrderBillServiceImpl.class.getDeclaredMethod("currencies", List.class, boolean.class);
        aggregate.setAccessible(true);
        return (List<CurrencyBillVO>) aggregate.invoke(bill, sources, true);
    }

    /** AC8：只调零售 get；送审行、绑定、仲裁、观察表一概不碰（GET 不写库）。 */
    @Test
    void storeSaleSourceReadsRetailWithoutWriting() throws Exception {
        when(retail.get("E", "S", "SO1")).thenReturn(
                new IndustryStoreOrderPort.View("SO1", "BTSU1", IndustryStoreOrderPort.View.PAID, "TWD", 2000, 2000));
        var bill = storeSaleBill();
        var row = sale(BtyServiceSubmission.Action.STORE_SALE, "SO1", TradeState.AWAITING_PAYMENT);
        var view = bill.storeSaleSource("E", "S", manifest(row,
                List.of(binding("T1", "BTSL1"), binding("T2", "BTSL1")), List.of(guard("BTSL1", 2, 2))), row).view();

        verify(retail).get("E", "S", "SO1");
        verifyNoMoreInteractions(retail);
        verifyNoInteractions(submissionWrites, bindingWrites, guardWrites, observationWrites);
        assertThat(view.kind()).isEqualTo("STORE_SALE");
        assertThat(view.admissionKind()).isEqualTo("STORE_SALE");
        assertThat(view.storeOrderNo()).isEqualTo("SO1");
        assertThat(view.status()).isEqualTo("PAID");
        assertThat(view.tradeState()).isEqualTo(TradeState.AWAITING_PAYMENT);
        assertThat(view.dueMinor()).isEqualTo(2000);
        assertThat(view.paidMinor()).isEqualTo(2000);
        assertThat(view.netReceivedMinor()).isEqualTo(2000);
        assertThat(view.outstandingMinor()).isZero();
        assertThat(view.complete()).isTrue();
        assertThat(view.blockingReasons()).isEmpty();
        assertThat(view.unusedLines()).isEmpty();
        assertThat(view.tasks()).extracting(SubmissionTaskVO::sourceState)
                .containsExactly("BOUND_OBSERVED", "BOUND_OBSERVED");
        // 新字段只在零售来源上输出；旧来源序列化不变
        var json = JsonMapper.builder().build();
        assertThat(json.readTree(json.writeValueAsString(view)).path("kind").asText()).isEqualTo("STORE_SALE");
        var legacy = json.readTree(json.writeValueAsString(source("CNY", true, "MANUAL_OFFLINE", 1L)));
        assertThat(legacy.has("kind")).isFalse();
        assertThat(legacy.has("unusedLines")).isFalse();
        assertThat(legacy.has("storeOrderNo")).isFalse();
    }

    @Test
    void storeSaleUnpaidBlocksComplete() throws Exception {
        when(retail.get("E", "S", "SO1")).thenReturn(new IndustryStoreOrderPort.View(
                "SO1", "BTSU1", IndustryStoreOrderPort.View.AWAITING_PAYMENT, "TWD", 2000, 500));
        var bill = storeSaleBill();
        var row = sale(BtyServiceSubmission.Action.STORE_SALE, "SO1", TradeState.AWAITING_PAYMENT);
        var unpaid = bill.storeSaleSource("E", "S", manifest(row, List.of(binding("T1", "BTSL1")), List.of()), row)
                .view();
        assertThat(unpaid.complete()).isFalse();
        assertThat(unpaid.blockingReasons()).containsExactly("SOURCE_UNPAID");
        assertThat(unpaid.outstandingMinor()).isEqualTo(1500);
        // 读到了订单就知道应收与待收：币别汇总不为空，但账单不完整由来源决定
        var total = totals(bill, List.of(unpaid)).getFirst();
        assertThat(total.complete()).isTrue();
        assertThat(total.dueMinor()).isEqualTo(2000);
        assertThat(total.netReceivedMinor()).isEqualTo(500);
        assertThat(total.outstandingMinor()).isEqualTo(1500);

        // 还在建单：没有订单号，不调零售，金额未知
        var placing = sale(BtyServiceSubmission.Action.STORE_SALE, null, TradeState.PLACING);
        var pending = bill.storeSaleSource("E", "S", manifest(placing, List.of(), List.of()), placing).view();
        assertThat(pending.complete()).isFalse();
        assertThat(pending.blockingReasons()).containsExactly("SOURCE_UNPAID");
        assertThat(pending.dueMinor()).isNull();
        assertThat(pending.tradeState()).isEqualTo(TradeState.PLACING);

        // 零售读不到：暂不可用，金额未知不当作零
        when(retail.get("E", "S", "SO1")).thenThrow(BizException.of(ErrorCode.NOT_FOUND));
        var missing = bill.storeSaleSource("E", "S", manifest(row, List.of(), List.of()), row).view();
        assertThat(missing.blockingReasons()).containsExactly("SOURCE_UNAVAILABLE");
        assertThat(missing.dueMinor()).isNull();
        assertThat(missing.currency()).isNull();
        // 同币别里有读不到金额的零售来源：该币别不完整、各项为空
        var unread = new SourceBillVO(missing.checkoutOperationNo(), "SO1", "SO1", "TWD", null, null, null, null,
                null, "WHOLE_SOURCE", List.of(), List.of(), null, false, List.of("SOURCE_UNAVAILABLE"),
                "STORE_SALE", "RETAIL_STORE_ORDER", null, null, "STORE_SALE", "SO1", null, null,
                TradeState.AWAITING_PAYMENT, List.of());
        var unknown = totals(bill, List.of(unpaid, unread)).getFirst();
        assertThat(unknown.complete()).isFalse();
        assertThat(unknown.netReceivedMinor()).isNull();
        verifyNoInteractions(submissionWrites, bindingWrites, guardWrites, observationWrites);
    }

    @Test
    void mixedLegacyAndStoreSaleSources() throws Exception {
        when(retail.get("E", "S", "SO1")).thenReturn(
                new IndustryStoreOrderPort.View("SO1", "BTSU1", IndustryStoreOrderPort.View.PAID, "TWD", 1000, 1000));
        var bill = storeSaleBill();
        var row = sale(BtyServiceSubmission.Action.STORE_SALE, "SO1", TradeState.PAID);
        var storeSale = bill.storeSaleSource("E", "S", manifest(row, List.of(binding("T2", "BTSL1")), List.of()), row)
                .view();
        var funded = new SourceBillVO("OP", "ORD", "SUB", "TWD", 300L, 300L, 0L, 300L, 0L, "WHOLE_SOURCE",
                List.of(), List.of(), null, true, List.of());
        var manual = (SourceBillVO) source("TWD", true, "MANUAL_OFFLINE", 700L);

        var withFunded = totals(bill, List.of(funded, storeSale)).getFirst();
        assertThat(withFunded.complete()).isTrue();
        assertThat(withFunded.dueMinor()).isEqualTo(1300);
        assertThat(withFunded.netReceivedMinor()).isEqualTo(1300);
        assertThat(withFunded.financialVerification()).isEqualTo("VERIFIED_PAYMENT");

        // 人工声明单列：净实收只算零售门店订单
        var withManual = totals(bill, List.of(manual, storeSale)).getFirst();
        assertThat(withManual.manualDeclaredMinor()).isEqualTo(700);
        assertThat(withManual.netReceivedMinor()).isEqualTo(1000);
        assertThat(withManual.financialVerification()).isEqualTo("NOT_APPLICABLE_MANUAL");

        var onlyStoreSale = totals(bill, List.of(storeSale)).getFirst();
        assertThat(onlyStoreSale.financialVerification()).isEqualTo("RETAIL_STORE_ORDER");
        assertThat(onlyStoreSale.manualDeclaredMinor()).isNull();
    }

    /** AC17：预约单已付、有的行没绑到任务（到店没做）→ 已付未用；未付不列。 */
    @Test
    void unusedAppointmentPrepayLineShown() {
        var bill = storeSaleBill();
        var row = sale(BtyServiceSubmission.Action.APPOINTMENT_PREPAY, "SO1", TradeState.PAID);
        var guards = List.of(guard("BTAP2", 1, 0), guard("BTAP1", 1, 1), guard("BTAP3", 3, 1));
        var bound = manifest(row, List.of(binding("T1", "BTAP1"), binding("T2", "BTAP3")), guards);
        when(retail.get("E", "S", "SO1")).thenReturn(
                new IndustryStoreOrderPort.View("SO1", "BTSU1", IndustryStoreOrderPort.View.PAID, "TWD", 5000, 5000));
        var paid = bill.storeSaleSource("E", "S", bound, row).view();
        assertThat(paid.kind()).isEqualTo("STORE_SALE");
        assertThat(paid.complete()).isTrue();
        assertThat(paid.unusedLines()).extracting(UnusedLineVO::sourceLineNo).containsExactly("BTAP2", "BTAP3");
        assertThat(paid.unusedLines()).extracting(UnusedLineVO::qty)
                .usingElementComparator(BigDecimal::compareTo)
                .containsExactly(BigDecimal.ONE, BigDecimal.valueOf(2));

        when(retail.get("E", "S", "SO1")).thenReturn(new IndustryStoreOrderPort.View(
                "SO1", "BTSU1", IndustryStoreOrderPort.View.AWAITING_PAYMENT, "TWD", 5000, 0));
        assertThat(bill.storeSaleSource("E", "S", bound, row).view().unusedLines()).isEmpty();
        verifyNoInteractions(submissionWrites, bindingWrites, guardWrites, observationWrites);
    }
}
