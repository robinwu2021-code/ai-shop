package ai.neargo.shop.paybridge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import ai.neargo.job.api.JobStatus;
import ai.neargo.shop.spi.settle.SettlePort;
import ai.neargo.shop.spi.trade.OrderRepairPort;
import ai.neargo.shop.trade.entity.OrdOrder;
import ai.neargo.shop.trade.mapper.TradeMappers;
import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import java.util.List;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;

/** 已付款但订单还是待支付的兜底：一笔补不动不影响其余，结果文字与失败原因固定 */
class RemoteOrderPaidReconcileJobTest {

    private final TradeMappers.OrderMapper orders = mock(TradeMappers.OrderMapper.class);
    private final SettlePort settle = mock(SettlePort.class);
    private final OrderRepairPort repair = mock(OrderRepairPort.class);
    private final RemoteOrderPaidReconcileJob job = new RemoteOrderPaidReconcileJob(orders, settle, repair);

    @BeforeAll
    static void tableInfo() {
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""), OrdOrder.class);
    }

    @Test
    void oneFailureDoesNotStopTheOthers() {
        when(orders.selectList(any())).thenReturn(List.of(order("P1"), order("P2"), order("P3"), order("P4"), order("P5")));
        when(settle.successPayment("P1")).thenThrow(new IllegalStateException("near-pay 不可达"));
        when(settle.successPayment("P2")).thenReturn(null);
        when(settle.successPayment("P3")).thenReturn(receipt("P3", "CLOSED"));
        when(settle.successPayment("P4")).thenReturn(receipt("P4", "SUCCESS"));
        doThrow(new IllegalStateException("订单已取消")).when(repair).markPaid("P4", "WX", "T-P4");
        when(settle.successPayment("P5")).thenReturn(receipt("P5", "SUCCESS"));

        var result = job.run(null);

        assertThat(result.status()).isEqualTo(JobStatus.FAILED);
        assertThat(result.detail()).isEqualTo("扫描待支付 5 笔（回看 0 小时），补成已支付 1 笔，失败 2 笔");
        assertThat(result.error()).isEqualTo("补不动的要人工看：多半是订单已取消而钱已收到");
        verify(repair).markPaid("P4", "WX", "T-P4");
        verify(repair).markPaid("P5", "WX", "T-P5");
        verifyNoMoreInteractions(repair);
    }

    @ParameterizedTest
    @ValueSource(strings = {"P1", "P3"})
    void theFirstOrTheLastMayFail(String failing) {
        when(orders.selectList(any())).thenReturn(List.of(order("P1"), order("P2"), order("P3")));
        when(settle.successPayment(any())).thenAnswer(call -> receipt(call.getArgument(0), "SUCCESS"));
        doThrow(new IllegalStateException("订单已取消")).when(repair).markPaid(failing, "WX", "T-" + failing);
        var log = new ListAppender<ILoggingEvent>();
        var logger = (Logger) LoggerFactory.getLogger(RemoteOrderPaidReconcileJob.class);
        log.start();
        logger.addAppender(log);
        try {
            assertThat(job.run(null).detail()).isEqualTo("扫描待支付 3 笔（回看 0 小时），补成已支付 2 笔，失败 1 笔");
        } finally {
            logger.detachAppender(log);
        }
        verify(repair, times(3)).markPaid(any(), any(), any());
        assertThat(log.list).singleElement().satisfies(e -> {
            assertThat(e.getLevel()).isEqualTo(Level.WARN);
            assertThat(e.getFormattedMessage()).isEqualTo("[" + job.name() + "] " + failing + " 补单失败：订单已取消");
        });
    }

    @Test
    void anErrorGoesOutAndStopsTheRound() {
        when(orders.selectList(any())).thenReturn(List.of(order("P1"), order("P2")));
        when(settle.successPayment("P1")).thenThrow(new NoClassDefFoundError("进程要停了"));
        assertThatThrownBy(() -> job.run(null)).isInstanceOf(NoClassDefFoundError.class);
        verify(settle, times(0)).successPayment("P2");
    }

    @Test
    void nothingWaitingIsOk() {
        when(orders.selectList(any())).thenReturn(List.of());
        var result = job.run(null);
        assertThat(result.status()).isEqualTo(JobStatus.SUCCESS);
        assertThat(result.detail()).isEqualTo("扫描待支付 0 笔（回看 0 小时），补成已支付 0 笔，失败 0 笔");
    }

    private static OrdOrder order(String payGroupNo) {
        var row = new OrdOrder();
        row.setPayGroupNo(payGroupNo);
        return row;
    }

    private static SettlePort.PaymentReceipt receipt(String no, String status) {
        return new SettlePort.PaymentReceipt("PAY-" + no, no, "U1", "WX", "T-" + no, 100, "TWD", status, null, null);
    }
}
