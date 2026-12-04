package ai.neargo.inventory.svc;

import ai.neargo.inventory.domain.service.HostDemandPlanService.Branch;
import ai.neargo.inventory.domain.service.HostDemandPlanService.Leaf;
import ai.neargo.inventory.domain.service.HostDemandPlanService.Plan;
import ai.neargo.inventory.domain.service.HostDemandPlanService.Scope;
import ai.neargo.inventory.domain.service.HostProductionService.Command;
import ai.neargo.inventory.domain.service.HostProductionService.Line;
import ai.neargo.inventory.domain.service.HostProductionService.PlanProof;
import ai.neargo.inventory.domain.service.HostProductionService.SourceLeaf;
import ai.neargo.inventory.domain.support.ExactFacts;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import javax.sql.DataSource;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** TDD-进销存独立服务与多业态 §2.32：物料目录、精确需求计划、生产扣料（AC-32.1～AC-32.6）。 */
@SpringBootTest(properties = {
        "inventory.flyway-locations=classpath:db/inventory-h2",
        "inventory.datasource.url=jdbc:h2:mem:inv_exact_stock;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
        "inventory.datasource.username=sa",
        "inventory.datasource.password=",
        "inventory.instance.code=TEST",
        "inventory.instance.allowed-systems=SHOP",
        "inventory.admin.token=admin-test-token"})
class ExactStockFlowTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String PROFILE = """
            {"schemaVersion":1,"capabilities":[%s],"targetTypes":[],
             "inboundPurposes":[{"code":"PURCHASE","basisRequired":false,"attachmentRequired":false}],
             "outboundPurposes":[{"code":"SALE","requiredTargets":[],"optionalTargets":[],"handover":"NONE"}],
             "gateRefTypes":[],"countReview":{"required":false,"reviewerMustDiffer":false}}""";

    @Autowired WebApplicationContext context;
    @Autowired @Qualifier("invDataSource") DataSource invDataSource;
    @Autowired List<FilterRegistrationBean<?>> filters;

    MockMvc mvc;
    String bearer;
    String entity;
    String material;

    @BeforeEach
    void setUp() throws Exception {
        var builder = MockMvcBuilders.webAppContextSetup(context);
        filters.forEach(f -> builder.addFilters(f.getFilter()));
        mvc = builder.build();
        tenant("\"PRODUCTION\"");
        write(put("/api/inventory/v1/items/by-ref/MAT-FLOUR").content("{\"name\":\"Flour\",\"baseUom\":\"G\"}"))
                .andExpect(status().isOk());
        material = JSON.readTree(body(read("/api/inventory/v1/console/stock/item-by-sku?skuNo=MAT-FLOUR")))
                .get("itemId").asString();
        String in = field(write(post("/api/inventory/v1/console/docs/inbounds?storeRef=S1").content(
                "{\"sourceType\":\"PURCHASE\",\"lines\":[{\"itemId\":\"%s\",\"qty\":10,\"unitCostMinor\":5}]}"
                        .formatted(material))), "no");
        write(post("/api/inventory/v1/console/docs/inbounds/" + in + "/post")).andExpect(status().isOk());
    }

    @Test
    @DisplayName("★★★ AC-32.1：物料目录按物料号取定义、按 SKU 取物料与门店在库；没有库位的门店 403")
    void catalog() throws Exception {
        JsonNode facts = call("materials/batch", Map.of("entityNo", entity, "itemIds", List.of(material, "NOPE")));
        assertThat(facts).hasSize(1);
        assertThat(facts.get(0).get("definitionHash").asString())
                .isEqualTo(ExactFacts.definitionHash(material, entity, "Flour", "G", 0, "SYNCED"));
        assertThat(facts.get(0).get("postingSupport").asString()).isEqualTo("INTEGER_ONLY");

        JsonNode skus = call("materials/by-sku", Map.of("entityNo", entity, "storeNo", "S1",
                "skuNos", List.of("MAT-FLOUR", "NOPE")));
        assertThat(skus).hasSize(1);
        assertThat(skus.get(0).get("material").get("itemId").asString()).isEqualTo(material);
        assertThat(skus.get(0).get("stock").get("onHand").decimalValue()).isEqualByComparingTo("10");

        send("materials/by-sku", Map.of("entityNo", entity, "storeNo", "S-NONE", "skuNos", List.of("MAT-FLOUR")))
                .andExpect(status().isForbidden());
        // 拿本业主凭证报别家商家号：403
        send("materials/batch", Map.of("entityNo", "OTHER", "itemIds", List.of(material)))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("★★★ AC-32.2/32.3/32.4：计划预留 → 受理 → 生产扣料按计划叶子出库；同事件重放回原回执、异内容 409；冲回回补")
    void planReserveProduceReverse() throws Exception {
        Scope scope = new Scope("MAIN", entity, "ORD-1");
        Plan plan = plan(scope);
        JsonNode held = call("demand-plans/reserve", Map.of("plan", plan, "ttlSeconds", 600, "lifecycleVersion", 3));
        assertThat(held.get("status").asString()).isEqualTo("HELD");
        assertThat(onHandReserved()).containsExactly(10, 4);
        // 同计划重放：不重复占货
        call("demand-plans/reserve", Map.of("plan", plan, "ttlSeconds", 600, "lifecycleVersion", 3));
        assertThat(onHandReserved()).containsExactly(10, 4);

        assertThat(call("demand-plans/accept-unpaid", Map.of("scope", scope)).get("status").asString())
                .isEqualTo("ACCEPTED_UNPAID");

        Command produce = produce(scope, plan.planHash(), "EV-1", "3");
        JsonNode receipt = call("production/consume", produce);
        assertThat(receipt.get("status").asString()).isEqualTo("CONFIRMED");
        assertThat(receipt.get("requestHash").asString()).isEqualTo(ExactFacts.productionHash(produce));
        assertThat(receipt.get("issuedLines").get(0).get("quantity").decimalValue()).isEqualByComparingTo("3");
        assertThat(onHandReserved()).containsExactly(7, 1);

        // 同事件同内容：回原回执、不再扣
        assertThat(call("production/consume", produce)).isEqualTo(receipt);
        assertThat(call("production/query", produce)).isEqualTo(receipt);
        assertThat(onHandReserved()).containsExactly(7, 1);
        // 同事件异内容：409
        send("production/consume", produce(scope, plan.planHash(), "EV-1", "2")).andExpect(status().isConflict());

        JsonNode progress = call("demand-plans/query", Map.of("scope", scope));
        assertThat(progress.get("lines").get(0).get("issuedQty").decimalValue()).isEqualByComparingTo("3");

        var reverse = Map.of("original", produce, "reverseEventNo", "REV-1", "reason", "remade");
        assertThat(call("production/reverse", reverse).get("status").asString()).isEqualTo("REVERSED");
        assertThat(call("production/reverse", reverse).get("status").asString()).isEqualTo("REVERSED");
        assertThat(onHandReserved()).containsExactly(10, 4);
    }

    @Test
    @DisplayName("★★★ §2.35 AC-35.1/35.2/35.3：报损冲回不回库存、不回计划，记一张带原因码与操作人的报损出库单；RESALE 照常回补；处置不合法 400")
    void lossReverseKeepsStockOut() throws Exception {
        Scope scope = new Scope("MAIN", entity, "ORD-L");
        Plan plan = plan(scope);
        call("demand-plans/reserve", Map.of("plan", plan, "ttlSeconds", 600, "lifecycleVersion", 3));
        call("demand-plans/accept-unpaid", Map.of("scope", scope));
        Command produce = produce(scope, plan.planHash(), "EV-L", "3");
        call("production/consume", produce);
        assertThat(onHandReserved()).containsExactly(7, 1);

        // 报损要说出原因码与操作人；不认识的处置也拒
        send("production/reverse", Map.of("original", produce, "reverseEventNo", "REV-L", "reason", "returned",
                "disposition", "LOSS")).andExpect(status().isBadRequest());
        send("production/reverse", Map.of("original", produce, "reverseEventNo", "REV-L", "reason", "returned",
                "disposition", "BURN")).andExpect(status().isBadRequest());

        var loss = Map.of("original", produce, "reverseEventNo", "REV-L", "reason", "returned",
                "disposition", "LOSS", "reasonCode", "DISH_RETURNED", "actorNo", "STAFF:E1");
        assertThat(call("production/reverse", loss).get("status").asString()).isEqualTo("REVERSED");
        // 原料已报废：在手与预留都不回，计划进度不回
        assertThat(onHandReserved()).containsExactly(7, 1);
        assertThat(call("demand-plans/query", Map.of("scope", scope)).get("lines").get(0).get("issuedQty")
                .decimalValue()).isEqualByComparingTo("3");
        // 同键重放回原回执；同键改成 RESALE 冲突
        assertThat(call("production/reverse", loss).get("status").asString()).isEqualTo("REVERSED");
        send("production/reverse", Map.of("original", produce, "reverseEventNo", "REV-L", "reason", "returned",
                "disposition", "RESALE")).andExpect(status().isConflict());
        assertThat(onHandReserved()).containsExactly(7, 1);

        // 报损出库单：一张，原因码、操作人、数量都在
        var scrap = new JdbcTemplate(invDataSource).queryForList(
                "SELECT operator, total_qty FROM inv_outbound_order WHERE purpose = 'SCRAP' AND reason_code = ?",
                "DISH_RETURNED");
        assertThat(scrap).hasSize(1);
        assertThat(scrap.getFirst().get("operator")).isEqualTo("STAFF:E1");
        assertThat(new BigDecimal(scrap.getFirst().get("total_qty").toString())).isEqualByComparingTo("3");
    }

    @Test
    @DisplayName("★★ §2.35 AC-35.2：RESALE 与不带处置一样，原料回库存")
    void resaleReverseRestores() throws Exception {
        Scope scope = new Scope("MAIN", entity, "ORD-R");
        Plan plan = plan(scope);
        call("demand-plans/reserve", Map.of("plan", plan, "ttlSeconds", 600, "lifecycleVersion", 3));
        call("demand-plans/accept-unpaid", Map.of("scope", scope));
        Command produce = produce(scope, plan.planHash(), "EV-R", "3");
        call("production/consume", produce);
        call("production/reverse", Map.of("original", produce, "reverseEventNo", "REV-R", "reason", "remade",
                "disposition", "RESALE"));
        assertThat(onHandReserved()).containsExactly(10, 4);
    }

    @Test
    @DisplayName("★★ AC-32.5：不带计划的扣料直接过一张生产出库单；同事件幂等；没过账的事件查询回 ABSENT")
    void directProduction() throws Exception {
        Command c = new Command(entity, "S1", "EV-D", "PRODUCTION", Instant.parse("2026-12-01T10:00:00Z"),
                List.of(new Line(material, new BigDecimal("2"), "G", hash())), null);
        JsonNode first = call("production/consume", c);
        assertThat(first.get("status").asString()).isEqualTo("CONFIRMED");
        assertThat(first.get("documentNo").asString()).isNotBlank();
        assertThat(call("production/consume", c).get("documentNo").asString())
                .isEqualTo(first.get("documentNo").asString());
        assertThat(onHandReserved()).containsExactly(8, 0);

        Command other = new Command(entity, "S1", "EV-NONE", "PRODUCTION", c.occurredAt(), c.lines(), null);
        assertThat(call("production/query", other).get("status").asString()).isEqualTo("ABSENT");
    }

    @Test
    @DisplayName("★★ AC-32.6：没开 PRODUCTION 能力包的业主计划与扣料 403；撤回未到的计划留墓碑")
    void capabilityAndWithdraw() throws Exception {
        Scope scope = new Scope("MAIN", entity, "ORD-W");
        Plan plan = plan(scope);
        JsonNode withdrawn = call("demand-plans/withdraw",
                Map.of("plan", plan, "operationRef", "W-1", "lifecycleVersion", 3));
        assertThat(withdrawn.get("status").asString()).isEqualTo("WITHDRAWN_ABSENT");
        // 迟到的预留不再占货：回墓碑状态
        assertThat(call("demand-plans/reserve", Map.of("plan", plan, "ttlSeconds", 600, "lifecycleVersion", 3))
                .get("status").asString()).isEqualTo("WITHDRAWN");
        assertThat(onHandReserved()).containsExactly(10, 0);

        tenant("");
        send("demand-plans/query", Map.of("scope", new Scope("MAIN", entity, "ORD-X")))
                .andExpect(status().isForbidden());
    }

    private Plan plan(Scope scope) {
        var leaf = new Leaf("L1", material, new BigDecimal("4"), "G", hash(), null, null);
        var draft = new Plan(scope, "P-" + scope.externalRef(), null,
                List.of(new Branch("C1", "F1", "S1", "RECIPE_MATERIAL", BigDecimal.ONE, "EA", List.of(leaf), "R1")));
        return new Plan(scope, draft.planNo(), ExactFacts.planHash(draft), draft.branches());
    }

    private Command produce(Scope scope, String planHash, String event, String qty) {
        return new Command(entity, "S1", event, "PRODUCTION", Instant.parse("2026-12-01T10:00:00Z"),
                List.of(new Line(material, new BigDecimal(qty), "G", hash())),
                new PlanProof(scope, planHash, "C1", List.of(new SourceLeaf("L1", new BigDecimal(qty)))));
    }

    private String hash() {
        return ExactFacts.definitionHash(material, entity, "Flour", "G", 0, "SYNCED");
    }

    private List<Integer> onHandReserved() throws Exception {
        JsonNode rows = JSON.readTree(body(read("/api/inventory/v1/stock-at?storeRef=S1&itemRefs=MAT-FLOUR")));
        return List.of(rows.get(0).get("onHand").asInt(), rows.get(0).get("reserved").asInt());
    }

    private JsonNode call(String path, Object body) throws Exception {
        return JSON.readTree(body(send(path, body).andExpect(status().isOk()).andReturn()));
    }

    private ResultActions send(String path, Object body) throws Exception {
        return write(post("/api/inventory/v1/" + path).content(JSON.writeValueAsString(body)));
    }

    private void tenant(String capabilities) throws Exception {
        entity = "E" + UUID.randomUUID().toString().substring(0, 8);
        String owner = JSON.readTree(body(admin(post("/api/inventory/admin/v1/owners").content(
                "{\"systemCode\":\"SHOP\",\"externalRef\":\"" + entity + "\",\"name\":\"n\"}"))
                .andExpect(status().isOk()).andReturn())).get("ownerId").asString();
        admin(put("/api/inventory/admin/v1/owners/" + owner + "/profile")
                .content("{\"profile\":" + PROFILE.formatted(capabilities) + ",\"reason\":\"init\"}"))
                .andExpect(status().isOk());
        JsonNode issued = JSON.readTree(body(admin(post("/api/inventory/admin/v1/owners/" + owner + "/credentials")
                .content("{\"name\":\"t\"}")).andExpect(status().isOk()).andReturn()));
        bearer = "Bearer " + issued.get("appKey").asString() + ":" + issued.get("appSecret").asString();
    }

    private ResultActions write(MockHttpServletRequestBuilder req) throws Exception {
        return mvc.perform(req.contentType(MediaType.APPLICATION_JSON).header("Authorization", bearer)
                .header("Idempotency-Key", "K-" + UUID.randomUUID()).header("X-Inventory-Actor", "SYSTEM"));
    }

    private MvcResult read(String url) throws Exception {
        return mvc.perform(get(url).header("Authorization", bearer)).andExpect(status().isOk()).andReturn();
    }

    private ResultActions admin(MockHttpServletRequestBuilder req) throws Exception {
        return mvc.perform(req.contentType(MediaType.APPLICATION_JSON)
                .header("X-Inventory-Admin-Token", "admin-test-token").header("X-Inventory-Actor", "OPS:test"));
    }

    private static String field(ResultActions r, String name) throws Exception {
        return JSON.readTree(body(r.andExpect(status().isOk()).andReturn())).get(name).asString();
    }

    private static String body(MvcResult r) throws Exception {
        return r.getResponse().getContentAsString();
    }
}
