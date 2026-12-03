package ai.neargo.inventory.svc;

import com.alibaba.nacos.api.NacosFactory;
import com.alibaba.nacos.api.PropertyKeyConst;
import com.alibaba.nacos.api.exception.NacosException;
import com.alibaba.nacos.api.naming.NamingService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.Map;
import java.util.Properties;

/**
 * 登记进 Nacos（TDD-进销存独立服务与多业态 §2.25）。{@code inventory.nacos.enabled=true} 才装，默认关。
 * 只登记、不发现：本服务不调别的服务。
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(prefix = "inventory.nacos", name = "enabled", havingValue = "true")
public class InventoryNacosConfiguration {

    @Bean(destroyMethod = "shutDown")
    NamingService inventoryNacosNaming(@Value("${inventory.nacos.server-addr:}") String serverAddr,
                                       @Value("${inventory.nacos.namespace:}") String namespace,
                                       @Value("${inventory.nacos.username:}") String username,
                                       @Value("${inventory.nacos.password:}") String password) throws NacosException {
        if (serverAddr.isBlank()) {
            throw new IllegalStateException("inventory.nacos.enabled=true 但没有配 inventory.nacos.server-addr");
        }
        Properties p = new Properties();
        p.setProperty(PropertyKeyConst.SERVER_ADDR, serverAddr);
        if (!namespace.isBlank()) {
            p.setProperty(PropertyKeyConst.NAMESPACE, namespace);
        }
        if (!username.isBlank()) {
            p.setProperty(PropertyKeyConst.USERNAME, username);
            p.setProperty(PropertyKeyConst.PASSWORD, password);
        }
        return NacosFactory.createNamingService(p);
    }

    @Bean
    InventoryNacosRegistrar inventoryNacosRegistrar(NamingService naming,
                                                    @Value("${inventory.nacos.service-name:}") String serviceName,
                                                    @Value("${inventory.nacos.group:DEFAULT_GROUP}") String group,
                                                    @Value("${inventory.nacos.ip:}") String ip,
                                                    @Value("${server.address:}") String serverAddress,
                                                    @Value("${server.port:8086}") int port,
                                                    @Value("${inventory.instance.code:DEV}") String instance) {
        String name = serviceName.isBlank() ? "inventory-" + instance.toLowerCase() : serviceName;
        return new InventoryNacosRegistrar(naming, name, group, ip.isBlank() ? serverAddress : ip, port,
                Map.of("instance", instance));
    }
}
