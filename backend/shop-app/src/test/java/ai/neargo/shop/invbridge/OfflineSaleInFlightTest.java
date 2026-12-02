package ai.neargo.shop.invbridge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.idempotency.RequestIdempotencyPort;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * TDD-库存过账并发与线下销售防重 AC2：首次还在执行时的重复回 REQUEST_IN_PROGRESS（端上退避重试），
 * 不和同键不同内容的 CONFLICT（端上进冲突页）混成一个码。
 */
class OfflineSaleInFlightTest {

    @Test
    @SuppressWarnings("unchecked")
    void duplicate_while_first_is_in_flight_is_request_in_progress() {
        var port = mock(RequestIdempotencyPort.class);
        when(port.execute(eq("K1"), eq(OfflineSaleService.SELL_ENDPOINT), eq("U1"), anyString(), eq(String.class),
                any(java.util.function.Supplier.class)))
                .thenThrow(new RequestIdempotencyPort.ConcurrentRequestException());
        var service = new OfflineSaleService(null, null, null, null, null, null, null, null, null, port);

        var e = assertThrows(BizException.class, () -> service.sell("E1", "S1",
                List.of(new OfflineSaleService.SaleLine("K", 1)), null, "U1", "K1"));
        assertEquals(ErrorCode.REQUEST_IN_PROGRESS, e.errorCode());
        assertEquals(10410, ErrorCode.REQUEST_IN_PROGRESS.code());
    }
}
