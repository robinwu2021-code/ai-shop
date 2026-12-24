package ai.neargo.shop.invbridge;

import ai.neargo.inventory.api.InventoryError;
import ai.neargo.inventory.api.InventoryException;
import ai.neargo.inventory.client.InventoryClient;
import ai.neargo.inventory.client.InventoryHostApi.ItemSpec;
import ai.neargo.shop.event.SysOutbox;
import ai.neargo.shop.svc.ServiceLocator;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.mock.env.MockEnvironment;
import tools.jackson.databind.json.JsonMapper;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** TDD-进销存独立服务与多业态 §2.24 / §2.36：启动校验（AC-52、AC-79、AC-36.2）与经服务的商品投影（AC-51）。 */
class InventoryRemoteModeTest {

    @Test
    @DisplayName("★★★ 库存权威指向进销存而没配库存服务：启动明确报错（§2.30 AC-79）")
    void inventoryAuthorityNeedsTheService() {
        assertThatThrownBy(() -> InventoryDeploymentGuard.check(
                new MockEnvironment().withProperty("shop.inventory.stock-authority", "INVENTORY")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("base-url");
    }

    @Test
    @DisplayName("★★★ AC-36.2：内嵌开关与 DUAL 已退役，配了启动即报错并指明怎么改")
    void retiredSettingsFailFast() {
        assertThatThrownBy(() -> InventoryDeploymentGuard.check(new MockEnvironment()
                .withProperty("shop.inventory.enabled", "true")
                .withProperty("shop.inventory.service.base-url", "http://127.0.0.1:8086")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("shop.inventory.enabled=true").hasMessageContaining("base-url");
        assertThatThrownBy(() -> InventoryDeploymentGuard.check(new MockEnvironment()
                .withProperty("shop.inventory.stock-authority", "DUAL")
                .withProperty("shop.inventory.service.base-url", "http://127.0.0.1:8086")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("DUAL");
        assertThatCode(() -> InventoryDeploymentGuard.check(new MockEnvironment()
                .withProperty("shop.inventory.enabled", "false"))).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("★★★ 服务 + INVENTORY、服务 + PLATFORM、不配服务 + PLATFORM 都放行（§2.30 AC-79）")
    void validCombinationsPass() {
        assertThatCode(() -> InventoryDeploymentGuard.check(new MockEnvironment())).doesNotThrowAnyException();
        assertThatCode(() -> InventoryDeploymentGuard.check(new MockEnvironment()
                .withProperty("shop.inventory.stock-authority", "INVENTORY")
                .withProperty("shop.inventory.service.base-url", "http://127.0.0.1:8086"))).doesNotThrowAnyException();
        assertThatCode(() -> InventoryDeploymentGuard.check(new MockEnvironment()
                .withProperty("shop.inventory.stock-authority", "PLATFORM")
                .withProperty("shop.inventory.service.base-url", "http://127.0.0.1:8086"))).doesNotThrowAnyException();
    }

    /** 与统一发件箱投递时一样：只有事件号，没有行 id */
    private static SysOutbox event(long eventNo, String payload) {
        SysOutbox e = new SysOutbox();
        e.setEventNo(String.valueOf(eventNo));
        e.setPayload(payload);
        return e;
    }

    @Test
    @DisplayName("★★★ SKU 新建：经服务按 SKU 号 upsert，名称 = 标题 + 规格，条码等进 attributes，命令键用事件号")
    void skuUpsertGoesToService() {
        InventoryClient client = mock(InventoryClient.class);
        InventoryClient.Session session = mock(InventoryClient.Session.class);
        when(client.owner("M1", null, "SYSTEM")).thenReturn(session);
        var consumer = new ServiceItemProjectionConsumer(client, mock(InventoryLedgers.class),
                JsonMapper.builder().build(), mock(ObjectProvider.class));

        consumer.consume(event(42, """
                {"entityNo":"M1","skuNo":"S1","title":"蘋果","specText":"10斤裝","barcode":"471","saleUnit":"BOX"}"""));

        ArgumentCaptor<ItemSpec> spec = ArgumentCaptor.forClass(ItemSpec.class);
        verify(session).upsertItem(eq("sku-upsert:42"), eq("S1"), spec.capture());
        assertThat(spec.getValue().name()).isEqualTo("蘋果 · 10斤裝");
        assertThat(spec.getValue().baseUom()).isEqualTo("BOX");
        assertThat(spec.getValue().trackingMode()).isEqualTo("QUANTITY");
        assertThat(spec.getValue().attributes()).contains("\"barcode\":\"471\"").contains("\"specText\":\"10斤裝\"");
    }

    @Test
    @DisplayName("★★ 物料不存在：记警告不重投；服务不可用：抛出由发件箱重投；不记库存：跳过")
    void failureHandling() {
        InventoryClient client = mock(InventoryClient.class);
        InventoryClient.Session session = mock(InventoryClient.Session.class);
        when(client.owner(anyString(), any(), anyString())).thenReturn(session);
        var consumer = new ServiceItemProjectionConsumer(client, mock(InventoryLedgers.class),
                JsonMapper.builder().build(), mock(ObjectProvider.class));
        String payload = """
                {"entityNo":"M1","skuNo":"S1","title":"蘋果"}""";

        doThrow(InventoryException.of(InventoryError.NOT_FOUND)).when(session).upsertItem(anyString(), anyString(), any());
        assertThatCode(() -> consumer.consume(event(1, payload))).doesNotThrowAnyException();

        doThrow(InventoryException.of(InventoryError.UNAVAILABLE)).when(session).upsertItem(anyString(), anyString(), any());
        assertThatThrownBy(() -> consumer.consume(event(2, payload))).isInstanceOf(InventoryException.class);

        InventoryClient.Session untouched = mock(InventoryClient.Session.class);
        when(client.owner("M2", null, "SYSTEM")).thenReturn(untouched);
        consumer.consume(event(3, """
                {"entityNo":"M2","skuNo":"S2","invManaged":false}"""));
        verify(untouched, never()).upsertItem(anyString(), anyString(), any());
    }

    @Test
    @DisplayName("★★★ 改成记库存（SKU_INV_MODE_CHANGED）：按 SKU 在服务上建物料，命令键用事件号；再拨回 ACTIVE；改成不记：归档（§2.27 AC-62、§2.28 AC-66）")
    void modeChangedToManagedCreatesItem() {
        InventoryClient client = mock(InventoryClient.class);
        InventoryClient.Session session = mock(InventoryClient.Session.class);
        when(client.owner(anyString(), any(), anyString())).thenReturn(session);
        var consumer = new ServiceItemProjectionConsumer(client, mock(InventoryLedgers.class),
                JsonMapper.builder().build(), mock(ObjectProvider.class));
        assertThat(consumer.supports("SKU_INV_MODE_CHANGED")).isTrue();

        SysOutbox on = event(7, """
                {"entityNo":"M1","skuNo":"S1","goodsNo":"G1","title":"QA-Goods-1","specText":"Red","barcode":"471","managed":true}""");
        on.setEventType("SKU_INV_MODE_CHANGED");
        consumer.consume(on);
        ArgumentCaptor<ItemSpec> spec = ArgumentCaptor.forClass(ItemSpec.class);
        verify(session).upsertItem(eq("sku-mode:7"), eq("S1"), spec.capture());
        assertThat(spec.getValue().name()).isEqualTo("QA-Goods-1 · Red");
        verify(session).itemState("sku-mode-on:7", "S1", "ACTIVATE", null);

        SysOutbox single = event(9, """
                {"entityNo":"M1","skuNo":"S3","title":"QA-Goods-2","specText":"","managed":true}""");
        single.setEventType("SKU_INV_MODE_CHANGED");
        consumer.consume(single);
        verify(session).upsertItem(eq("sku-mode:9"), eq("S3"), spec.capture());
        assertThat(spec.getValue().name()).isEqualTo("QA-Goods-2");

        SysOutbox off = event(8, """
                {"entityNo":"M1","skuNo":"S2","managed":false}""");
        off.setEventType("SKU_INV_MODE_CHANGED");
        consumer.consume(off);
        verify(session, never()).upsertItem(eq("sku-mode:8"), anyString(), any());
        verify(session).itemState("sku-mode:8", "S2", "DEACTIVATE", null);
    }

    @Test
    @DisplayName("★★★ §2.28：保存时不记 → 空则归档；SKU 删除 → 退役（接位者恰好一条才认）；上下架 → 每个 SKU 改在售标记")
    void retireOnSaleAndArchive() {
        InventoryClient client = mock(InventoryClient.class);
        InventoryClient.Session session = mock(InventoryClient.Session.class);
        when(client.owner(anyString(), any(), anyString())).thenReturn(session);
        var consumer = new ServiceItemProjectionConsumer(client, mock(InventoryLedgers.class),
                JsonMapper.builder().build(), mock(ObjectProvider.class));
        assertThat(consumer.supports("SKU_RETIRED")).isTrue();
        assertThat(consumer.supports("GOODS_ON_SALE_CHANGED")).isTrue();

        SysOutbox unmanaged = event(20, """
                {"entityNo":"M1","skuNo":"S1","invManaged":false}""");
        unmanaged.setEventType("SKU_UPSERTED");
        consumer.consume(unmanaged);
        verify(session).itemState("sku-upsert:20", "S1", "ARCHIVE_IF_EMPTY", null);

        SysOutbox oneHeir = event(21, """
                {"entityNo":"M1","skuNo":"S1","replacedBy":["S9"]}""");
        oneHeir.setEventType("SKU_RETIRED");
        consumer.consume(oneHeir);
        verify(session).itemState("retire:21", "S1", "RETIRE", "S9");
        SysOutbox matrix = event(22, """
                {"entityNo":"M1","skuNo":"S2","replacedBy":["S7","S8"]}""");
        matrix.setEventType("SKU_RETIRED");
        consumer.consume(matrix);
        verify(session).itemState("retire:22", "S2", "RETIRE", null);

        SysOutbox off = event(23, """
                {"goodsNo":"G1","entityNo":"M1","onSale":false,"skuNos":["S1","S2"]}""");
        off.setEventType("GOODS_ON_SALE_CHANGED");
        consumer.consume(off);
        verify(session).itemState("onsale:23:S1", "S1", "OFF_SALE", null);
        verify(session).itemState("onsale:23:S2", "S2", "OFF_SALE", null);
    }

    @Test
    @DisplayName("★★★ 服务地址：Nacos 拿得到用 Nacos，拿不到（没登记 / Nacos 不通）用 base-url 兜底（§2.25 AC-56）")
    void baseUrlPrefersLocator() {
        MockEnvironment env = new MockEnvironment().withProperty("shop.inventory.service.base-url", "http://127.0.0.1:8086");
        ServiceLocator nacos = service -> "INVENTORY".equals(service) ? Optional.of("http://192.168.3.81:8086") : Optional.empty();
        assertThat(InventoryServiceClientConfiguration.baseUrl(nacos, env)).contains("http://192.168.3.81:8086");
        assertThat(InventoryServiceClientConfiguration.baseUrl(service -> Optional.empty(), env)).contains("http://127.0.0.1:8086");
        assertThat(InventoryServiceClientConfiguration.baseUrl(null, env)).contains("http://127.0.0.1:8086");
    }
}
