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

/** TDD-进销存独立服务与多业态 §2.26：线下卖出 / 当天列表 / 撤销走服务（AC-57～AC-60）。 */
@SpringBootTest(properties = {
        "inventory.flyway-locations=classpath:db/inventory-h2",
        "inventory.datasource.url=jdbc:h2:mem:inv_offline;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
        "inventory.datasource.username=sa",
        "inventory.datasource.password=",
        "inventory.instance.code=TEST",
        "inventory.instance.allowed-systems=SHOP",
        "inventory.admin.token=admin-test-token"})
class OfflineSaleFlowTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String BASE = "/api/inventory/v1/console/docs/offline-sales";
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
        write(put("/api/inventory/v1/items/by-ref/SKU-RICE").content("{\"name\":\"米 · 5斤\"}"), null)
                .andExpect(status().isOk());
        // 门店 S1 进 10 件：经 console 入库，库位按门店号建
        String in = field(write(post("/api/inventory/v1/console/docs/inbounds?storeRef=S1").content(
                "{\"sourceType\":\"PURCHASE\",\"lines\":[{\"itemId\":\"%s\",\"qty\":10,\"unitCostMinor\":100}]}".formatted(itemId("SKU-RICE"))),
                null), "no");
        write(post("/api/inventory/v1/console/docs/inbounds/" + in + "/post"), null).andExpect(status().isOk());
    }

    @Test
    @DisplayName("★★★ AC-57/59/60：卖出按门店扣、当天列表带行、撤销加回且只能撤一次")
    void sellListRevoke() throws Exception {
        String doc = field(write(post(BASE + "?storeRef=S1").content(
                "{\"lines\":[{\"skuNo\":\"SKU-RICE\",\"qty\":3}],\"remark\":\"柜台\"}"), null), "no");
        assertThat(onHand()).isEqualTo(7);

        JsonNode rows = JSON.readTree(body(read(BASE + "?storeRef=S1")));
        assertThat(rows).hasSize(1);
        assertThat(rows.get(0).get("docNo").asString()).isEqualTo(doc);
        assertThat(rows.get(0).get("totalQty").asInt()).isEqualTo(3);
        assertThat(rows.get(0).get("revoked").asBoolean()).isFalse();
        assertThat(rows.get(0).get("items").get(0).get("skuNo").asString()).isEqualTo("SKU-RICE");
        assertThat(rows.get(0).get("items").get(0).get("qty").asInt()).isEqualTo(3);
        assertThat(JSON.readTree(body(read(BASE + "?storeRef=S2")))).isEmpty();

        // 别的门店撤不了
        write(post(BASE + "/" + doc + "/revoke?storeRef=S2"), null).andExpect(status().isNotFound());
        write(post(BASE + "/" + doc + "/revoke?storeRef=S1"), null).andExpect(status().isOk());
        assertThat(onHand()).isEqualTo(10);
        assertThat(JSON.readTree(body(read(BASE + "?storeRef=S1"))).get(0).get("revoked").asBoolean()).isTrue();
        write(post(BASE + "/" + doc + "/revoke?storeRef=S1"), null).andExpect(status().isBadRequest());
        assertThat(onHand()).isEqualTo(10);
    }

    @Test
    @DisplayName("★★★ AC-58：同一个幂等键重放只扣一次、回同一单号；同键换内容冲突")
    void sameKeyDeductsOnce() throws Exception {
        String key = "pos-" + UUID.randomUUID();
        String body = "{\"lines\":[{\"skuNo\":\"SKU-RICE\",\"qty\":2}]}";
        String first = field(write(post(BASE + "?storeRef=S1").content(body), key), "no");
        String again = field(write(post(BASE + "?storeRef=S1").content(body), key), "no");
        assertThat(again).isEqualTo(first);
        assertThat(onHand()).isEqualTo(8);
        write(post(BASE + "?storeRef=S1").content("{\"lines\":[{\"skuNo\":\"SKU-RICE\",\"qty\":5}]}"), key)
                .andExpect(status().isConflict());
        assertThat(onHand()).isEqualTo(8);
    }

    @Test
    @DisplayName("★★ AC-57：有一行 SKU 在服务上没账 → 404，整单不扣")
    void unknownSkuDeductsNothing() throws Exception {
        write(post(BASE + "?storeRef=S1").content(
                "{\"lines\":[{\"skuNo\":\"SKU-RICE\",\"qty\":1},{\"skuNo\":\"NOPE\",\"qty\":1}]}"), null)
                .andExpect(status().isNotFound());
        assertThat(onHand()).isEqualTo(10);
    }

    @Test
    @DisplayName("★★★ §2.29 AC-69/70：卖出过账进事件流（带 SKU 号）；按门店问数落到出货库位")
    void postingReachesFeedAndStockAt() throws Exception {
        String doc = field(write(post(BASE + "?storeRef=S1").content(
                "{\"lines\":[{\"skuNo\":\"SKU-RICE\",\"qty\":2}]}"), null), "no");

        JsonNode events = JSON.readTree(body(read("/api/inventory/v1/events?limit=100"))).get("events");
        JsonNode sale = null;
        for (JsonNode e : events) {
            if ("DocumentPosted".equals(e.get("type").asString()) && doc.equals(e.get("resourceId").asString())) {
                sale = JSON.readTree(e.get("payload").asString());
            }
        }
        assertThat(sale).as("卖出单进了事件流").isNotNull();
        assertThat(sale.get("itemRefs").get(0).asString()).isEqualTo("SKU-RICE");

        JsonNode rows = JSON.readTree(body(read("/api/inventory/v1/stock-at?storeRef=S1&itemRefs=SKU-RICE,NOPE")));
        assertThat(rows).hasSize(1);
        assertThat(rows.get(0).get("itemRef").asString()).isEqualTo("SKU-RICE");
        assertThat(rows.get(0).get("onHand").asInt()).isEqualTo(8);
        assertThat(rows.get(0).get("available").asInt()).isEqualTo(8);
    }

    private int onHand() throws Exception {
        return JSON.readTree(body(read("/api/inventory/v1/console/stock/item-by-sku?skuNo=SKU-RICE"))).get("onHand").asInt();
    }

    private String itemId(String sku) throws Exception {
        return JSON.readTree(body(read("/api/inventory/v1/console/stock/item-by-sku?skuNo=" + sku))).get("itemId").asString();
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
                .header("X-Inventory-Actor", "STAFF:E1"));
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
