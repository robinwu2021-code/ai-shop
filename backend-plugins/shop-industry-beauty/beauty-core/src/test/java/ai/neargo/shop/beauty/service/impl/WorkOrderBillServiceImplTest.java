package ai.neargo.shop.beauty.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import ai.neargo.shop.beauty.dto.CurrencyBillVO;
import ai.neargo.shop.beauty.dto.SourceBillVO;
import ai.neargo.shop.beauty.dto.SubmissionTaskVO;
import ai.neargo.shop.beauty.dto.UnusedLineVO;
import ai.neargo.shop.beauty.entity.BtyServiceSubmission;
import ai.neargo.shop.beauty.entity.BtyServiceSubmission.TradeState;
import ai.neargo.shop.beauty.entity.BtyServiceTask;
import ai.neargo.shop.beauty.entity.BtySourceAllocationGuard;
import ai.neargo.shop.beauty.entity.BtyTradeBinding;
import ai.neargo.shop.beauty.mapper.BeautyMappers;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.trade.IndustryStoreOrderPort;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.PlatformTransactionManager;

import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.time.Clock;
import java.util.List;

/** 账单读零售门店订单与按币别汇总的语义；取数与分页见 {@code StoreSaleBillIT}。 */
class WorkOrderBillServiceImplTest {
    private final IndustryStoreOrderPort retail = mock(IndustryStoreOrderPort.class);
    private final BeautyMappers.ServiceSubmissionMapper submissionWrites =
            mock(BeautyMappers.ServiceSubmissionMapper.class);
    private final BeautyMappers.TradeBindingMapper bindingWrites = mock(BeautyMappers.TradeBindingMapper.class);
    private final BeautyMappers.SourceAllocationGuardMapper guardWrites =
            mock(BeautyMappers.SourceAllocationGuardMapper.class);

    @SuppressWarnings("unchecked")
    private static ObjectProvider<IndustryStoreOrderPort> provider(IndustryStoreOrderPort port) {
        ObjectProvider<IndustryStoreOrderPort> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(port);
        return provider;
    }

    private WorkOrderBillServiceImpl storeSaleBill() {
        return storeSaleBill(provider(retail));
    }

    private WorkOrderBillServiceImpl storeSaleBill(ObjectProvider<IndustryStoreOrderPort> provider) {
        return new WorkOrderBillServiceImpl(
                new AppointmentPersistence(null, null, null, null, JsonMapper.builder().build(), null, null),
                null, null, null, null, submissionWrites, bindingWrites,
                mock(PlatformTransactionManager.class), Clock.systemUTC(), provider, guardWrites, null, null);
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

    /** AC8：只调零售 get；送审行、绑定、仲裁一概不碰（GET 不写库）。 */
    @Test
    void storeSaleSourceReadsRetailWithoutWriting() throws Exception {
        when(retail.get("E", "S", "SO1")).thenReturn(
                new IndustryStoreOrderPort.View("SO1", "BTSU1", IndustryStoreOrderPort.View.PAID, "TWD", 2000, 2000));
        var bill = storeSaleBill();
        var row = sale(BtyServiceSubmission.Action.STORE_SALE, "SO1", TradeState.AWAITING_PAYMENT);
        var view = bill.storeSaleSource("E", "S", manifest(row,
                List.of(binding("T1", "BTSL1"), binding("T2", "BTSL1")), List.of(guard("BTSL1", 2, 2))), row);

        verify(retail).get("E", "S", "SO1");
        verifyNoMoreInteractions(retail);
        verifyNoInteractions(submissionWrites, bindingWrites, guardWrites);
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
    }

    /** 部分退款：订单仍是已付清，已退与净收要跟着变，待收不变 */
    @Test
    void partialRefundReducesNetReceived() throws Exception {
        when(retail.get("E", "S", "SO1")).thenReturn(new IndustryStoreOrderPort.View(
                "SO1", "BTSU1", IndustryStoreOrderPort.View.PAID, "TWD", 2000, 2000, 700, 300L));
        var bill = storeSaleBill();
        var row = sale(BtyServiceSubmission.Action.STORE_SALE, "SO1", TradeState.PAID);
        var source = bill.storeSaleSource("E", "S", manifest(row, List.of(binding("T1", "BTSL1")), List.of()), row);
        assertThat(source.complete()).isTrue();
        assertThat(List.of(source.paidMinor(), source.receivedMinor(), source.refundedMinor(),
                source.netReceivedMinor(), source.outstandingMinor())).containsExactly(2000L, 2000L, 700L, 1300L, 0L);
        assertThat(source.discountMinor()).isEqualTo(300L);
        var total = totals(bill, List.of(source)).getFirst();
        assertThat(List.of(total.refundedMinor(), total.netReceivedMinor())).containsExactly(700L, 1300L);
    }

    @Test
    void storeSaleUnpaidBlocksComplete() throws Exception {
        when(retail.get("E", "S", "SO1")).thenReturn(new IndustryStoreOrderPort.View(
                "SO1", "BTSU1", IndustryStoreOrderPort.View.AWAITING_PAYMENT, "TWD", 2000, 500));
        var bill = storeSaleBill();
        var row = sale(BtyServiceSubmission.Action.STORE_SALE, "SO1", TradeState.AWAITING_PAYMENT);
        var unpaid = bill.storeSaleSource("E", "S", manifest(row, List.of(binding("T1", "BTSL1")), List.of()), row);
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
        var pending = bill.storeSaleSource("E", "S", manifest(placing, List.of(), List.of()), placing);
        assertThat(pending.complete()).isFalse();
        assertThat(pending.blockingReasons()).containsExactly("SOURCE_UNPAID");
        assertThat(pending.dueMinor()).isNull();
        assertThat(pending.tradeState()).isEqualTo(TradeState.PLACING);

        // 零售读不到：暂不可用，金额未知不当作零
        when(retail.get("E", "S", "SO1")).thenThrow(BizException.of(ErrorCode.NOT_FOUND));
        var missing = bill.storeSaleSource("E", "S", manifest(row, List.of(), List.of()), row);
        assertThat(missing.blockingReasons()).containsExactly("SOURCE_UNAVAILABLE");
        assertThat(missing.dueMinor()).isNull();
        assertThat(missing.currency()).isNull();
        // 同币别里有读不到金额的零售来源：该币别不完整、各项为空
        var unknown = totals(bill, List.of(unpaid, source("TWD", null, null))).getFirst();
        assertThat(unknown.complete()).isFalse();
        assertThat(unknown.netReceivedMinor()).isNull();
        verifyNoInteractions(submissionWrites, bindingWrites, guardWrites);
    }

    private static SourceBillVO source(String currency, Long due, Long paid) {
        return new SourceBillVO("BTSU2", "SO2", "SO2", currency, due, paid, paid == null ? null : 0L, paid,
                paid == null ? null : due - paid, "WHOLE_SOURCE", List.of(), paid != null, List.of(), "STORE_SALE",
                "RETAIL_STORE_ORDER", SourceBillVO.KIND_STORE_SALE, "SO2", null, paid, TradeState.PAID, List.of());
    }

    @Test
    void currencyAggregationKeepsSeparateSubtotals() throws Exception {
        var totals = totals(storeSaleBill(), List.of(source("CNY", 101L, 101L), source("USD", 205L, 5L),
                source("CNY", 200L, 0L)));
        assertThat(totals).extracting(CurrencyBillVO::currency).containsExactly("CNY", "USD");
        assertThat(totals).extracting(CurrencyBillVO::dueMinor).containsExactly(301L, 205L);
        assertThat(totals).extracting(CurrencyBillVO::netReceivedMinor).containsExactly(101L, 5L);
        assertThat(totals).extracting(CurrencyBillVO::outstandingMinor).containsExactly(200L, 200L);
        assertThat(totals).allSatisfy(total -> {
            assertThat(total.complete()).isTrue();
            assertThat(total.financialVerification()).isEqualTo("RETAIL_STORE_ORDER");
        });
    }

    /** 合计溢出不给数，也不报完整。 */
    @Test
    void aggregateOverflowNeverReportsACompleteTotal() throws Exception {
        var total = totals(storeSaleBill(), List.of(source("TWD", Long.MAX_VALUE, 1L), source("TWD", 1L, 1L)))
                .getFirst();
        assertThat(total.complete()).isFalse();
        assertThat(total.dueMinor()).isNull();
        assertThat(total.netReceivedMinor()).isNull();
    }

    /** 本服务没装零售门店订单：来源照列，金额未知。 */
    @Test
    void missingRetailPortLeavesUnknownMoney() {
        ObjectProvider<IndustryStoreOrderPort> absent = provider(null);
        var bill = storeSaleBill(absent);
        var row = sale(BtyServiceSubmission.Action.STORE_SALE, "SO1", TradeState.PAID);
        var view = bill.storeSaleSource("E", "S", manifest(row, List.of(binding("T1", "BTSL1")), List.of()), row);
        assertThat(view.blockingReasons()).containsExactly("SOURCE_UNAVAILABLE");
        assertThat(view.dueMinor()).isNull();
        assertThat(view.tasks()).hasSize(1);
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
        var paid = bill.storeSaleSource("E", "S", bound, row);
        assertThat(paid.kind()).isEqualTo("STORE_SALE");
        assertThat(paid.complete()).isTrue();
        assertThat(paid.unusedLines()).extracting(UnusedLineVO::sourceLineNo).containsExactly("BTAP2", "BTAP3");
        assertThat(paid.unusedLines()).extracting(UnusedLineVO::qty)
                .usingElementComparator(BigDecimal::compareTo)
                .containsExactly(BigDecimal.ONE, BigDecimal.valueOf(2));

        when(retail.get("E", "S", "SO1")).thenReturn(new IndustryStoreOrderPort.View(
                "SO1", "BTSU1", IndustryStoreOrderPort.View.AWAITING_PAYMENT, "TWD", 5000, 0));
        assertThat(bill.storeSaleSource("E", "S", bound, row).unusedLines()).isEmpty();
        verifyNoInteractions(submissionWrites, bindingWrites, guardWrites);
    }
}
