package ai.neargo.shop.invbridge;

import ai.neargo.shop.event.OutboxEventBus;
import ai.neargo.shop.event.SysOutboxMapper;
import ai.neargo.shop.invbridge.port.DualWriteStockPort;
import ai.neargo.shop.product.port.StockPortImpl;
import ai.neargo.shop.product.policy.ExecutionStockRetentionGuard;
import ai.neargo.shop.spi.product.InvManagedPort;
import ai.neargo.shop.spi.product.StockPort;
import ai.neargo.inventory.domain.mapper.InventoryMappers.ReservationMapper;
import ai.neargo.shop.trade.mapper.TradeMappers.AfterSaleMapper;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class OriginalRestoreWiringTest {
    private ApplicationContextRunner runner() {
        return new ApplicationContextRunner()
                .withPropertyValues("shop.inventory.stock-authority=DUAL")
                .withUserConfiguration(OriginalMirrorRestore.class, DualWriteStockPort.class)
                .withBean(StockPortImpl.class, () -> mock(StockPortImpl.class))
                .withBean(ExecutionStockRetentionGuard.class, () -> mock(ExecutionStockRetentionGuard.class))
                .withBean(ai.neargo.shop.product.service.OriginalStockRestoreService.class,
                        () -> mock(ai.neargo.shop.product.service.OriginalStockRestoreService.class))
                .withBean(OutboxEventBus.class, () -> mock(OutboxEventBus.class))
                .withBean(SysOutboxMapper.class, () -> mock(SysOutboxMapper.class))
                .withBean(InvManagedPort.class, () -> mock(InvManagedPort.class))
                // StockPortImpl 的 setter 注入（D4 起）：mock 实例也会被注入，缺 bean 上下文起不来
                .withBean(ai.neargo.shop.store.mapper.GoodsMappers.GoodsMapper.class,
                        () -> mock(ai.neargo.shop.store.mapper.GoodsMappers.GoodsMapper.class))
                .withBean(ai.neargo.shop.product.service.impl.StoreSkuWrites.class,
                        () -> mock(ai.neargo.shop.product.service.impl.StoreSkuWrites.class))
                .withBean(ObjectMapper.class, ObjectMapper::new);
    }

    @Test
    void disabledInventoryUsesPlatformStockEvenWithAStoredDualSetting() {
        runner().withPropertyValues("shop.inventory.enabled=false").run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).doesNotHaveBean(DualWriteStockPort.class);
            assertThat(context).doesNotHaveBean(OriginalMirrorRestore.class);
            assertThat(context.getBean(StockPort.class)).isSameAs(context.getBean(StockPortImpl.class));
        });
    }

    @Test
    void enabledInventoryWiresDualRestorationWithTheOriginalAdapter() {
        runner().withPropertyValues("shop.inventory.enabled=true")
                .withBean(OriginalInventoryRestoreAdapter.class, () -> mock(OriginalInventoryRestoreAdapter.class))
                .withBean(ReservationMapper.class, () -> mock(ReservationMapper.class))
                .withBean("invTransactionManager", PlatformTransactionManager.class,
                        () -> mock(PlatformTransactionManager.class))
                .withBean(AfterSaleMapper.class, () -> mock(AfterSaleMapper.class))
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getBean(StockPort.class)).isInstanceOf(DualWriteStockPort.class);
                    assertThat(context).hasSingleBean(OriginalMirrorRestore.class);
                });
    }
}
