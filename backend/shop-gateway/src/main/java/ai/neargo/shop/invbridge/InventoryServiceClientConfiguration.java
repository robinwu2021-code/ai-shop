package ai.neargo.shop.invbridge;

import ai.neargo.inventory.client.InventoryClient;
import ai.neargo.inventory.client.InventoryReservationClient;
import ai.neargo.shop.gateway.core.proxy.GatewaySigning;
import ai.neargo.shop.svc.ServiceName;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

import java.time.Duration;
import java.util.List;
import java.util.Optional;

/**
 * 独立库存服务的客户端（TDD-进销存独立服务与多业态 §2.23 / §2.24）。**只认 {@code shop.inventory.service.base-url}**，
 * 不挂内嵌开关：内嵌形态拿它给已翻到服务的商家转发，远程形态（没开内嵌）全部商家都走它。
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(prefix = "shop.inventory.service", name = "base-url")
public class InventoryServiceClientConfiguration {
    /**
     * 商城访问独立库存服务的唯一客户端（TDD-进销存独立服务与多业态 §2.23）：系统凭证，按商家（账本）切换。
     * 预留、按单号的系统级动作、商家后台转发都从它派生，共用一个连接与熔断器。
     */
    @Bean
    InventoryClient inventoryClient(Environment env, ObjectProvider<GatewaySigning> signing) {
        // 网关的签名上下文（谁、哪一端、哪家店、判过哪些功能点）随每个调用带给库存；库存那边只比对、不拒绝。没配密钥时不加头
        GatewaySigning gateway = signing.getIfAvailable();
        return InventoryClient.create(
                () -> Optional.ofNullable(env.getProperty("shop.inventory.service.base-url")),
                env.getProperty("shop.inventory.service.app-key"),
                env.getProperty("shop.inventory.service.app-secret"),
                Duration.ofMillis(env.getProperty("shop.inventory.service.connect-timeout-ms", Long.class, 500L)),
                // 下单路径：同机 RTT 1 ~ 3 ms，2 秒还没回就是服务出事了
                Duration.ofMillis(env.getProperty("shop.inventory.service.read-timeout-ms", Long.class, 2000L)),
                env.getProperty("shop.inventory.service.breaker-threshold", Integer.class, 5),
                Duration.ofSeconds(env.getProperty("shop.inventory.service.breaker-open-seconds", Long.class, 10L)),
                "shop.inventory.service",
                gateway == null ? List.of() : List.of(gateway.outbound(ServiceName.INVENTORY)));
    }

    @Bean
    InventoryReservationClient inventoryReservationClient(InventoryClient client) {
        return client.reservations();
    }
}
