package ai.neargo.shop.invoicebridge;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.neargo.shop.common.BizDetailedException;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.event.SysOutbox;
import ai.neargo.shop.spi.invoice.InvoicePort;
import ai.neargo.shop.spi.trade.OrderEvents;
import ai.neargo.shop.trade.entity.OrdOrder;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.mapper.TradeMappers.OrderMapper;
import ai.neargo.shop.trade.mapper.TradeMappers.SubOrderMapper;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/** 付款成功 → 自动开票：每张已付子单各开各的，「开不了」跳过，其他失败交回 outbox 重试（TDD-发票模块 §2.5）。 */
class InvoiceAutoIssueConsumerTest {

    final InvoicePort invoices = mock(InvoicePort.class);
    final SubOrderMapper subs = mock(SubOrderMapper.class);
    final JsonMapper json = JsonMapper.builder().build();
    final OrderMapper orders = mock(OrderMapper.class);
    final InvoiceAutoIssueConsumer consumer = new InvoiceAutoIssueConsumer(invoices, subs, orders, json);

    @Test
    void everyPaidSubOrderIsOfferedAndUnissuableOnesAreSkipped() {
        when(subs.selectList(any())).thenReturn(List.of(sub("SUB1", OrdSubOrder.WAIT_FULFILL),
                sub("SUB2", OrdSubOrder.CANCELLED), sub("SUB3", OrdSubOrder.COMPLETED)));
        when(invoices.issueIfAutomatic(any(), eq("SUB_ORDER"), eq("SUB1")))
                .thenThrow(BizException.of(ErrorCode.INVOICE_SOURCE_NOT_READY));
        when(invoices.issueIfAutomatic(any(), eq("SUB_ORDER"), eq("SUB3"))).thenReturn(Optional.empty());
        consumer.consume(event("SO1"));
        verify(invoices).issueIfAutomatic(new InvoicePort.Scope("MAIN", "E1", "S1", "SYSTEM"), "SUB_ORDER", "SUB3");
        verify(invoices, never()).issueIfAutomatic(any(), any(), eq("SUB2"));
    }

    @Test
    void retryableFailuresGoBackToTheOutbox() {
        when(subs.selectList(any())).thenReturn(List.of(sub("SUB1", OrdSubOrder.COMPLETED)));
        var exhausted = BizException.of(ErrorCode.INVOICE_NUMBER_EXHAUSTED);
        when(invoices.issueIfAutomatic(any(), any(), any())).thenThrow(exhausted);
        assertSame(exhausted, assertThrows(BizException.class, () -> consumer.consume(event("SO1"))));
    }

    /** CR-06：门店零售单直接 issue()，主体不具开立资格的拒绝要跳过，不能进 outbox 重试，也不能挡住后面的子单。 */
    @Test
    void notEligibleStoreSaleIsSkippedAndDoesNotBlockTheNextSubOrder() {
        var paid = new OrdOrder();
        paid.setInvoiceTiming(InvoicePort.StoreSettings.ON_PAID);
        when(orders.selectOne(any())).thenReturn(paid);
        var storeSale = sub("SUB1", OrdSubOrder.COMPLETED);
        storeSale.setAdmissionKind("STORE_SALE");
        storeSale.setPayGroupNo("SO1");
        when(subs.selectList(any())).thenReturn(List.of(storeSale, sub("SUB2", OrdSubOrder.COMPLETED)));
        when(invoices.rememberedBuyer(any(), any(), any())).thenReturn(Optional.empty());
        when(invoices.issue(any(), eq("SUB_ORDER"), eq("SUB1"), any())).thenThrow(new BizDetailedException(
                ErrorCode.BAD_REQUEST, Map.of("reason", "INVOICE_NOT_ELIGIBLE", "detail", "EXEMPT")));
        when(invoices.issueIfAutomatic(any(), eq("SUB_ORDER"), eq("SUB2"))).thenReturn(Optional.empty());
        consumer.consume(event("SO1"));
        verify(invoices).issueIfAutomatic(any(), eq("SUB_ORDER"), eq("SUB2"));
    }

    /** 别的 10400（不是资格拒绝）不认作跳过。 */
    @Test
    void otherBadRequestsAreNotTreatedAsNotEligible() {
        assertFalse(InvoiceAutoIssueConsumer.skipped(BizException.of(ErrorCode.BAD_REQUEST)));
        assertFalse(InvoiceAutoIssueConsumer.skipped(
                new BizDetailedException(ErrorCode.BAD_REQUEST, Map.of("reason", "OTHER"))));
        assertTrue(InvoiceAutoIssueConsumer.skipped(
                new BizDetailedException(ErrorCode.BAD_REQUEST, Map.of("reason", "INVOICE_NOT_ELIGIBLE"))));
    }

    /** 一张子单要重试，同单其他子单照样开；全部试过后再把第一个失败交回 outbox。 */
    @Test
    void aRetryableFailureDoesNotStopTheOtherSubOrders() {
        when(subs.selectList(any())).thenReturn(List.of(sub("SUB1", OrdSubOrder.COMPLETED),
                sub("SUB2", OrdSubOrder.COMPLETED)));
        var exhausted = BizException.of(ErrorCode.INVOICE_NUMBER_EXHAUSTED);
        when(invoices.issueIfAutomatic(any(), eq("SUB_ORDER"), eq("SUB1"))).thenThrow(exhausted);
        when(invoices.issueIfAutomatic(any(), eq("SUB_ORDER"), eq("SUB2"))).thenReturn(Optional.empty());
        assertSame(exhausted, assertThrows(BizException.class, () -> consumer.consume(event("SO1"))));
        verify(invoices).issueIfAutomatic(any(), eq("SUB_ORDER"), eq("SUB2"));
    }

    /** X47：餐饮在门店下的先付单与结帐单同一做法，看门店的开票时机，不看主体的「自动开立」开关 */
    @Test
    void foodOrderPaidUpFrontInTheStoreFollowsTheStoreTiming() {
        when(subs.selectList(any())).thenReturn(List.of(prepaid("SUB1", "FOOD", "STORE", "NORMAL")));
        when(invoices.storeSettings(any())).thenReturn(
                new InvoicePort.StoreSettings(null, InvoicePort.StoreSettings.MANUAL));
        consumer.consume(event("SUB1"));
        verify(invoices, never()).issue(any(), any(), any(), any());

        when(invoices.storeSettings(any())).thenReturn(
                new InvoicePort.StoreSettings(null, InvoicePort.StoreSettings.ON_PAID));
        when(invoices.rememberedBuyer(any(), any(), any())).thenReturn(Optional.empty());
        when(invoices.issue(any(), any(), any(), any())).thenReturn(
                new InvoicePort.InvoiceReceipt("INV1", null, null, null, null, null, false, null, 0));
        consumer.consume(event("SUB1"));
        verify(invoices).issue(any(), eq("SUB_ORDER"), eq("SUB1"), any());
        verify(invoices, never()).issueIfAutomatic(any(), any(), any());
    }

    /** 美业、顾客线上下的、后付的点菜单都不改：付合并支付单时照旧看主体开关，门店当面收清的照旧不自动开 */
    @Test
    void otherIndustryOrdersKeepTheEntitySwitch() {
        for (var order : List.of(prepaid("SUB1", "BEAUTY", "STORE", "NORMAL"),
                prepaid("SUB2", "FOOD", "ONLINE", "NORMAL"), prepaid("SUB3", "FOOD", "STORE", "DINE_BATCH"))) {
            when(subs.selectList(any())).thenReturn(List.of(order));
            when(invoices.issueIfAutomatic(any(), any(), any())).thenReturn(Optional.empty());
            consumer.consume(event(order.getStoreOrderNo()));
            verify(invoices, never()).issueIfAutomatic(any(), any(), eq(order.getStoreOrderNo()));
            consumer.consume(event("PAY1"));
            verify(invoices).issueIfAutomatic(any(), eq("SUB_ORDER"), eq(order.getStoreOrderNo()));
        }
        verify(invoices, never()).issue(any(), any(), any(), any());
    }

    /** 事件框架调的是 deliver，它也要停掉外层事务，否则发票提交后补发的打印事件发不出去 */
    @Test
    void deliveryIsNotRunInsideTheFrameworksTransaction() throws Exception {
        for (var type : List.of(InvoiceAutoIssueConsumer.class, InvoiceRefundAdjustConsumer.class)) {
            assertSame(Propagation.NOT_SUPPORTED, type.getMethod("deliver", SysOutbox.class)
                    .getAnnotation(Transactional.class).propagation());
        }
    }

    private static OrdSubOrder prepaid(String no, String caller, String channel, String kind) {
        var s = sub(no, OrdSubOrder.WAIT_FULFILL);
        s.setPayGroupNo("PAY1");
        s.setCaller(caller);
        s.setOrderChannel(channel);
        s.setOrderKind(kind);
        return s;
    }

    private SysOutbox event(String orderNo) {
        var e = new SysOutbox();
        e.setEventType("ORDER_PAID");
        e.setAggregateId(orderNo);
        e.setPayload(json.writeValueAsString(new OrderEvents.OrderPaid(orderNo, "U1", 1_000, "CASH")));
        return e;
    }

    private static OrdSubOrder sub(String no, String status) {
        var s = new OrdSubOrder();
        s.setStoreOrderNo(no);
        s.setStatus(status);
        s.setTenantNo("MAIN");
        s.setEntityNo("E1");
        s.setStoreNo("S1");
        return s;
    }
}
