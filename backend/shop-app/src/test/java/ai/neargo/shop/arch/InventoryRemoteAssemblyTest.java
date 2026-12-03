package ai.neargo.shop.arch;

import ai.neargo.inventory.client.InventoryClient;
import ai.neargo.shop.gateway.core.integration.IntegrationRegistry;
import ai.neargo.inventory.client.InventoryReservationClient;
import ai.neargo.shop.invbridge.InventoryItemProjectionConsumer;
import ai.neargo.shop.invbridge.OfflineSaleRemote;
import ai.neargo.shop.invbridge.OfflineSaleService;
import ai.neargo.shop.portal.biz.BizOfflineSaleController;
import ai.neargo.shop.invbridge.ServiceItemProjectionConsumer;
import ai.neargo.shop.inventory.api.biz.BizFoodStockProjectionController;
import ai.neargo.shop.inventory.api.biz.BizInventoryValuationController;
import ai.neargo.shop.inventory.api.biz.BizLocationController;
import ai.neargo.shop.inventory.api.biz.BizStockController;
import ai.neargo.shop.inventory.api.biz.BizStockDocController;
import ai.neargo.shop.inventory.api.biz.BizStockReportController;
import ai.neargo.shop.inventory.api.biz.BizSupplierController;
import ai.neargo.shop.inventory.api.internal.InternalInventoryDemandPlanController;
import ai.neargo.shop.inventory.api.internal.InternalInventoryProductionController;
import ai.neargo.shop.inventory.api.open.OpenInventoryController;
import ai.neargo.shop.inventory.api.ops.OpsInventoryController;
import ai.neargo.shop.inventory.api.ops.OpsOpenCredentialController;
import ai.neargo.shop.inventory.config.InventoryConsoleSwitch;
import ai.neargo.shop.inventory.route.InventoryConsoleRoute;
import ai.neargo.inventory.domain.service.InventoryAclService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.test.context.ActiveProfiles;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 远程形态装配（TDD-进销存独立服务与多业态 §2.24 AC-49 / AC-53）：不开内嵌、不配进销存库，只配服务地址。
 * 其余测试都跑内嵌形态（h2db 档 {@code shop.inventory.enabled=true}），这一条测生产 81 上的那一半。
 */
@SpringBootTest(properties = {
        "shop.inventory.enabled=false",
        "shop.inventory.datasource.url=",
        "shop.inventory.service.base-url=http://127.0.0.1:9",
        "shop.inventory.service.app-key=test-key",
        "shop.inventory.service.app-secret=test-secret",
        "spring.datasource.url=jdbc:h2:mem:shopinvremote;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
})
@ActiveProfiles("test")
class InventoryRemoteAssemblyTest {

    @Autowired
    private ApplicationContext ctx;

    @Test
    @DisplayName("★★★ 远程形态起得来：没有进销存库与领域服务，有客户端、路由与商家后台 40 个端点")
    void remoteModeAssembles() {
        assertThat(ctx.containsBean("invDataSource")).as("远程形态不该连 n_inventory").isFalse();
        assertThat(ctx.getBeanNamesForType(InventoryAclService.class)).isEmpty();
        assertThat(ctx.getBeanNamesForType(InventoryClient.class)).hasSize(1);
        assertThat(ctx.getBeanNamesForType(InventoryReservationClient.class)).hasSize(1);
        assertThat(ctx.getBeanNamesForType(InventoryConsoleRoute.class)).hasSize(1);
        for (Class<?> c : List.of(BizStockController.class, BizStockDocController.class, BizLocationController.class,
                BizSupplierController.class, BizStockReportController.class, BizInventoryValuationController.class,
                OpsInventoryController.class, BizFoodStockProjectionController.class)) {
            assertThat(ctx.getBeanNamesForType(c)).as(c.getSimpleName()).hasSize(1);
        }
        assertThat(ctx.getBeanNamesForType(ServiceItemProjectionConsumer.class)).hasSize(1);
        // 线下卖出（§2.26）：端点在、转服务，内嵌那份不装
        assertThat(ctx.getBeanNamesForType(BizOfflineSaleController.class)).hasSize(1);
        assertThat(ctx.getBeanNamesForType(OfflineSaleRemote.class)).hasSize(1);
        assertThat(ctx.getBeanNamesForType(OfflineSaleService.class)).isEmpty();
        assertThat(ctx.getBeanNamesForType(InventoryItemProjectionConsumer.class)).isEmpty();
        assertThat(ctx.getEnvironment().getProperty(InventoryConsoleSwitch.KEY)).isEqualTo("true");
        // 网关接入对象也得开着，不然请求到不了上面的控制器（81 上 /biz/inventory 全被挡过）
        assertThat(ctx.getBean(IntegrationRegistry.class).blocked("/biz/inventory/summary")).isFalse();
        assertThat(ctx.getBean(IntegrationRegistry.class).blocked("/ops/inventory/stocks")).isFalse();
    }

    @Test
    @DisplayName("★★ 服务没有接口的功能在远程形态下没有 bean，不悄悄连本地库")
    void gapFeaturesAreAbsent() {
        for (Class<?> c : List.of(InternalInventoryDemandPlanController.class, InternalInventoryProductionController.class,
                OpenInventoryController.class, OpsOpenCredentialController.class)) {
            assertThat(ctx.getBeanNamesForType(c)).as(c.getSimpleName()).isEmpty();
        }
    }

    @Test
    @DisplayName("★★ 远程形态下所有商家都按 SVC 路由，不读库")
    void routeIsRemoteForEveryMerchant() {
        assertThat(ctx.getBean(InventoryConsoleRoute.class).remoteFor("M-ANY")).isTrue();
    }
}
