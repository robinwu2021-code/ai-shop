package ai.neargo.shop.invbridge;

import ai.neargo.inventory.client.InventoryConsole;
import ai.neargo.inventory.api.console.InventoryVOs;
import ai.neargo.shop.common.codec.Digests;
import ai.neargo.shop.inventory.integration.InventoryGateway;
import ai.neargo.shop.spi.idempotency.RequestIdempotencyPort;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** TDD-进销存独立服务与多业态 §2.26 / §2.36：线下卖出经服务（AC-57、AC-58）。 */
class OfflineSaleRemoteTest {

    private final InventoryConsole console = mock(InventoryConsole.class);
    private final InventoryGateway route = mock(InventoryGateway.class);
    private final RequestIdempotencyPort idempotency = mock(RequestIdempotencyPort.class);

    @SuppressWarnings("unchecked")
    OfflineSaleRemoteTest() {
        when(route.console(any())).thenAnswer(inv -> ((Function<InventoryConsole, ?>) inv.getArgument(0)).apply(console));
        when(idempotency.execute(any(), anyString(), any(), anyString(), eq(String.class), any()))
                .thenAnswer(inv -> ((Supplier<?>) inv.getArgument(5)).get());
    }

    @Test
    @DisplayName("★★★ 卖出：过商城回执（端点名、摘要与原内嵌同，在途重放不变），再按门店号转服务，幂等键原样透传")
    void sellForwardsWithKey() {
        when(console.postKeyed(eq("/docs/offline-sales"), any(), eq("pos-1"), any(), eq(InventoryVOs.DocNoVO.class)))
                .thenReturn(new InventoryVOs.DocNoVO("OUT-9"));
        var lines = List.of(new OfflineSaleRemote.SaleLine("SKU-1", 2));

        String doc = new OfflineSaleRemote(route, idempotency).sell("S1", lines, "柜台", "U1", "pos-1");

        assertThat(doc).isEqualTo("OUT-9");
        verify(idempotency).execute(eq("pos-1"), eq(OfflineSaleRemote.SELL_ENDPOINT), eq("U1"),
                eq(Digests.sha256Hex("S1\n柜台\n" + lines)), eq(String.class), any());
        ArgumentCaptor<Map<String, ?>> params = ArgumentCaptor.captor();
        ArgumentCaptor<Object> body = ArgumentCaptor.captor();
        verify(console).postKeyed(eq("/docs/offline-sales"), params.capture(), eq("pos-1"), body.capture(),
                eq(InventoryVOs.DocNoVO.class));
        assertThat(params.getValue().get("storeRef")).isEqualTo("S1");
        assertThat(body.getValue()).isEqualTo(new OfflineSaleRemote.SellBody(lines, "柜台"));
    }

    @Test
    @DisplayName("★★ 撤销与列表：按门店号转服务")
    void revokeAndListForward() {
        when(console.post(eq("/docs/offline-sales/OUT-9/revoke"), any(), isNull(), eq(InventoryVOs.DocNoVO.class)))
                .thenReturn(new InventoryVOs.DocNoVO("IN-3"));
        assertThat(new OfflineSaleRemote(route, idempotency).revoke("S1", "OUT-9")).isEqualTo("IN-3");
        new OfflineSaleRemote(route, idempotency).list("S1", null);
        verify(console).get(eq("/docs/offline-sales"), any(), any(tools.jackson.core.type.TypeReference.class));
    }
}
