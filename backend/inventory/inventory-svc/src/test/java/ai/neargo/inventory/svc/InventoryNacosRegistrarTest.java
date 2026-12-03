package ai.neargo.inventory.svc;

import com.alibaba.nacos.api.exception.NacosException;
import com.alibaba.nacos.api.naming.NamingService;
import com.alibaba.nacos.api.naming.pojo.Instance;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/** TDD-进销存独立服务与多业态 §2.25：登记进 Nacos（AC-54）、回环地址不登记（AC-55）。 */
class InventoryNacosRegistrarTest {

    @Test
    @DisplayName("★★★ 就绪后登记临时实例：服务名、组、地址端口、实例代号；停机摘除")
    void registersAndDeregisters() throws NacosException {
        NamingService naming = mock(NamingService.class);
        var r = new InventoryNacosRegistrar(naming, "inventory-shop-ume81", "DEFAULT_GROUP", "192.168.3.81", 8086,
                Map.of("instance", "SHOP"));
        r.registerOnReady();

        ArgumentCaptor<Instance> inst = ArgumentCaptor.forClass(Instance.class);
        verify(naming).registerInstance(org.mockito.ArgumentMatchers.eq("inventory-shop-ume81"),
                org.mockito.ArgumentMatchers.eq("DEFAULT_GROUP"), inst.capture());
        assertThat(inst.getValue().getIp()).isEqualTo("192.168.3.81");
        assertThat(inst.getValue().getPort()).isEqualTo(8086);
        assertThat(inst.getValue().isEphemeral()).isTrue();
        assertThat(inst.getValue().getMetadata()).containsEntry("instance", "SHOP");
        assertThat(r.registered()).isTrue();

        r.deregisterOnClose();
        verify(naming).deregisterInstance("inventory-shop-ume81", "DEFAULT_GROUP", "192.168.3.81", 8086);
    }

    @Test
    @DisplayName("★★★ 登记地址是回环或空：不登记（别的机器拿到 127.0.0.1 只会连自己）")
    void loopbackIsNotRegistered() throws NacosException {
        for (String ip : new String[]{"127.0.0.1", "localhost", "", null}) {
            NamingService naming = mock(NamingService.class);
            new InventoryNacosRegistrar(naming, "inventory-x", "DEFAULT_GROUP", ip, 8086, Map.of()).registerOnReady();
            verify(naming, never()).registerInstance(anyString(), anyString(), any(Instance.class));
        }
    }

    @Test
    @DisplayName("★★ Nacos 不通：不抛、不影响启动，停机时不去摘没登记上的实例")
    void failureDoesNotBreakStartup() throws NacosException {
        NamingService naming = mock(NamingService.class);
        doThrow(new NacosException(500, "down")).when(naming).registerInstance(anyString(), anyString(), any(Instance.class));
        var r = new InventoryNacosRegistrar(naming, "inventory-x", "DEFAULT_GROUP", "192.168.3.81", 8086, Map.of());
        assertThatCode(r::registerOnReady).doesNotThrowAnyException();
        assertThat(r.registered()).isFalse();
        r.deregisterOnClose();
        verify(naming, never()).deregisterInstance(anyString(), anyString(), anyString(), org.mockito.ArgumentMatchers.anyInt());
    }
}
