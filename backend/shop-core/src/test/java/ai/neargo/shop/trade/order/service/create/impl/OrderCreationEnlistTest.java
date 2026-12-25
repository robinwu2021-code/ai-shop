package ai.neargo.shop.trade.order.service.create.impl;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.neargo.shop.spi.product.StockPort;
import ai.neargo.shop.trade.entity.OrdOrder;
import ai.neargo.shop.trade.order.entity.OrdCreateIntent;
import ai.neargo.shop.trade.order.mapper.CreateIntentMapper;
import ai.neargo.shop.trade.order.mapper.PaymentMapper;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/** 下单意图登记进订单事务后，事务怎么结束都要收尾一次：有付款单就完成，没有就还库存。 */
class OrderCreationEnlistTest {

    private final CreateIntentMapper intents = mock(CreateIntentMapper.class);
    private final PaymentMapper payments = mock(PaymentMapper.class);
    private final StockPort stock = mock(StockPort.class);
    private final DataSourceTransactionManager manager = new DataSourceTransactionManager(
            new DriverManagerDataSource("jdbc:h2:mem:order-enlist;DB_CLOSE_DELAY=-1", "sa", ""));
    private final TransactionTemplate order = new TransactionTemplate(manager);
    private final OrderCreationRecoveryServiceImpl recovery = new OrderCreationRecoveryServiceImpl(intents, payments,
            stock, new ObjectMapper(), manager, "PLATFORM");

    @BeforeAll
    static void tables() {
        var assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "order-enlist-test");
        TableInfoHelper.initTableInfo(assistant, OrdCreateIntent.class);
        TableInfoHelper.initTableInfo(assistant, OrdOrder.class);
    }

    @BeforeEach
    void preparedIntent() {
        var intent = new OrdCreateIntent();
        intent.setPayNo("P1");
        intent.setCreationKind("LEGACY");
        intent.setStatus(OrdCreateIntent.PREPARED);
        intent.setStockAuthority("PLATFORM");
        intent.setStockNeedsJson("[]");
        intent.setNextAttemptAt(Long.MAX_VALUE);
        when(intents.lock("P1")).thenReturn(intent);
    }

    @Test
    @DisplayName("回滚：没有付款单，立即还库存")
    void rollbackReleasesStock() {
        assertThatThrownBy(() -> order.executeWithoutResult(status -> {
            recovery.enlist("P1");
            verify(payments, never()).selectOne(any());
            throw new IllegalStateException("rollback");
        })).hasMessage("rollback");
        verify(stock).release(eq("P1"), anyList());
    }

    @Test
    @DisplayName("提交：查到付款单，意图完成，不还库存")
    void commitFinishesTheIntent() {
        when(payments.selectOne(any())).thenReturn(new OrdOrder());
        order.executeWithoutResult(status -> recovery.enlist("P1"));
        verify(intents, times(1)).update(any(), any());
        verify(stock, never()).release(any(), anyList());
    }

    @Test
    @DisplayName("收尾失败：下单结果不变，留给补偿任务")
    void failureStaysInside() {
        doThrow(new IllegalStateException("stock down")).when(stock).release(any(), anyList());
        assertThatCode(() -> order.executeWithoutResult(status -> {
            recovery.enlist("P1");
            status.setRollbackOnly();
        })).doesNotThrowAnyException();
        verify(intents, times(2)).update(any(), any());
    }

    @Test
    @DisplayName("没有事务：拒绝，不登记")
    void requiresATransaction() {
        assertThatThrownBy(() -> recovery.enlist("P1")).isInstanceOf(IllegalStateException.class);
        verify(intents, never()).lock(any());
    }
}
