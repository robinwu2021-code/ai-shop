package ai.neargo.shop.inventory.api.biz;

import ai.neargo.shop.inventory.api.GatewayFixture;
import ai.neargo.shop.inventory.integration.InventoryGateway;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** 商家后台报表、导出、供应商（TDD-进销存独立服务与多业态 §2.36）：经 InventoryGateway 转发到服务。 */
class BizCatalogControllersRoutingTest {

    @Test
    void reportsExportAndSuppliersGoToTheService() {
        List<String> sent = new ArrayList<>();
        InventoryGateway gateway = GatewayFixture.gateway(GatewayFixture.recording(sent,
                path -> path.endsWith("/export") ? "doc,qty\nIN1,3"
                        : path.endsWith("/suppliers") ? "{\"supplierNo\":\"SUP1\"}" : "[]"));
        BizStockReportController report = new BizStockReportController(gateway);
        BizSupplierController supplier = new BizSupplierController(gateway);

        assertThat(new String(report.export("ledger").getBody(), StandardCharsets.UTF_8)).isEqualTo("doc,qty\nIN1,3");
        report.ranking("slow", 7, 5);
        assertThat(supplier.create(new BizSupplierController.SupplierReq("茶园", null, null, null, null, null))
                .supplierNo()).isEqualTo("SUP1");
        assertThat(sent).containsExactly(
                "GET /api/inventory/v1/console/export?type=ledger&storeRef=S-01 as E100",
                "GET /api/inventory/v1/console/report/ranking?type=slow&days=7&limit=5&storeRef=S-01 as E100",
                "POST /api/inventory/v1/console/suppliers as E100 by U1");
    }
}
