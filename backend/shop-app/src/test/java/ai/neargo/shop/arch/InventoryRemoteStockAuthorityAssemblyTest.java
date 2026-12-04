package ai.neargo.shop.arch;

import ai.neargo.shop.invbridge.RemoteInventoryLifecycleConsumer;
import ai.neargo.shop.invbridge.StockFacts;
import ai.neargo.shop.invbridge.port.InventoryStockPort;
import ai.neargo.shop.invbridge.port.RemoteInventoryStockPort;
import ai.neargo.shop.invbridge.port.RemoteReservationDisposition;
import ai.neargo.shop.invbridge.port.ServiceInventoryReservationPort;
import ai.neargo.shop.inventory.port.RemoteInventoryAvailabilityPort;
import ai.neargo.shop.inventory.service.ReservationDispositionService;
import ai.neargo.shop.spi.inventory.InventoryAvailabilityPort;
import ai.neargo.shop.spi.inventory.InventoryReservationPort;
import ai.neargo.shop.spi.product.StockPort;
import ai.neargo.shop.trade.order.service.create.OrderStockAllocator;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.test.context.ActiveProfiles;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 远程形态 + {@code stock-authority=INVENTORY}（TDD-进销存独立服务与多业态 §2.30 AC-79）：起得来，
 * 交易域拿到的 {@code StockPort} 是经服务预留的那一个；远程写回开关不随之打开（部署时另配）。
 */
@SpringBootTest(properties = {
        "shop.inventory.enabled=false",
        "shop.inventory.datasource.url=",
        "shop.inventory.stock-authority=INVENTORY",
        "shop.inventory.service.base-url=http://127.0.0.1:9",
        "shop.inventory.service.app-key=test-key",
        "shop.inventory.service.app-secret=test-secret",
        "spring.datasource.url=jdbc:h2:mem:shopinvremoteauth;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
})
@ActiveProfiles("test")
class InventoryRemoteStockAuthorityAssemblyTest {

    @Autowired
    private ApplicationContext ctx;

    @Test
    @DisplayName("★★★ AC-79：远程 + INVENTORY 起得来；下单、预留、处置、可用量、付款分配都经服务；没有内嵌那份")
    void remoteInventoryAuthorityAssembles() {
        assertThat(ctx.getBean(StockPort.class)).isInstanceOf(RemoteInventoryStockPort.class);
        assertThat(ctx.getBean(OrderStockAllocator.class).selectedAuthority()).isEqualTo("INVENTORY");
        assertThat(ctx.getBean(InventoryReservationPort.class)).isInstanceOf(ServiceInventoryReservationPort.class);
        assertThat(ctx.getBean(ReservationDispositionService.class)).isInstanceOf(RemoteReservationDisposition.class);
        assertThat(ctx.getBean(InventoryAvailabilityPort.class)).isInstanceOf(RemoteInventoryAvailabilityPort.class);
        assertThat(ctx.getBeanNamesForType(RemoteInventoryLifecycleConsumer.class)).hasSize(1);
        assertThat(ctx.getBeanNamesForType(InventoryStockPort.class)).isEmpty();
        assertThat(ctx.containsBean("invDataSource")).isFalse();
        // 写回开关默认仍关（§2.30：开 INVENTORY 之后才能开，部署时决定）
        assertThat(ctx.getBean(StockFacts.class).writebackAllowed("MUME-ANY")).isFalse();
    }
}
