package ai.neargo.shop.invbridge;

import ai.neargo.inventory.api.InventoryError;
import ai.neargo.inventory.api.InventoryException;
import ai.neargo.inventory.client.InventoryClient;
import ai.neargo.inventory.client.InventoryHostApi.StockAtRow;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.inventory.integration.InventoryGateway;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import java.util.List;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 写回链取数（TDD-进销存独立服务与多业态 §2.29 AC-70 / AC-73、§2.36）：经 InventoryGateway 读服务 stock-at。 */
class StockFactsTest {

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

    /** 测试用：任何商家都落到这一个服务会话上的取数 */
    static StockFacts facts(InventoryClient.Session session, boolean writeback) {
        InventoryClient client = mock(InventoryClient.class);
        when(client.owner(anyString(), isNull(), anyString())).thenReturn(session);
        return new StockFacts(new InventoryGateway(client), writeback);
    }

    private final InventoryClient.Session session = mock(InventoryClient.Session.class);
    private final StockFacts facts = facts(session, true);

    @Test
    @DisplayName("★★★ 服务行映射成 StockAt（可用同口径），没有的物料为空，库位为空")
    void mapsRows() {
        when(session.stockAt("S", List.of("K1", "K2")))
                .thenReturn(List.of(new StockAtRow("K1", 10, 3, 2, 5, 7L)));

        var batch = facts.stockAtBatch("E", "S", List.of("K1", "K2"));
        assertThat(batch).containsOnlyKeys("K1");
        assertThat(batch.get("K1")).isEqualTo(new StockFacts.StockAt(10, 3, 2, 7L));
        assertThat(batch.get("K1").available()).isEqualTo(5);

        when(session.stockAt("S", List.of("K2"))).thenReturn(List.of());
        assertThat(facts.stockAt("E", "S", "K2")).isNull();
        assertThat(facts.stockLocationOf("E", "S")).isNull();
    }

    @Test
    @DisplayName("★★ 大批量分段问（每段 ≤ 100），服务错误翻成商城错误码")
    void chunksAndTranslates() {
        List<String> skus = IntStream.range(0, 250).mapToObj(i -> "K" + i).toList();
        when(session.stockAt(eq("S"), anyList())).thenReturn(List.of());
        facts.stockAtBatch("E", "S", skus);
        verify(session, times(3)).stockAt(eq("S"), anyList());

        when(session.stockAt("S", List.of("X"))).thenThrow(new InventoryException(InventoryError.NOT_WRITER));
        assertThatThrownBy(() -> facts.stockAt("E", "S", "X")).isInstanceOf(BizException.class);
    }

    @Test
    @DisplayName("★★★ AC-73：写回只看开关（先切 INVENTORY、再开写回）")
    void writebackFollowsTheSwitch() {
        assertThat(facts(session, false).writebackAllowed("E")).isFalse();
        assertThat(facts(session, true).writebackAllowed("E")).isTrue();
    }
}
