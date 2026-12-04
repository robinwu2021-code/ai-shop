package ai.neargo.shop.inventory.api.biz;

import ai.neargo.shop.inventory.api.GatewayFixture;
import ai.neargo.shop.inventory.integration.InventoryGateway;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

/** 商家后台单据（TDD-进销存独立服务与多业态 §2.36）：转发到服务，员工门店范围随请求带过去。 */
class BizStockDocControllerRoutingTest {

    @Test
    void documentsGoToTheServiceWithTheStaffScope() {
        List<String> sent = new ArrayList<>();
        InventoryGateway gateway = GatewayFixture.gateway(GatewayFixture.recording(sent,
                path -> path.endsWith("/inbounds") ? "{\"no\":\"IN1\"}" : ""));
        when(gateway.scopeStores()).thenReturn("S-01,S-02");
        BizStockDocController controller = new BizStockDocController(gateway);

        assertThat(controller.createInbound(new BizStockDocController.InboundReq("PURCHASE", null, null, null, null,
                List.of())).no()).isEqualTo("IN1");
        controller.postInbound("IN1");
        controller.transfer("T1");
        assertThat(sent).containsExactly(
                "POST /api/inventory/v1/console/docs/inbounds?storeRef=S-01 as E100 by U1",
                "POST /api/inventory/v1/console/docs/inbounds/IN1/post?scopeStores=S-01%2CS-02 as E100 by U1",
                "GET /api/inventory/v1/console/docs/transfers/T1?scopeStores=S-01%2CS-02 as E100");
    }
}
