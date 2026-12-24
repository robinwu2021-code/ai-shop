package ai.neargo.shop.invbridge;

import ai.neargo.inventory.client.InventoryReservationClient;
import ai.neargo.shop.invbridge.port.ServiceInventoryReservationPort;
import ai.neargo.shop.invbridge.port.StoreLocations;
import ai.neargo.shop.inventory.config.ConditionalOnInventoryService;
import ai.neargo.shop.spi.inventory.InventoryReservationPort;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 远程形态 + {@code stock-authority=INVENTORY} 的预留端口（TDD-进销存独立服务与多业态 §2.30）：
 * 与内嵌 {@link InventoryReservationConfiguration} 对称，只是所有商家都经服务（行业单的先货后款 / 付款分配 / 交付）。
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnInventoryService
public class InventoryRemoteReservationConfiguration {
    @Bean
    @ConditionalOnProperty(prefix = "shop.inventory", name = "stock-authority", havingValue = "INVENTORY")
    InventoryReservationPort inventoryReservationPort(InventoryReservationClient client, StoreLocations locations) {
        return new ServiceInventoryReservationPort(client, locations);
    }
}
