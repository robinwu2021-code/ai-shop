package ai.neargo.inventory.svc;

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

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** TDD-进销存独立服务与多业态 §2.28：宿主按物料号改物料状态（AC-64～AC-68）。 */
@SpringBootTest(properties = {
        "inventory.flyway-locations=classpath:db/inventory-h2",
        "inventory.datasource.url=jdbc:h2:mem:inv_item_state;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
        "inventory.datasource.username=sa",
        "inventory.datasource.password=",
        "inventory.instance.code=TEST",
        "inventory.instance.allowed-systems=SHOP",
        "inventory.admin.token=admin-test-token"})
class ItemStateFlowTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String PROFILE = """
            {"schemaVersion":1,"capabilities":[],"targetTypes":[],
             "inboundPurposes":[{"code":"PURCHASE","basisRequired":false,"attachmentRequired":false}],
             "outboundPurposes":[{"code":"SALE","requiredTargets":[],"optionalTargets":[],"handover":"NONE"}],
             "gateRefTypes":[],"countReview":{"required":false,"reviewerMustDiffer":false}}""";

    @Autowired WebApplicationContext context;
    @Autowired List<FilterRegistrationBean<?>> filters;

    MockMvc mvc;
    String bearer;

    @BeforeEach
    void setUp() throws Exception {
        var builder = MockMvcBuilders.webAppContextSetup(context);
        filters.forEach(f -> builder.addFilters(f.getFilter()));
        mvc = builder.build();
        tenant();
        for (String sku : List.of("SKU-STOCKED", "SKU-EMPTY")) {
            write(put("/api/inventory/v1/items/by-ref/" + sku).content("{\"name\":\"" + sku + "\"}"), null)
                    .andExpect(status().isOk());
        }
        String in = field(write(post("/api/inventory/v1/console/docs/inbounds?storeRef=S1").content(
                "{\"sourceType\":\"PURCHASE\",\"lines\":[{\"itemId\":\"%s\",\"qty\":3,\"unitCostMinor\":100}]}"
                        .formatted(item("SKU-STOCKED").get("itemId").asString())), null), "no");
        write(post("/api/inventory/v1/console/docs/inbounds/" + in + "/post"), null).andExpect(status().isOk());
    }

    @Test
    @DisplayName("★★★ AC-65/67：退役记接位者，有数留 ACTIVE、空的归档；空则归档不碰有数的")
    void retireAndArchiveIfEmpty() throws Exception {
        JsonNode r = state("SKU-STOCKED", "RETIRE", "SKU-NEW", null);
        assertThat(r.get("found").asBoolean()).isTrue();
        assertThat(r.get("status").asString()).isEqualTo("ACTIVE");
        assertThat(state("SKU-EMPTY", "RETIRE", null, null).get("status").asString()).isEqualTo("ARCHIVED");

        assertThat(state("SKU-STOCKED", "ARCHIVE_IF_EMPTY", null, null).get("status").asString()).isEqualTo("ACTIVE");
    }

    @Test
    @DisplayName("★★★ AC-64/66/68：在售标记、启停；没有的物料 found=false；同键重放只执行一次")
    void onSaleActivateAndReplay() throws Exception {
        assertThat(state("SKU-EMPTY", "OFF_SALE", null, null).get("found").asBoolean()).isTrue();
        assertThat(state("SKU-EMPTY", "DEACTIVATE", null, null).get("status").asString()).isEqualTo("ARCHIVED");
        assertThat(itemStatus("SKU-EMPTY")).isEqualTo("ARCHIVED");
        assertThat(state("SKU-EMPTY", "ACTIVATE", null, null).get("status").asString()).isEqualTo("ACTIVE");

        assertThat(state("NOPE", "RETIRE", null, null).get("found").asBoolean()).isFalse();

        String key = "retire-" + UUID.randomUUID();
        assertThat(state("SKU-EMPTY", "DEACTIVATE", null, key).get("status").asString()).isEqualTo("ARCHIVED");
        state("SKU-EMPTY", "ACTIVATE", null, null);
        // 同键重放回放首次结果，不再执行（物料保持 ACTIVE）
        assertThat(state("SKU-EMPTY", "DEACTIVATE", null, key).get("status").asString()).isEqualTo("ARCHIVED");
        assertThat(itemStatus("SKU-EMPTY")).isEqualTo("ACTIVE");
    }

    private JsonNode state(String sku, String action, String succeededBy, String key) throws Exception {
        String body = succeededBy == null ? "{\"action\":\"%s\"}".formatted(action)
                : "{\"action\":\"%s\",\"succeededBy\":\"%s\"}".formatted(action, succeededBy);
        return JSON.readTree(body(write(post("/api/inventory/v1/items/by-ref/" + sku + "/state").content(body), key)
                .andExpect(status().isOk()).andReturn()));
    }

    private String itemStatus(String sku) throws Exception {
        for (JsonNode i : JSON.readTree(body(read("/api/inventory/v1/items")))) {
            if (sku.equals(i.get("externalRef").asString())) {
                return i.get("status").asString();
            }
        }
        return null;
    }

    private JsonNode item(String sku) throws Exception {
        return JSON.readTree(body(read("/api/inventory/v1/console/stock/item-by-sku?skuNo=" + sku)));
    }

    private void tenant() throws Exception {
        String owner = JSON.readTree(body(admin(post("/api/inventory/admin/v1/owners").content(
                "{\"systemCode\":\"SHOP\",\"externalRef\":\"" + UUID.randomUUID() + "\",\"name\":\"n\"}"))
                .andExpect(status().isOk()).andReturn())).get("ownerId").asString();
        admin(put("/api/inventory/admin/v1/owners/" + owner + "/profile")
                .content("{\"profile\":" + PROFILE + ",\"reason\":\"init\"}")).andExpect(status().isOk());
        JsonNode issued = JSON.readTree(body(admin(post("/api/inventory/admin/v1/owners/" + owner + "/credentials")
                .content("{\"name\":\"t\"}")).andExpect(status().isOk()).andReturn()));
        bearer = "Bearer " + issued.get("appKey").asString() + ":" + issued.get("appSecret").asString();
    }

    private ResultActions write(MockHttpServletRequestBuilder req, String key) throws Exception {
        return mvc.perform(req.contentType(MediaType.APPLICATION_JSON).header("Authorization", bearer)
                .header("Idempotency-Key", key == null ? "K-" + UUID.randomUUID() : key)
                .header("X-Inventory-Actor", "SYSTEM"));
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
