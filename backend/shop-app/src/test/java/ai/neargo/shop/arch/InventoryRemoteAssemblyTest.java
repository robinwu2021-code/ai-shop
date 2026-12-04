package ai.neargo.shop.arch;

import ai.neargo.inventory.client.InventoryClient;
import ai.neargo.shop.gateway.core.integration.IntegrationRegistry;
import ai.neargo.inventory.client.InventoryReservationClient;
import ai.neargo.shop.invbridge.InventoryDeliveryGuard;
import ai.neargo.shop.invbridge.InventoryFeedPullJob;
import ai.neargo.shop.invbridge.InventoryItemProjectionConsumer;
import ai.neargo.shop.invbridge.InventoryWritebackConsumer;
import ai.neargo.shop.invbridge.InventoryWritebackService;
import ai.neargo.shop.invbridge.StockAlignmentService;
import ai.neargo.shop.invbridge.StockFacts;
import ai.neargo.shop.invbridge.StockReconcileService;
import ai.neargo.shop.invbridge.StockSyncAppService;
import ai.neargo.shop.invbridge.StockSyncSweepJob;
import ai.neargo.shop.invbridge.InventoryOverviewQuery;
import ai.neargo.shop.portal.biz.BizOrderInventoryTraceController;
import ai.neargo.shop.invbridge.InvManagedBackfillRunner;
import ai.neargo.shop.invbridge.InventoryHealthService;
import ai.neargo.shop.invbridge.MerchantStockDigestService;
import ai.neargo.shop.invbridge.impl.RemoteInventoryHealthService;
import ai.neargo.shop.invbridge.impl.RemoteMerchantStockDigestService;
import ai.neargo.shop.invbridge.port.RemoteInventoryReportFactsPort;
import ai.neargo.shop.invbridge.port.RemoteInventoryExecutionStockRetentionPort;
import ai.neargo.shop.inventory.service.ReservationExecutionRetentionService;
import ai.neargo.shop.spi.product.InventoryExecutionStockRetentionPort;
import ai.neargo.shop.inventory.service.InventoryReportFactsService;
import ai.neargo.shop.portal.ops.OpsInventoryHealthController;
import ai.neargo.shop.portal.ops.OpsInventoryReconController;
import ai.neargo.shop.portal.ops.OpsInventoryRemoteUnavailableController;
import ai.neargo.shop.portal.ops.OpsInventoryRepairController;
import ai.neargo.shop.portal.ops.OpsLinkHealthController;
import ai.neargo.shop.portal.biz.BizStockSyncController;
import ai.neargo.shop.portal.ops.OpsInventoryOrderTraceController;
import ai.neargo.shop.invbridge.InventoryTraceSyncProjection;
import ai.neargo.shop.inventory.config.ConditionalOnInventoryConsole;
import org.springframework.context.annotation.Profile;
import ai.neargo.shop.spi.product.OnlineQuotaPort;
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
import ai.neargo.shop.invbridge.port.ServiceDemandPlanPort;
import ai.neargo.shop.invbridge.port.ServiceMaterialCatalogPort;
import ai.neargo.shop.invbridge.port.ServiceProductionPort;
import ai.neargo.shop.portal.internal.InternalMaterialCatalogController;
import ai.neargo.shop.spi.inventory.InventoryDemandPlanPort;
import ai.neargo.shop.spi.inventory.InventoryProductionPort;
import ai.neargo.shop.spi.inventory.MaterialCatalogQueryPort;
import ai.neargo.shop.inventory.api.ops.OpsInventoryController;
import ai.neargo.shop.inventory.api.ops.OpsOpenCredentialController;
import ai.neargo.shop.inventory.config.InventoryConsoleSwitch;
import ai.neargo.shop.inventory.route.InventoryConsoleRoute;
import ai.neargo.inventory.domain.service.InventoryAclService;
import ai.neargo.shop.invbridge.RemoteInventoryLifecycleConsumer;
import ai.neargo.shop.invbridge.port.RemoteInventoryStockPort;
import ai.neargo.shop.invbridge.port.RemoteReservationDisposition;
import ai.neargo.shop.inventory.port.RemoteInventoryAvailabilityPort;
import ai.neargo.shop.inventory.service.ReservationDispositionService;
import ai.neargo.shop.product.port.StockPortImpl;
import ai.neargo.shop.spi.inventory.InventoryAvailabilityPort;
import ai.neargo.shop.spi.inventory.InventoryReservationPort;
import ai.neargo.shop.spi.product.StockPort;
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
        // 写回链的两个作业挂在 shop.job.enabled 上（§2.29）；cron 拨到不会触发，只验装配
        "shop.job.enabled=true",
        "shop.job.flyway-locations=classpath:db/job-h2",
        "shop.job.datasource.url=jdbc:h2:mem:shopinvremotejob;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
        "shop.job.datasource.username=sa",
        "shop.job.datasource.password=",
        "shop.job.internal-token=test-token",
        "shop.job.inventory-feed-pull.cron=-",
        "shop.job.stock-sync-sweep.cron=-",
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
    @DisplayName("★★★ 库存同步回写链在远程形态装配：端点、写回、兜底在；远程写回开关默认关 → 事件拉取不装、不许写回；内嵌消费者与镜像守卫不在（§2.29 AC-73）")
    void stockSyncWritebackAssembles() {
        for (Class<?> c : List.of(BizStockSyncController.class, StockSyncAppService.class, StockAlignmentService.class,
                InventoryOverviewQuery.class, StockReconcileService.class, InventoryWritebackService.class,
                StockFacts.class, OnlineQuotaPort.class, StockSyncSweepJob.class)) {
            assertThat(ctx.getBeanNamesForType(c)).as(c.getSimpleName()).hasSize(1);
        }
        for (Class<?> c : List.of(InventoryFeedPullJob.class, InventoryWritebackConsumer.class, InventoryDeliveryGuard.class)) {
            assertThat(ctx.getBeanNamesForType(c)).as(c.getSimpleName()).isEmpty();
        }
        assertThat(ctx.getBean(StockFacts.class).writebackAllowed("MUME-ANY")).isFalse();
    }

    @Test
    @DisplayName("★★★ 订单库存轨迹与开放凭证在远程形态装配（§2.31）：两个轨迹端点、运营凭证管理在；发件箱投影只内嵌；开放接口按形态条件装（openapi 档单独起）")
    void orderTraceAndOpenCredentialsAssemble() {
        for (Class<?> c : List.of(BizOrderInventoryTraceController.class, OpsInventoryOrderTraceController.class,
                OpsOpenCredentialController.class)) {
            assertThat(ctx.getBeanNamesForType(c)).as(c.getSimpleName()).hasSize(1);
        }
        assertThat(ctx.getBeanNamesForType(InventoryTraceSyncProjection.class)).isEmpty();
        assertThat(OpenInventoryController.class).hasAnnotation(ConditionalOnInventoryConsole.class);
        assertThat(OpenInventoryController.class.getAnnotation(Profile.class).value()).containsExactly("openapi");
    }

    @Test
    @DisplayName("★★★ 美业执行留存、运营健康 / 概况 / 报表源在远程形态装配；搬运、对差、链路健康明确 403；内嵌那份不装（§2.33 AC-33.5～AC-33.8）")
    void opsFactsAssemble() {
        for (Class<?> c : List.of(OpsInventoryHealthController.class, OpsInventoryRemoteUnavailableController.class,
                RemoteInventoryHealthService.class, RemoteMerchantStockDigestService.class,
                RemoteInventoryReportFactsPort.class, RemoteInventoryExecutionStockRetentionPort.class)) {
            assertThat(ctx.getBeanNamesForType(c)).as(c.getSimpleName()).hasSize(1);
        }
        assertThat(ctx.getBeanNamesForType(InventoryHealthService.class)).hasSize(1);
        // 美业执行留存：库存组件只有远程这一份（内嵌那份与它的领域服务不装）
        assertThat(ctx.getBeanNamesForType(InventoryExecutionStockRetentionPort.class)).hasSize(1);
        assertThat(ctx.getBeanNamesForType(ReservationExecutionRetentionService.class)).isEmpty();
        assertThat(ctx.getBeanNamesForType(MerchantStockDigestService.class)).hasSize(1);
        for (Class<?> c : List.of(InventoryReportFactsService.class, OpsInventoryReconController.class,
                OpsInventoryRepairController.class, OpsLinkHealthController.class, InvManagedBackfillRunner.class)) {
            assertThat(ctx.getBeanNamesForType(c)).as(c.getSimpleName()).isEmpty();
        }
    }

    @Test
    @DisplayName("★★★ 物料目录 / 精确需求计划 / 生产扣料在远程形态各有唯一一个转服务的端口，内部端点照样在（§2.32）")
    void exactStockPortsAssemble() {
        assertThat(ctx.getBeanNamesForType(MaterialCatalogQueryPort.class)).hasSize(1);
        assertThat(ctx.getBeanNamesForType(InventoryDemandPlanPort.class)).hasSize(1);
        assertThat(ctx.getBeanNamesForType(InventoryProductionPort.class)).hasSize(1);
        assertThat(ctx.getBean(MaterialCatalogQueryPort.class)).isInstanceOf(ServiceMaterialCatalogPort.class);
        assertThat(ctx.getBean(InventoryDemandPlanPort.class)).isInstanceOf(ServiceDemandPlanPort.class);
        assertThat(ctx.getBean(InventoryProductionPort.class)).isInstanceOf(ServiceProductionPort.class);
        for (Class<?> c : List.of(InternalInventoryDemandPlanController.class,
                InternalInventoryProductionController.class, InternalMaterialCatalogController.class)) {
            assertThat(ctx.getBeanNamesForType(c)).as(c.getSimpleName()).hasSize(1);
        }
    }

    @Test
    @DisplayName("★★★ §2.30：远程 + PLATFORM 下单仍扣商城库存（经服务的 StockPort 不装）；原单处置、可用量经服务")
    void platformAuthorityKeepsMallStock() {
        assertThat(ctx.getBean(StockPort.class)).isInstanceOf(StockPortImpl.class);
        assertThat(ctx.getBeanNamesForType(RemoteInventoryStockPort.class)).isEmpty();
        assertThat(ctx.getBeanNamesForType(RemoteInventoryLifecycleConsumer.class)).isEmpty();
        assertThat(ctx.getBeanNamesForType(InventoryReservationPort.class)).isEmpty();
        assertThat(ctx.getBean(ReservationDispositionService.class)).isInstanceOf(RemoteReservationDisposition.class);
        assertThat(ctx.getBean(InventoryAvailabilityPort.class)).isInstanceOf(RemoteInventoryAvailabilityPort.class);
    }

    @Test
    @DisplayName("★★ 远程形态下所有商家都按 SVC 路由，不读库")
    void routeIsRemoteForEveryMerchant() {
        assertThat(ctx.getBean(InventoryConsoleRoute.class).remoteFor("M-ANY")).isTrue();
    }
}
