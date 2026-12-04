package ai.neargo.inventory.domain.support;

import ai.neargo.inventory.domain.service.HostDemandPlanService;
import ai.neargo.inventory.domain.service.HostProductionService;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 精确扣料三个摘要的金值（计划、生产请求、物料定义）。商城一侧的同一组金值在
 * shop-app {@code ServiceExactStockPortsTest}：商城不再依赖进销存实现（TDD-进销存独立服务与多业态 §2.36），
 * 两边各自对金值 —— 改了任何一边的算法，两条里必有一条红。输入是商城按自己的类型序列化出来的 JSON。
 */
class ExactFactsGoldenTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String PLAN = "{\"scope\":{\"tenantNo\":\"MAIN\",\"entityNo\":\"E1\",\"externalRef\":\"ORD-1\"},\"planNo\":\"P1\",\"planHash\":\"b3604304fb9cf856aef269055a5e33fde7056786dedda23e632c4f68c988c4a1\",\"branches\":[{\"sourceComponentRef\":\"C1\",\"fulfillmentRef\":\"F1\",\"storeNo\":\"S1\",\"kind\":\"RECIPE_MATERIAL\",\"quantity\":1,\"unit\":\"EA\",\"leaves\":[{\"leafRef\":\"L1\",\"itemRef\":\"ITM1\",\"quantity\":2.50,\"unit\":\"G\",\"definitionHash\":\"447411bafc23e3f7bd239b60042cf4fc342e51b3583d9aea37648a1e0eb9fcba\"}],\"recipeRevisionNo\":\"R1\"}]}";
    private static final String PRODUCTION = "{\"entityNo\":\"E1\",\"storeNo\":\"S1\",\"eventNo\":\"EV1\",\"purpose\":\"PRODUCTION\",\"occurredAt\":\"2026-12-01T10:00:00Z\",\"lines\":[{\"itemRef\":\"ITM1\",\"quantity\":2,\"unit\":\"G\",\"definitionHash\":\"447411bafc23e3f7bd239b60042cf4fc342e51b3583d9aea37648a1e0eb9fcba\"}]}";
    private static final String PRODUCTION_WITH_PROOF = "{\"entityNo\":\"E1\",\"storeNo\":\"S1\",\"eventNo\":\"EV1\",\"purpose\":\"PRODUCTION\",\"occurredAt\":\"2026-12-01T10:00:00.120Z\",\"lines\":[{\"itemRef\":\"ITM1\",\"quantity\":2.50,\"unit\":\"G\",\"definitionHash\":\"447411bafc23e3f7bd239b60042cf4fc342e51b3583d9aea37648a1e0eb9fcba\"}],\"planProof\":{\"scope\":{\"tenantNo\":\"MAIN\",\"entityNo\":\"E1\",\"externalRef\":\"ORD-1\"},\"planHash\":\"b3604304fb9cf856aef269055a5e33fde7056786dedda23e632c4f68c988c4a1\",\"sourceComponentRef\":\"C1\",\"leaves\":[{\"leafRef\":\"L1\",\"quantity\":2.50}]}}";

    @Test
    void hashesMatchTheShopGolden() {
        assertThat(ExactFacts.planHash(JSON.readValue(PLAN, HostDemandPlanService.Plan.class)))
                .isEqualTo("b3604304fb9cf856aef269055a5e33fde7056786dedda23e632c4f68c988c4a1");
        assertThat(ExactFacts.productionHash(JSON.readValue(PRODUCTION, HostProductionService.Command.class)))
                .isEqualTo("a16fba69dbcb159affc6b4209b69e6564dbea672b58230c9830dfc5677c81282");
        assertThat(ExactFacts.productionHash(JSON.readValue(PRODUCTION_WITH_PROOF, HostProductionService.Command.class)))
                .isEqualTo("138c3bcc9a9f7266afae1251817517124625b1db95115585ef364e559194dba7");
        assertThat(ExactFacts.definitionHash("ITM1", "E1", "Flour", "G", 0, "SYNCED"))
                .isEqualTo("447411bafc23e3f7bd239b60042cf4fc342e51b3583d9aea37648a1e0eb9fcba");
    }
}
