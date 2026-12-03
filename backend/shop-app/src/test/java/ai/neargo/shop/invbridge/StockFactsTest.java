package ai.neargo.shop.invbridge;

import ai.neargo.inventory.api.InventoryError;
import ai.neargo.inventory.api.InventoryException;
import ai.neargo.inventory.client.InventoryClient;
import ai.neargo.inventory.client.InventoryHostApi.StockAtRow;
import ai.neargo.inventory.domain.service.InventoryAclService;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.inventory.route.InventoryConsoleRoute;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import java.util.List;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** 写回链取数（TDD-进销存独立服务与多业态 §2.29 AC-70 / AC-73）：内嵌读 ACL，远程读服务 stock-at。 */
class StockFactsTest {

    /** 测试用：账在本地的取数 */
    static StockFacts embedded(InventoryAclService acl) {
        InventoryConsoleRoute route = mock(InventoryConsoleRoute.class);
        return new StockFacts(route, provider(acl), provider(null));
    }

    @SuppressWarnings("unchecked")
    static <T> ObjectProvider<T> provider(T bean) {
        ObjectProvider<T> p = mock(ObjectProvider.class);
        when(p.getIfAvailable()).thenReturn(bean);
        when(p.getObject()).thenAnswer(i -> {
            if (bean == null) throw new IllegalStateException("no bean");
            return bean;
        });
        return p;
    }

    private final InventoryConsoleRoute route = mock(InventoryConsoleRoute.class);
    private final InventoryClient client = mock(InventoryClient.class);
    private final InventoryClient.Session session = mock(InventoryClient.Session.class);
    private final StockFacts remote = new StockFacts(route, provider(null), provider(client));

    {
        when(route.remoteFor("E")).thenReturn(true);
        when(client.owner("E", null, "SYSTEM")).thenReturn(session);
    }

    @Test
    @DisplayName("★★★ 远程：服务行映射成 StockAt（可用同口径），没有的物料为空，库位为空")
    void remoteMapsRows() {
        when(session.stockAt("S", List.of("K1", "K2")))
                .thenReturn(List.of(new StockAtRow("K1", 10, 3, 2, 5, 7L)));

        var batch = remote.stockAtBatch("E", "S", List.of("K1", "K2"));
        assertThat(batch).containsOnlyKeys("K1");
        assertThat(batch.get("K1")).isEqualTo(new InventoryAclService.StockAt(10, 3, 2, 7L));
        assertThat(batch.get("K1").available()).isEqualTo(5);

        when(session.stockAt("S", List.of("K2"))).thenReturn(List.of());
        assertThat(remote.stockAt("E", "S", "K2")).isNull();
        assertThat(remote.stockLocationOf("E", "S")).isNull();
        assertThat(remote.local("E")).isNull();
    }

    @Test
    @DisplayName("★★ 远程：大批量分段问（每段 ≤ 100），服务错误翻成商城错误码")
    void remoteChunksAndTranslates() {
        List<String> skus = IntStream.range(0, 250).mapToObj(i -> "K" + i).toList();
        when(session.stockAt(eq("S"), anyList())).thenReturn(List.of());
        remote.stockAtBatch("E", "S", skus);
        verify(session, times(3)).stockAt(eq("S"), anyList());

        when(session.stockAt("S", List.of("X"))).thenThrow(new InventoryException(InventoryError.NOT_WRITER));
        assertThatThrownBy(() -> remote.stockAt("E", "S", "X")).isInstanceOf(BizException.class);
    }

    @Test
    @DisplayName("★★ 内嵌：直接读 ACL，不碰客户端")
    void embeddedDelegatesToAcl() {
        InventoryAclService acl = mock(InventoryAclService.class);
        when(acl.stockAt("E", "S", "K")).thenReturn(new InventoryAclService.StockAt(4, 1, 0, 2L));
        when(acl.stockLocationOf("E", "S")).thenReturn("L1");
        StockFacts facts = new StockFacts(route, provider(acl), provider(client));
        when(route.remoteFor("E")).thenReturn(false);

        assertThat(facts.stockAt("E", "S", "K").available()).isEqualTo(3);
        assertThat(facts.stockLocationOf("E", "S")).isEqualTo("L1");
        verifyNoInteractions(client);
    }

    @Test
    @DisplayName("★★★ AC-73：账在服务上，远程写回开关关着 → 不许写回；开着 → 许；账在本地恒许")
    void writebackNeedsSwitchWhenRemote() {
        when(route.remoteFor("L")).thenReturn(false);
        StockFacts off = new StockFacts(route, provider(mock(InventoryAclService.class)), provider(client), false);
        assertThat(off.writebackAllowed("E")).isFalse();
        assertThat(off.writebackAllowed("L")).isTrue();
        StockFacts on = new StockFacts(route, provider(mock(InventoryAclService.class)), provider(client), true);
        assertThat(on.writebackAllowed("E")).isTrue();
    }
}
