package ai.neargo.shop.trade.port;

import ai.neargo.shop.job.RecoveryBatch.Tally;
import ai.neargo.shop.trade.dto.AfterSaleVO;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.order.mapper.OrderItemMapper;
import ai.neargo.shop.trade.order.mapper.StoreOrderMapper;
import ai.neargo.shop.trade.service.AfterSaleService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 整团 / 整期退款：一张退不动不影响其余，每张只退一次，没退成的要报给调用方。 */
@DisplayName("整团与整期退款的计数")
class RefundAllTallyTest {
    private final StoreOrderMapper orders = mock(StoreOrderMapper.class);
    private final AfterSaleService afterSales = mock(AfterSaleService.class);

    @BeforeEach
    void threeOrdersAndTheSecondCannotBeRefunded() {
        when(orders.selectList(any())).thenReturn(Stream.of("S1", "S2", "S3").map(no -> {
            OrdSubOrder s = new OrdSubOrder();
            s.setStoreOrderNo(no);
            return s;
        }).toList());
        when(afterSales.systemRefund(any(), any(), any())).thenReturn(Optional.of(mock(AfterSaleVO.class)));
        when(afterSales.systemRefund(eq("S2"), any(), any())).thenThrow(new IllegalStateException("退不动"));
    }

    @Test
    void groupReportsWhatCouldNotBeRefunded() {
        assertThat(new GroupOrderPortImpl(orders, afterSales).refundAll("G1", "未成团")).isEqualTo(new Tally(2, 0, 1));
        verifyEachOnce();
    }

    @Test
    void periodReportsWhatCouldNotBeRefunded() {
        assertThat(new PeriodOrderPortImpl(orders, mock(OrderItemMapper.class), afterSales).refundAll("P1", "取消"))
                .isEqualTo(new Tally(2, 0, 1));
        verifyEachOnce();
    }

    private void verifyEachOnce() {
        for (String no : List.of("S1", "S2", "S3")) verify(afterSales, times(1)).systemRefund(eq(no), any(), any());
    }
}
