package ai.neargo.inventory.svc;

import ai.neargo.inventory.domain.service.HostRecipeService.Adjustment;
import ai.neargo.inventory.domain.service.HostRecipeService.Line;
import ai.neargo.inventory.domain.support.ExactFacts;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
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
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** TDD-进销存独立服务与多业态 §2.34：配方维护、发布、按时点取生效版本（AC-R1～AC-R8）。 */
@SpringBootTest(properties = {
        "inventory.flyway-locations=classpath:db/inventory-h2",
        "inventory.datasource.url=jdbc:h2:mem:inv_recipe;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
        "inventory.datasource.username=sa",
        "inventory.datasource.password=",
        "inventory.instance.code=TEST",
        "inventory.instance.allowed-systems=SHOP",
        "inventory.admin.token=admin-test-token"})
class RecipeFlowTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String PROFILE = """
            {"schemaVersion":1,"capabilities":[%s],"targetTypes":[],
             "inboundPurposes":[{"code":"PURCHASE","basisRequired":false,"attachmentRequired":false}],
             "outboundPurposes":[{"code":"SALE","requiredTargets":[],"optionalTargets":[],"handover":"NONE"}],
             "gateRefTypes":[],"countReview":{"required":false,"reviewerMustDiffer":false}}""";
    private static final String R = "/api/inventory/v1/recipes";

    @Autowired WebApplicationContext context;
    @Autowired List<FilterRegistrationBean<?>> filters;

    MockMvc mvc;
    String bearer;
    String entity;
    String flour;
    String oil;

    @BeforeEach
    void setUp() throws Exception {
        var builder = MockMvcBuilders.webAppContextSetup(context);
        filters.forEach(f -> builder.addFilters(f.getFilter()));
        mvc = builder.build();
        tenant("\"PRODUCTION\"");
    }

    @Test
    @DisplayName("★★★ AC-R1～R5：建草稿 → 改草稿 → 发布 v1 → 已发布不可改 → 新草稿发布 v2；旧时点仍取 v1，历史倒序")
    void draftPublishAndEffectiveAtInstant() throws Exception {
        JsonNode draft = json(write(post(R), recipe("S1", "SKU-NOODLE", "100")), 200);
        String v1 = draft.get("recipeNo").asString();
        assertThat(draft.get("status").asString()).isEqualTo("DRAFT");
        assertThat(draft.get("versionNo").isNull()).isTrue();
        assertThat(draft.get("recipeCode").asString()).isEqualTo("DEFAULT");
        assertThat(draft.get("lines").get(0).get("materialDefinitionHash").asString())
                .isEqualTo(ExactFacts.definitionHash(flour, entity, "Flour", "G", 0, "SYNCED"));
        assertThat(draft.get("definitionHash").asString()).isEqualTo(expectedHash("100"));

        // 改草稿：摘要跟着变
        JsonNode replaced = json(write(put(R + "/" + v1), definition("120")), 200);
        assertThat(replaced.get("lines").get(0).get("qty").decimalValue()).isEqualByComparingTo("120");
        assertThat(replaced.get("definitionHash").asString()).isEqualTo(expectedHash("120"))
                .isNotEqualTo(draft.get("definitionHash").asString());

        JsonNode published = json(write(post(R + "/" + v1 + "/publish"),
                Map.of("effectiveFrom", "2026-12-01T00:00:00Z")), 200);
        assertThat(published.get("status").asString()).isEqualTo("ACTIVE");
        assertThat(published.get("versionNo").asInt()).isEqualTo(1);
        assertThat(published.get("effectiveFrom").asString()).isEqualTo("2026-12-01T00:00:00Z");

        // 已发布不可改、不可再发布
        write(put(R + "/" + v1), definition("130")).andExpect(status().isConflict());
        write(post(R + "/" + v1 + "/publish"), Map.of()).andExpect(status().isConflict());

        String v2 = json(write(post(R), recipe("S1", "SKU-NOODLE", "150")), 200).get("recipeNo").asString();
        // 起点不晚于上一版：409
        write(post(R + "/" + v2 + "/publish"), Map.of("effectiveFrom", "2026-12-01T00:00:00Z"))
                .andExpect(status().isConflict());
        assertThat(json(write(post(R + "/" + v2 + "/publish"), Map.of("effectiveFrom", "2026-12-03T00:00:00Z")), 200)
                .get("versionNo").asInt()).isEqualTo(2);

        JsonNode before = effective("S1", List.of("SKU-NOODLE", "SKU-NONE"), "2026-12-02T12:00:00Z");
        assertThat(before).hasSize(1);
        assertThat(before.get(0).get("recipeNo").asString()).isEqualTo(v1);
        assertThat(before.get(0).get("effectiveTo").asString()).isEqualTo("2026-12-03T00:00:00Z");
        assertThat(before.get(0).get("lines").get(0).get("qty").decimalValue()).isEqualByComparingTo("120");
        assertThat(before.get(0).get("adjustments")).hasSize(2);
        JsonNode after = effective("S1", List.of("SKU-NOODLE"), "2026-12-04T00:00:00Z");
        assertThat(after.get(0).get("recipeNo").asString()).isEqualTo(v2);
        assertThat(after.get(0).get("definitionHash").asString()).isEqualTo(expectedHash("150"));
        assertThat(effective("S1", List.of("SKU-NOODLE"), "2026-11-30T00:00:00Z")).isEmpty();
        // 不带时点 = 当前
        assertThat(effective("S1", List.of("SKU-NOODLE"), null).get(0).get("versionNo").asInt()).isEqualTo(2);

        JsonNode history = json(mvc.perform(get(R + "?storeNo=S1&skuNo=SKU-NOODLE").header("Authorization", bearer)),
                200);
        assertThat(history).hasSize(2);
        assertThat(history.get(0).get("versionNo").asInt()).isEqualTo(2);
        assertThat(history.get(1).get("versionNo").asInt()).isEqualTo(1);
        assertThat(json(mvc.perform(get(R + "/" + v1).header("Authorization", bearer)), 200)
                .get("versionNo").asInt()).isEqualTo(1);
    }

    @Test
    @DisplayName("★★ AC-R1：同键同参回原结果、同键异参 409；同门店 + SKU 已有草稿 409")
    void idempotentCommands() throws Exception {
        String key = "K-" + UUID.randomUUID();
        JsonNode first = json(write(post(R), recipe("S1", "SKU-RICE", "100"), key), 200);
        JsonNode again = json(write(post(R), recipe("S1", "SKU-RICE", "100"), key), 200);
        assertThat(again.get("recipeNo").asString()).isEqualTo(first.get("recipeNo").asString());
        write(post(R), recipe("S1", "SKU-RICE", "101"), key).andExpect(status().isConflict());
        // 新键：已有草稿
        write(post(R), recipe("S1", "SKU-RICE", "100")).andExpect(status().isConflict());
        // 别的门店 / 别的变体不冲突
        var variant = new HashMap<>(recipe("S1", "SKU-RICE", "100"));
        variant.put("recipeCode", "LARGE");
        write(post(R), variant).andExpect(status().isOk());

        String publishKey = "P-" + UUID.randomUUID();
        String no = first.get("recipeNo").asString();
        JsonNode published = json(write(post(R + "/" + no + "/publish"), Map.of(), publishKey), 200);
        assertThat(json(write(post(R + "/" + no + "/publish"), Map.of(), publishKey), 200))
                .isEqualTo(published);
    }

    @Test
    @DisplayName("★★ AC-R6/R7：选配增减校验；同内容同摘要；物料不在 404、单位不是基本单位 409")
    void adjustmentsAndHash() throws Exception {
        JsonNode s1 = json(write(post(R), recipe("S1", "SKU-SOUP", "80")), 200);
        JsonNode s2 = json(write(post(R), recipe("S2", "SKU-SOUP", "80.000")), 200);
        assertThat(s2.get("definitionHash").asString()).isEqualTo(s1.get("definitionHash").asString());
        JsonNode adjustment = s1.get("adjustments").get(0);
        assertThat(adjustment.get("optionItemNo").asString()).isEqualTo("OPT-LARGE");
        assertThat(adjustment.get("action").asString()).isEqualTo("ADD");
        assertThat(adjustment.get("qty").decimalValue()).isEqualByComparingTo("40");
        assertThat(s1.get("adjustments").get(1).get("qty").isNull()).isTrue();

        var noTarget = definition("80", List.of(Map.of("optionItemNo", "O1", "targetLineNo", "L9", "action", "ADD",
                "qty", 1, "unit", "G")));
        write(put(R + "/" + s1.get("recipeNo").asString()), noTarget).andExpect(status().isBadRequest());
        var removeWithQty = definition("80", List.of(Map.of("optionItemNo", "O1", "targetLineNo", "L1",
                "action", "REMOVE", "qty", 1, "unit", "G")));
        write(put(R + "/" + s1.get("recipeNo").asString()), removeWithQty).andExpect(status().isBadRequest());
        var duplicate = definition("80", List.of(
                Map.of("optionItemNo", "O1", "targetLineNo", "L1", "action", "SET", "qty", 1, "unit", "G"),
                Map.of("optionItemNo", "O1", "targetLineNo", "L1", "action", "ADD", "qty", 1, "unit", "G")));
        write(put(R + "/" + s1.get("recipeNo").asString()), duplicate).andExpect(status().isBadRequest());

        write(post(R), lineOf("S3", "NOPE", "G")).andExpect(status().isNotFound());
        write(post(R), lineOf("S3", flour, "KG")).andExpect(status().isConflict());
    }

    @Test
    @DisplayName("★★ AC-R8：他家业主看不到；没开 PRODUCTION 403")
    void isolation() throws Exception {
        String no = json(write(post(R), recipe("S1", "SKU-TEA", "5")), 200).get("recipeNo").asString();
        write(post(R + "/" + no + "/publish"), Map.of("effectiveFrom", "2026-12-01T00:00:00Z"))
                .andExpect(status().isOk());

        tenant("\"PRODUCTION\"");
        mvc.perform(get(R + "/" + no).header("Authorization", bearer)).andExpect(status().isNotFound());
        assertThat(effective("S1", List.of("SKU-TEA"), "2026-12-02T00:00:00Z")).isEmpty();
        write(put(R + "/" + no), definition("6")).andExpect(status().isNotFound());

        tenant("");
        mvc.perform(get(R + "/" + no).header("Authorization", bearer)).andExpect(status().isForbidden());
        write(post(R), recipe("S1", "SKU-TEA", "5")).andExpect(status().isForbidden());
    }

    // ---------------------------------------------------------------- 夹具

    private Map<String, Object> recipe(String store, String sku, String flourQty) {
        var body = new HashMap<>(definition(flourQty));
        body.put("storeNo", store);
        body.put("skuNo", sku);
        return body;
    }

    private Map<String, Object> definition(String flourQty) {
        return definition(flourQty, List.of(
                Map.of("optionItemNo", "OPT-LARGE", "targetLineNo", "L1", "action", "ADD", "qty", 40, "unit", "G"),
                Map.of("optionItemNo", "OPT-NO-OIL", "targetLineNo", "L2", "action", "REMOVE", "unit", "G")));
    }

    private Map<String, Object> definition(String flourQty, List<Map<String, Object>> adjustments) {
        return Map.of("yieldQty", 1, "yieldUnit", "EA",
                "lines", List.of(
                        Map.of("lineNo", "L1", "itemRef", flour, "qty", new BigDecimal(flourQty), "unit", "G",
                                "lossRate", new BigDecimal("0.05")),
                        Map.of("lineNo", "L2", "itemRef", oil, "qty", 10, "unit", "G", "lossRate", 0)),
                "adjustments", adjustments);
    }

    private Map<String, Object> lineOf(String store, String item, String unit) {
        return Map.of("storeNo", store, "skuNo", "SKU-X", "yieldQty", 1, "yieldUnit", "EA",
                "lines", List.of(Map.of("lineNo", "L1", "itemRef", item, "qty", 1, "unit", unit, "lossRate", 0)));
    }

    private String expectedHash(String flourQty) {
        return ExactFacts.recipeHash("SKU-NOODLE", "DEFAULT", BigDecimal.ONE, "EA",
                List.of(new Line("L1", flour, new BigDecimal(flourQty), "G", new BigDecimal("0.05"),
                                ExactFacts.definitionHash(flour, entity, "Flour", "G", 0, "SYNCED")),
                        new Line("L2", oil, BigDecimal.TEN, "G", BigDecimal.ZERO,
                                ExactFacts.definitionHash(oil, entity, "Oil", "G", 0, "SYNCED"))),
                List.of(new Adjustment("OPT-LARGE", "L1", "ADD", new BigDecimal("40"), "G", null),
                        new Adjustment("OPT-NO-OIL", "L2", "REMOVE", null, "G", null)));
    }

    private JsonNode effective(String store, List<String> skus, String at) throws Exception {
        var body = new HashMap<String, Object>(Map.of("storeNo", store, "skuNos", skus));
        if (at != null) {
            body.put("at", at);
        }
        return json(mvc.perform(post(R + "/effective").contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", bearer).content(JSON.writeValueAsString(body))), 200);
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
        flour = material("MAT-FLOUR", "Flour");
        oil = material("MAT-OIL", "Oil");
    }

    private String material(String ref, String name) throws Exception {
        write(put("/api/inventory/v1/items/by-ref/" + ref), Map.of("name", name, "baseUom", "G"))
                .andExpect(status().isOk());
        return JSON.readTree(body(mvc.perform(get("/api/inventory/v1/console/stock/item-by-sku?skuNo=" + ref)
                .header("Authorization", bearer)).andExpect(status().isOk()).andReturn())).get("itemId").asString();
    }

    private ResultActions write(MockHttpServletRequestBuilder req, Object body) throws Exception {
        return write(req, body, "K-" + UUID.randomUUID());
    }

    private ResultActions write(MockHttpServletRequestBuilder req, Object body, String key) throws Exception {
        return mvc.perform(req.contentType(MediaType.APPLICATION_JSON).content(JSON.writeValueAsString(body))
                .header("Authorization", bearer).header("Idempotency-Key", key).header("X-Inventory-Actor", "SYSTEM"));
    }

    private ResultActions admin(MockHttpServletRequestBuilder req) throws Exception {
        return mvc.perform(req.contentType(MediaType.APPLICATION_JSON)
                .header("X-Inventory-Admin-Token", "admin-test-token").header("X-Inventory-Actor", "OPS:test"));
    }

    private static JsonNode json(ResultActions r, int expected) throws Exception {
        MvcResult result = r.andReturn();
        assertThat(result.getResponse().getStatus()).as(body(result)).isEqualTo(expected);
        return JSON.readTree(body(result));
    }

    private static String body(MvcResult r) throws Exception {
        return r.getResponse().getContentAsString();
    }
}
