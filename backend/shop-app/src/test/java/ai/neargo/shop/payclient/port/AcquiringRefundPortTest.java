package ai.neargo.shop.payclient.port;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.pay.PaymentPort;
import ai.neargo.shop.spi.pay.PaymentPort.InternalRefundCmd;
import ai.neargo.shop.spi.pay.PaymentPort.RefundHandle;
import ai.neargo.shop.spi.settle.OrdinaryRefundPort;
import ai.neargo.shop.spi.settle.RefundDispatchResult.DispatchStatus;
import ai.neargo.shop.spi.settle.RefundRequest;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class AcquiringRefundPortTest {

    private final PaymentPort payments = mock(PaymentPort.class);
    private final AcquiringRefundPort port = new AcquiringRefundPort(payments,
            List.of("MALL_ORDER", "PAY_GROUP"));

    private static OrdinaryRefundPort.Execution execution(String requestedBy) {
        var refund = new RefundRequest("RX1", "AS1", "S1", "PAY-ORIG", 5000, "TWD", "broken", requestedBy);
        return new OrdinaryRefundPort.Execution("O1", "U1", "PO1", refund);
    }

    @Test
    void industryOrderIsRefundedUnderItsOwnBizType() {
        when(payments.requestRefund(any())).thenAnswer(call -> {
            InternalRefundCmd cmd = call.getArgument(0);
            if (!"PAY_GROUP".equals(cmd.bizType())) throw BizException.of(ErrorCode.PAY_ORDER_NOT_FOUND);
            return new RefundHandle("PR9", "SUCCEEDED", null);
        });
        assertThat(port.request(execution("OP1")).outcome().paymentNo()).isEqualTo("PR9");
    }

    @Test
    void requestSendsPayOrderNoAndExecutionNoAndMapsStatuses() {
        when(payments.requestRefund(any())).thenReturn(new RefundHandle("PR1", "SUCCEEDED", null));
        var e = execution("OP1");

        var receipt = port.request(e);

        var cmd = ArgumentCaptor.forClass(InternalRefundCmd.class);
        verify(payments).requestRefund(cmd.capture());
        assertThat(cmd.getValue().bizType()).isEqualTo("MALL_ORDER");
        assertThat(cmd.getValue().payOrderNo()).isEqualTo("PO1");
        assertThat(cmd.getValue().outRefundNo()).isEqualTo("RX1");
        assertThat(cmd.getValue().bizRefundNo()).isEqualTo("AS1");
        assertThat(cmd.getValue().amountMinor()).isEqualTo(5000);
        assertThat(cmd.getValue().operatorNo()).isEqualTo("OP1");
        assertThat(receipt.execution()).isEqualTo(e);
        assertThat(receipt.outcome().executionNo()).isEqualTo("RX1");
        assertThat(receipt.outcome().paymentNo()).isEqualTo("PR1");
        assertThat(receipt.outcome().status()).isEqualTo(DispatchStatus.SUCCEEDED);

        for (var s : new String[] {"REQUESTED", "APPROVED", "DISPATCHED", "OFFLINE_PENDING_PROOF"}) {
            when(payments.requestRefund(any())).thenReturn(new RefundHandle("PR1", s, null));
            assertThat(port.request(e).outcome().status()).as(s).isEqualTo(DispatchStatus.ACCEPTED);
            assertThat(port.request(e).outcome().retryable()).as(s).isTrue();
        }
        for (var s : new String[] {"FAILED", "REJECTED"}) {
            when(payments.requestRefund(any())).thenReturn(new RefundHandle("PR1", s, "X"));
            assertThat(port.request(e).outcome().status()).as(s).isEqualTo(DispatchStatus.FAILED);
            assertThat(port.request(e).outcome().retryable()).as(s).isFalse();
        }
    }

    @Test
    void missingOperatorFallsBackToSystem() {
        when(payments.requestRefund(any())).thenReturn(new RefundHandle("PR1", "REQUESTED", null));
        port.request(execution(null));
        var cmd = ArgumentCaptor.forClass(InternalRefundCmd.class);
        verify(payments).requestRefund(cmd.capture());
        assertThat(cmd.getValue().operatorNo()).isEqualTo("system");
    }

    @Test
    void queryReplaysSameBody() {
        when(payments.requestRefund(any())).thenReturn(new RefundHandle("PR1", "SUCCEEDED", null));
        var e = execution("OP1");
        port.request(e);
        port.query(e);
        var cmd = ArgumentCaptor.forClass(InternalRefundCmd.class);
        verify(payments, times(2)).requestRefund(cmd.capture());
        // 调用来源（traceId、时间）按次生成，不属于幂等键
        assertThat(cmd.getAllValues().get(1)).usingRecursiveComparison().ignoringFields("source")
                .isEqualTo(cmd.getAllValues().get(0));
    }

    @Test
    void payRejectionBecomesTerminalFailureWithItsCode() {
        when(payments.requestRefund(any())).thenThrow(BizException.of(ErrorCode.PAY_REFUND_EXCEEDS));
        var outcome = port.request(execution("OP1")).outcome();
        assertThat(outcome.status()).isEqualTo(DispatchStatus.FAILED);
        assertThat(outcome.errorCode()).isEqualTo("PAY_REFUND_EXCEEDS");
        assertThat(outcome.retryable()).isFalse();
    }
}
