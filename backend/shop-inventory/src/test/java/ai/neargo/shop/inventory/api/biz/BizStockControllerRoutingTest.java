package ai.neargo.shop.inventory.api.biz;

import ai.neargo.inventory.api.console.InventoryVOs.SummaryVO;
import ai.neargo.shop.inventory.api.GatewayFixture;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** 商家后台库存页（TDD-进销存独立服务与多业态 §2.36）：每个端点经 InventoryGateway 转给服务的 /console/stock，带当前门店。 */
class BizStockControllerRoutingTest {

    @Test
    void stockEndpointsAreServedByTheService() {
        List<String> sent = new ArrayList<>();
        BizStockController controller = new BizStockController(GatewayFixture.gateway(GatewayFixture.recording(sent,
                path -> path.endsWith("/summary")
                        ? "{\"itemCount\":7,\"shortageCount\":1,\"staleCount\":0,\"inTransitCount\":0,\"openCountNo\":null}"
                        : path.endsWith("/adjust") ? "" : "[]")));

        SummaryVO summary = controller.summary();
        assertThat(summary.itemCount()).isEqualTo(7);
        controller.balances("shortage", null, 500);
        controller.balances("shortage", null, -1);
        controller.adjust(new BizStockController.AdjustReq("ITEM-1", 4, "OTHER"));
        assertThat(sent).containsExactly(
                "GET /api/inventory/v1/console/stock/summary?storeRef=S-01 as E100",
                "GET /api/inventory/v1/console/stock/balances?filter=shortage&storeRef=S-01&size=200 as E100",
                "GET /api/inventory/v1/console/stock/balances?filter=shortage&storeRef=S-01&size=1 as E100",
                "POST /api/inventory/v1/console/stock/adjust as E100 by U1");
    }
}
