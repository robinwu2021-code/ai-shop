package ai.neargo.shop.paybridge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.neargo.job.api.JobStatus;
import ai.neargo.shop.spi.pay.CollectionRefundPort;
import ai.neargo.shop.trade.mapper.OfflinePaymentMapper;
import ai.neargo.shop.trade.service.StoreOrderSettlementService;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** 晚到款自动退回：记进流水的退回时间存 UTC，与机器时区无关（TDD-汇总切日不随时区变 §2.6） */
class LateCollectionReturnJobTest {

    private static final Instant AT = Instant.parse("2026-12-04T07:00:00Z");

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void theReturnIsStampedInUtc(boolean timed) {
        var payments = mock(OfflinePaymentMapper.class);
        when(payments.lateCollections(anyInt())).thenReturn(List.of(Map.of("store_no", "S1", "store_order_no", "SO1",
                "pay_order_no", "PO1", "amount_minor", 1000L, "record_no", "R1", "failed_returns", 0)));
        var refunds = mock(CollectionRefundPort.class);
        when(refunds.refund(any(), any(), any(), anyLong(), any(), any())).thenReturn(
                new CollectionRefundPort.Result("RF1", "SUCCEEDED", timed ? AT.toEpochMilli() : null));
        var settlements = mock(StoreOrderSettlementService.class);

        new LateCollectionReturnJob(payments, settlements, refunds, Clock.fixed(AT, ZoneOffset.ofHours(8))).run(null);

        verify(settlements).recordCollectionRefund("PO1", "RF1", 1000, LocalDateTime.of(2026, 12, 4, 7, 0), null);
    }

    /** 一笔不可达、一笔明确失败、一笔处理中、一笔退成：互不影响，结果文字逐类计数 */
    @Test
    void oneFailureDoesNotStopTheOthers() {
        var payments = mock(OfflinePaymentMapper.class);
        when(payments.lateCollections(anyInt())).thenReturn(List.of(late("PO1"), late("PO2"), late("PO3"), late("PO4")));
        var refunds = mock(CollectionRefundPort.class);
        when(refunds.refund(any(), any(), eq("PO1"), anyLong(), any(), any())).thenThrow(new IllegalStateException("不可达"));
        when(refunds.refund(any(), any(), eq("PO2"), anyLong(), any(), any()))
                .thenReturn(new CollectionRefundPort.Result("RF2", "FAILED", null));
        when(refunds.refund(any(), any(), eq("PO3"), anyLong(), any(), any()))
                .thenReturn(new CollectionRefundPort.Result("RF3", "PROCESSING", null));
        when(refunds.refund(any(), any(), eq("PO4"), anyLong(), any(), any()))
                .thenReturn(new CollectionRefundPort.Result("RF4", "SUCCEEDED", AT.toEpochMilli()));
        var settlements = mock(StoreOrderSettlementService.class);
        var job = new LateCollectionReturnJob(payments, settlements, refunds, Clock.fixed(AT, ZoneOffset.UTC));

        var result = job.run(null);

        assertThat(result.status()).isEqualTo(JobStatus.FAILED);
        assertThat(result.detail()).isEqualTo("晚到收款 4 笔：已退回 1、处理中 1、失败 2");
        assertThat(result.error()).isEqualTo("near-pay 不可达或退款失败，下一轮会再试；明确失败满 "
                + OfflinePaymentMapper.LATE_AUTO_RETURN_LIMIT + " 次的转异常收款待办");
        verify(settlements).recordCollectionRefund(eq("PO4"), eq("RF4"), anyLong(), any(), any());
        verify(payments).recordFailedReturn(eq("R-PO2"), eq(0), any(), any(), any(), any());
    }

    @Test
    void nothingLateIsOk() {
        var result = new LateCollectionReturnJob(mock(OfflinePaymentMapper.class), mock(StoreOrderSettlementService.class),
                mock(CollectionRefundPort.class), Clock.fixed(AT, ZoneOffset.UTC)).run(null);
        assertThat(result.status()).isEqualTo(JobStatus.SUCCESS);
        assertThat(result.detail()).isEqualTo("晚到收款 0 笔：已退回 0、处理中 0、失败 0");
    }

    private static Map<String, Object> late(String payOrderNo) {
        return Map.of("store_no", "S1", "pay_order_no", payOrderNo, "amount_minor", 1000L,
                "record_no", "R-" + payOrderNo, "failed_returns", 0);
    }
}
