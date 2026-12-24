package ai.neargo.shop.invbridge;

import ai.neargo.inventory.api.InventoryError;
import ai.neargo.inventory.api.InventoryException;
import ai.neargo.inventory.client.InventoryClient;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.invbridge.port.ServiceDemandPlanPort;
import ai.neargo.shop.invbridge.port.ServiceExactCalls;
import ai.neargo.shop.invbridge.port.ServiceMaterialCatalogPort;
import ai.neargo.shop.invbridge.port.ServiceProductionPort;
import ai.neargo.shop.invbridge.port.StoreLocations;
import ai.neargo.shop.spi.inventory.InventoryDemandPlanFacts;
import ai.neargo.shop.spi.inventory.InventoryDemandPlanInternalApi;
import ai.neargo.shop.spi.inventory.InventoryDemandPlanPort;
import ai.neargo.shop.spi.inventory.InventoryProductionFacts;
import ai.neargo.shop.spi.inventory.InventoryProductionPort;
import ai.neargo.shop.spi.inventory.InventoryReservationPort.Scope;
import ai.neargo.shop.spi.inventory.MaterialCatalogFacts;
import ai.neargo.shop.spi.inventory.MaterialCatalogQueryPort.MaterialFact;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.when;

/** 远程形态的物料目录 / 精确需求计划 / 生产扣料（TDD-进销存独立服务与多业态 §2.32 AC-32.7～AC-32.9）。 */
class ServiceExactStockPortsTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String DEF = MaterialCatalogFacts.definitionHash("ITM1", "E1", "Flour", "G", 0, "SYNCED");

    private final InventoryClient client = mock(InventoryClient.class);
    private final InventoryClient.Session session = mock(InventoryClient.Session.class);
    private final ServiceExactCalls calls = new ServiceExactCalls(StockFactsTest.provider(client), JSON,
            mock(StoreLocations.class));
    private final ServiceMaterialCatalogPort catalog = new ServiceMaterialCatalogPort(calls);
    private final ServiceDemandPlanPort plans = new ServiceDemandPlanPort(calls);
    private final ServiceProductionPort production = new ServiceProductionPort(calls);

    {
        when(client.owner("E1", null, "SYSTEM:food")).thenReturn(session);
    }

    @Test
    @DisplayName("★★★ AC-32.7：物料目录转服务、按商家开账本；服务回来的定义摘要不对 → 409；本地边界不过不调服务")
    void catalogGoesToServiceAndVerifiesDefinitions() {
        var fact = new MaterialFact("ITM1", "E1", "Flour", "G", 0, "SYNCED", "BASE_ONLY", "INTEGER_ONLY", DEF);
        when(session.materials(eq("batch"), any())).thenReturn(JSON.valueToTree(List.of(fact)));
        assertThat(catalog.getMaterials("E1", List.of("ITM1"))).containsExactly(fact);

        var forged = new MaterialFact("ITM1", "E1", "Sugar", "G", 0, "SYNCED", "BASE_ONLY", "INTEGER_ONLY", DEF);
        when(session.materials(eq("batch"), any())).thenReturn(JSON.valueToTree(List.of(forged)));
        assertThatThrownBy(() -> catalog.getMaterials("E1", List.of("ITM1")))
                .isInstanceOfSatisfying(BizException.class, e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.CONFLICT));

        assertThatThrownBy(() -> catalog.getMaterials("E2", List.of("A", "A"))).isInstanceOf(BizException.class);
        verify(client, never()).owner(eq("E2"), any(), any());
    }

    @Test
    @DisplayName("★★★ AC-32.8：精确计划原样转服务（请求体同内部接口）；缺货等服务错误翻回商城码；非主租户 400")
    void demandPlanForwardsAndTranslates() {
        var plan = plan();
        var receipt = new InventoryDemandPlanPort.Receipt(plan.scope(), plan.planNo(), plan.planHash(), "HELD", 3,
                Instant.parse("2026-12-04T00:00:00Z"), List.of());
        when(session.demandPlan(eq("reserve"), any())).thenReturn(JSON.valueToTree(receipt));
        assertThat(plans.reserve(plan, 600, 3)).isEqualTo(receipt);
        ArgumentCaptor<Object> body = ArgumentCaptor.forClass(Object.class);
        verify(session).demandPlan(eq("reserve"), body.capture());
        assertThat(body.getValue()).isEqualTo(new InventoryDemandPlanInternalApi.Reserve(plan, 600, 3));

        when(session.demandPlan(eq("issue-delta"), any()))
                .thenThrow(InventoryException.of(InventoryError.STOCK_SHORT, "ITM1"));
        assertThatThrownBy(() -> plans.issue(plan.scope(), "OP1", plan.planHash(), "PRODUCTION", List.of()))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.STOCK_SHORT_ITEMS));

        assertThatThrownBy(() -> plans.query(new Scope("OTHER", "E1", "ORD-1")))
                .isInstanceOfSatisfying(BizException.class, e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.BAD_REQUEST));
    }

    @Test
    @DisplayName("★★★ AC-32.9：生产扣料回执的请求摘要必须与本地同；不带计划的小数量本地就回「功能不可用」，不调服务")
    void productionChecksReceiptHash() {
        var command = command(new BigDecimal("2"));
        String hash = InventoryProductionFacts.hash(command);
        var confirmed = new InventoryProductionPort.Receipt("EV1", hash, "CONFIRMED", "OUT1", command.lines(), null,
                null);
        when(session.production(eq("consume"), any())).thenReturn(JSON.valueToTree(confirmed));
        assertThat(production.consume(command)).isEqualTo(confirmed);

        var drifted = new InventoryProductionPort.Receipt("EV1", "0".repeat(64), "CONFIRMED", "OUT1",
                command.lines(), null, null);
        when(session.production(eq("query"), any())).thenReturn(JSON.valueToTree(drifted));
        assertThatThrownBy(() -> production.query(command))
                .isInstanceOfSatisfying(BizException.class, e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.CONFLICT));

        assertThatThrownBy(() -> production.consume(command(new BigDecimal("0.5"))))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.ENTITLEMENT_FEATURE_UNAVAILABLE));
    }

    /**
     * 服务领域那一侧的同一组金值钉在 inventory-domain 的 {@code ExactFactsGoldenTest} 里（同样的输入、同样的四个摘要）。
     * 商城不再依赖进销存实现（TDD-进销存独立服务与多业态 §2.36），两边各自对金值 —— 改了任何一边的算法，两条里必有一条红。
     */
    static final String GOLDEN_DEF = "447411bafc23e3f7bd239b60042cf4fc342e51b3583d9aea37648a1e0eb9fcba";
    static final String GOLDEN_PLAN = "b3604304fb9cf856aef269055a5e33fde7056786dedda23e632c4f68c988c4a1";
    static final String GOLDEN_PRODUCTION = "a16fba69dbcb159affc6b4209b69e6564dbea672b58230c9830dfc5677c81282";
    static final String GOLDEN_PRODUCTION_WITH_PROOF = "138c3bcc9a9f7266afae1251817517124625b1db95115585ef364e559194dba7";

    @Test
    @DisplayName("★★★ 摘要逐位相同：计划摘要、生产请求摘要、物料定义摘要与服务领域钉的同一组金值")
    void hashesMatchTheServiceDomainGolden() {
        var plan = plan();
        assertThat(InventoryDemandPlanFacts.hash(plan)).isEqualTo(GOLDEN_PLAN);
        var withProof = new InventoryProductionPort.Command("E1", "S1", "EV1", "PRODUCTION",
                Instant.parse("2026-12-01T10:00:00.120Z"), command(new BigDecimal("2.50")).lines(),
                new InventoryProductionPort.PlanProof(plan.scope(), plan.planHash(), "C1",
                        List.of(new InventoryProductionPort.SourceLeaf("L1", new BigDecimal("2.50")))));
        assertThat(InventoryProductionFacts.hash(command(new BigDecimal("2")))).isEqualTo(GOLDEN_PRODUCTION);
        assertThat(InventoryProductionFacts.hash(withProof)).isEqualTo(GOLDEN_PRODUCTION_WITH_PROOF);
        assertThat(DEF).isEqualTo(GOLDEN_DEF);
    }

    private static InventoryDemandPlanPort.Plan plan() {
        var scope = new Scope("MAIN", "E1", "ORD-1");
        var branch = new InventoryDemandPlanPort.Branch("C1", "F1", "S1", "RECIPE_MATERIAL", BigDecimal.ONE, "EA",
                List.of(new InventoryDemandPlanPort.Leaf("L1", "ITM1", new BigDecimal("2.50"), "G", DEF)), "R1");
        var draft = new InventoryDemandPlanPort.Plan(scope, "P1", null, List.of(branch));
        return new InventoryDemandPlanPort.Plan(scope, "P1", InventoryDemandPlanFacts.hash(draft), List.of(branch));
    }

    private static InventoryProductionPort.Command command(BigDecimal qty) {
        return new InventoryProductionPort.Command("E1", "S1", "EV1", "PRODUCTION",
                Instant.parse("2026-12-01T10:00:00Z"),
                List.of(new InventoryProductionPort.Line("ITM1", qty, "G", DEF)));
    }
}
