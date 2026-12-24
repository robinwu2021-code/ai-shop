package ai.neargo.shop.trade.order.printing;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.event.OutboxEventBus;
import ai.neargo.shop.spi.trade.OrderEvents.StoreOrderRefunded;
import ai.neargo.shop.store.mapper.PrintFactMappers.PrintFactMapper;
import ai.neargo.shop.trade.entity.OrdAfterSale;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.order.mapper.OrderItemMapper;
import ai.neargo.shop.trade.order.mapper.PaymentMapper;
import ai.neargo.shop.trade.order.mapper.StoreOrderMapper;
import ai.neargo.shop.trade.order.mapper.StoreRefundReceiptMapper;
import ai.neargo.shop.trade.order.printing.service.impl.BusinessPrintFactServiceImpl;
import java.time.Instant;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/**
 * 交易库单独成源时，退款小票事实认的是调用方开的交易库事务。
 *
 * <p>三个调用方（原路退款收尾、积分单收尾、门店退款事件）开的都是交易库事务，写的 {@code biz_print_fact} 也在交易库。
 * 以前三个方法没点名句柄，去找主库事务，找不到就报事务状态错，连带把调用方的退款收尾一起回滚。
 * 传空的入参：进得了方法体就会被业务校验挡下，进不去则是事务状态错。
 */
class BusinessPrintFactTradeTransactionTest {

    private static AnnotationConfigApplicationContext context;
    private static BusinessPrintFactService facts;

    @BeforeAll
    static void twoDatabases() {
        context = new AnnotationConfigApplicationContext(Databases.class);
        facts = context.getBean(BusinessPrintFactService.class);
    }

    @AfterAll
    static void close() {
        context.close();
    }

    @Test
    void anOriginalRouteRefundReceiptJoinsTheTradeTransaction() {
        joinsTradeOnly(() -> facts.recordRefund(new OrdAfterSale(), new OrdSubOrder(), null));
    }

    @Test
    void aPointsRefundReceiptJoinsTheTradeTransaction() {
        joinsTradeOnly(() -> facts.recordPointsRefund(new OrdAfterSale(), new OrdSubOrder(), null, null));
    }

    @Test
    void aStoreRefundReceiptJoinsTheTradeTransaction() {
        joinsTradeOnly(() -> facts.recordStoreRefund(new StoreOrderRefunded("SO1", null, null, "M1", "S1", "RF1",
                300, 300, true, null, "TWD", 300L, null), Instant.EPOCH));
    }

    private void joinsTradeOnly(ThrowingCallable write) {
        assertThatThrownBy(() -> inside(ModuleDataSources.TRADE_TX_MANAGER, write))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> inside("transactionManager", write))
                .isInstanceOf(IllegalTransactionStateException.class);
    }

    private void inside(String manager, ThrowingCallable write) {
        new TransactionTemplate(context.getBean(manager, PlatformTransactionManager.class))
                .executeWithoutResult(status -> {
                    try {
                        write.call();
                    } catch (RuntimeException e) {
                        throw e;
                    } catch (Throwable e) {
                        throw new AssertionError(e);
                    }
                });
    }

    @Configuration
    @EnableTransactionManagement
    static class Databases {
        @Bean
        @Primary
        PlatformTransactionManager transactionManager() {
            return new DataSourceTransactionManager(new DriverManagerDataSource("jdbc:h2:mem:print-fact-main"));
        }

        @Bean(ModuleDataSources.TRADE_TX_MANAGER)
        PlatformTransactionManager tradeTxManager() {
            return new DataSourceTransactionManager(new DriverManagerDataSource("jdbc:h2:mem:print-fact-trade"));
        }

        @Bean
        BusinessPrintFactService facts() {
            return new BusinessPrintFactServiceImpl(mock(PrintFactMapper.class), mock(PaymentMapper.class),
                    mock(OrderItemMapper.class), mock(StoreOrderMapper.class), mock(StoreRefundReceiptMapper.class),
                    new ObjectMapper(), mock(OutboxEventBus.class));
        }
    }
}
