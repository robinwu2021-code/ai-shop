package ai.neargo.shop.inventory.api.open;

import ai.neargo.inventory.client.InventoryClient;
import ai.neargo.inventory.client.InventoryHostApi;
import ai.neargo.shop.inventory.api.GatewayFixture;
import ai.neargo.shop.inventory.integration.InventoryGateway;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

/** 开放接口（TDD-进销存独立服务与多业态 §2.36）：凭证交服务校验，认出的商家账上转发，带调用方的幂等号作操作人。 */
class OpenInventoryControllerRoutingTest {

    @Test
    @SuppressWarnings("unchecked")
    void syncIsVerifiedByTheServiceAndForwardedWithTheRequestIdAsOperator() {
        List<String> sent = new ArrayList<>();
        InventoryGateway gateway = GatewayFixture.gateway(GatewayFixture.recording(sent,
                path -> "{\"requestId\":\"R7\",\"applied\":1}"));
        InventoryClient system = Mockito.mock(InventoryClient.class);
        when(system.verifyOpenCredential("K", "S", "stock:sync"))
                .thenReturn(new InventoryHostApi.OpenCredentialOwner("E100", "MERCHANT"));
        when(gateway.system(any())).thenAnswer(inv -> ((Function<InventoryClient, Object>) inv.getArgument(0)).apply(system));

        OpenInventoryController controller = new OpenInventoryController(gateway);
        var result = controller.sync("K", "S", new OpenInventoryController.SyncReq("R7", "LOC-1",
                List.of(new OpenInventoryController.SyncLine("ITEM-1", 3))));
        assertThat(result.applied()).isEqualTo(1);
        assertThat(sent).containsExactly("POST /api/inventory/v1/console/platform/stock-sync as E100 by OPENAPI:R7");
    }
}
