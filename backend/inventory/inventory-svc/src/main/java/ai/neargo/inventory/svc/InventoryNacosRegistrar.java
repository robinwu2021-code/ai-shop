package ai.neargo.inventory.svc;

import com.alibaba.nacos.api.exception.NacosException;
import com.alibaba.nacos.api.naming.NamingService;
import com.alibaba.nacos.api.naming.pojo.Instance;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.ContextClosedEvent;
import org.springframework.context.event.EventListener;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * 把本实例登记进 Nacos，停机时摘掉（TDD-进销存独立服务与多业态 §2.25 AC-54 / AC-55）。
 *
 * <p>就绪之后才登记：登记了就会有人来调。登记失败不影响服务，每 30 秒重试。临时实例，进程没了 Nacos 自己摘。
 * 登记地址是回环时不登记 —— 别的机器从 Nacos 拿到 {@code 127.0.0.1} 只会连到它自己。
 */
public class InventoryNacosRegistrar {

    private static final Logger log = LoggerFactory.getLogger(InventoryNacosRegistrar.class);

    private final NamingService naming;
    private final String serviceName;
    private final String group;
    private final String ip;
    private final int port;
    private final Map<String, String> metadata;
    private final ScheduledExecutorService retry = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "inventory-nacos-register");
        t.setDaemon(true);
        return t;
    });
    private volatile boolean registered;
    private volatile boolean closed;

    public InventoryNacosRegistrar(NamingService naming, String serviceName, String group, String ip, int port,
                                   Map<String, String> metadata) {
        this.naming = naming;
        this.serviceName = serviceName;
        this.group = group;
        this.ip = ip;
        this.port = port;
        this.metadata = new LinkedHashMap<>(metadata);
    }

    @EventListener(ApplicationReadyEvent.class)
    public void registerOnReady() {
        if (ip == null || ip.isBlank() || ip.startsWith("127.") || "localhost".equals(ip)) {
            log.error("Nacos 登记地址是回环（{}），不登记：设 INVENTORY_NACOS_IP 或把 SERVER_ADDRESS 改成内网地址", ip);
            return;
        }
        attempt();
    }

    private void attempt() {
        if (closed || registered) {
            return;
        }
        try {
            Instance instance = new Instance();
            instance.setIp(ip);
            instance.setPort(port);
            instance.setEphemeral(true);
            instance.setMetadata(metadata);
            naming.registerInstance(serviceName, group, instance);
            registered = true;
            log.info("已登记到 Nacos：{}@{} {}:{} {}", serviceName, group, ip, port, metadata);
        } catch (NacosException | RuntimeException e) {
            log.warn("登记到 Nacos 失败，30 秒后重试（不影响对外服务）：{}", e.getMessage());
            retry.schedule(this::attempt, 30, TimeUnit.SECONDS);
        }
    }

    @EventListener(ContextClosedEvent.class)
    public void deregisterOnClose() {
        closed = true;
        retry.shutdownNow();
        if (!registered) {
            return;
        }
        try {
            naming.deregisterInstance(serviceName, group, ip, port);
            log.info("已从 Nacos 摘除：{} {}:{}", serviceName, ip, port);
        } catch (NacosException | RuntimeException e) {
            log.warn("从 Nacos 摘除失败（临时实例，连接断开后会自己摘）：{}", e.getMessage());
        }
    }

    public boolean registered() {
        return registered;
    }
}
