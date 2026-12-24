package ai.neargo.shop.paybridge;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.neargo.shop.spi.pay.CollectionRefundPort;
import ai.neargo.shop.trade.mapper.OfflinePaymentMapper;
import ai.neargo.shop.trade.service.StoreOrderSettlementService;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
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
}
