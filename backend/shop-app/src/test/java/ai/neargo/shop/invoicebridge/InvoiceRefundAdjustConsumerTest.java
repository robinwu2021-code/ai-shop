package ai.neargo.shop.invoicebridge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.event.SysOutbox;
import ai.neargo.shop.spi.invoice.InvoicePort;
import ai.neargo.shop.spi.invoice.InvoicePort.RefundAdjustment;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** T-10 消费者：开关、事件到发票域的入参、哪些失败跳过、哪些交 outbox 重试（详细设计 §9） */
class InvoiceRefundAdjustConsumerTest {

    private final InvoicePort port = mock(InvoicePort.class);
    private final InvoiceRefundAdjustConsumer consumer =
            new InvoiceRefundAdjustConsumer(port, true, JsonMapper.builder().build());

    private static SysOutbox event(String aggregate, boolean full) {
        var e = new SysOutbox();
        e.setEventType("SUB_ORDER_REFUNDED");
        e.setAggregateId(aggregate);
        e.setPayload("{\"subOrderNo\":\"SO1\",\"orderNo\":\"O1\",\"entityNo\":\"E1\",\"storeNo\":\"S1\","
                + "\"payOrderNo\":\"PYO1\",\"refundNo\":\"RF1\",\"refundMinor\":300,\"refundedMinorTotal\":"
                + (full ? 1000 : 300) + ",\"full\":" + full + ",\"kind\":\"REFUND\"}");
        return e;
    }

    @Test
    void offByDefaultAndWithoutTheInvoiceModule() {
        assertThat(new InvoiceRefundAdjustConsumer(port, false, JsonMapper.builder().build())
                .supports("SUB_ORDER_REFUNDED")).isFalse();
        assertThat(new InvoiceRefundAdjustConsumer((InvoicePort) null, true, JsonMapper.builder().build())
                .supports("SUB_ORDER_REFUNDED")).isFalse();
        assertThat(consumer.supports("SUB_ORDER_REFUNDED")).isTrue();
        assertThat(consumer.supports("ORDER_PAID")).isFalse();
        assertThat(consumer.handlerId()).isEqualTo("invoice-refund-adjust");
    }

    @Test
    void handsTheRefundToTheInvoiceDomainWithTheStoreScope() {
        when(port.adjustForRefund(any(), anyString(), anyString(), anyString(), anyLong(), anyLong(), anyBoolean()))
                .thenReturn(new RefundAdjustment(RefundAdjustment.ALLOWANCE, "IV1", "AL1"));
        consumer.consume(event("SO1", true));
        verify(port).adjustForRefund(new InvoicePort.Scope("MAIN", "E1", "S1", "SYSTEM"), "SUB_ORDER", "SO1", "RF1",
                300, 1000, true);
        assertThatThrownBy(() -> consumer.consume(event("SO2", false))).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void businessRejectionsAreSkippedForManualHandlingOthersAreRetried() {
        for (ErrorCode code : new ErrorCode[] {ErrorCode.INVOICE_ALLOWANCE_EXCEEDED, ErrorCode.INVOICE_STATE_INVALID,
                ErrorCode.INVOICE_VOID_PERIOD_CLOSED, ErrorCode.INVOICE_REGIME_NOT_ENABLED}) {
            doThrow(new BizException(code)).when(port)
                    .adjustForRefund(any(), anyString(), anyString(), anyString(), anyLong(), anyLong(), anyBoolean());
            consumer.consume(event("SO1", false));
        }
        doThrow(new BizException(ErrorCode.INVOICE_KEY_UNAVAILABLE)).when(port)
                .adjustForRefund(any(), anyString(), anyString(), anyString(), anyLong(), anyLong(), anyBoolean());
        assertThatThrownBy(() -> consumer.consume(event("SO1", false))).isInstanceOf(BizException.class);
        doThrow(new IllegalStateException("db down")).when(port)
                .adjustForRefund(any(), anyString(), anyString(), anyString(), anyLong(), anyLong(), anyBoolean());
        assertThatThrownBy(() -> consumer.consume(event("SO1", false))).isInstanceOf(IllegalStateException.class);
    }
}
