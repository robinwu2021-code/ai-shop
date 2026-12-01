package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

import ai.neargo.shop.store.entity.PrdCatalogItem;
import ai.neargo.shop.store.entity.PrdServiceDefinition;
import ai.neargo.shop.store.mapper.CatalogMappers.CatalogItemMapper;
import ai.neargo.shop.store.mapper.GoodsMappers.ServiceDefinitionMapper;
import ai.neargo.shop.support.SqlCounter;
import ai.neargo.shop.support.TestLogin;
import ai.neargo.shop.support.TestStoreCategory;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * S1 已迁的商品读取（列表、详情、草稿、规格、标准商品、分类树）按零售 / 美业 / 餐饮三种数据形态验收，
 * 同时数每次请求发出的 SQL：列表的查询条数不随一页件数增长；跨商户读不到。
 * 实测条数写到 target/goods-read-sql.tsv，供「已完成链路」清单引用。
 */
@SpringBootTest
@ActiveProfiles("test")
class GoodsReadIndustryFlowTest {

    private static final List<String> MEASURED = new ArrayList<>();

    @Autowired private ai.neargo.shop.common.OtpStore otpStore;
    @Autowired private WebApplicationContext context;
    @Autowired private ObjectMapper json;
    @Autowired private ServiceDefinitionMapper serviceDefinitions;
    @Autowired private CatalogItemMapper catalogItems;
    @Autowired private com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor mybatisPlus;
    @Autowired private org.springframework.jdbc.core.JdbcTemplate jdbc;

    @org.junit.jupiter.api.BeforeEach
    void installCounter() {
        SqlCounter.install(mybatisPlus);
    }

    @Test
    @DisplayName("零售：门店价叠到本店；列表一页 2 件与 5 件的 SQL 条数相同")
    void retail() throws Exception {
        String biz = merchant("19600301001", "零售验收店");
        String store = defaultStoreNo(biz);
        List<String> goods = new ArrayList<>();
        for (int i = 0; i < 2; i++) {
            goods.add(approvedGoods(biz, "CAT210", "零售品" + i, ""));
        }
        String sku = detail(biz, store, goods.get(0)).get("skus").get(0).get("skuNo").asString();
        perform(post("/biz/goods/" + goods.get(0) + "/store-price").header("X-Store-No", store)
                .contentType(MediaType.APPLICATION_JSON).content("{\"skuNo\":\"" + sku + "\",\"price\":880}"), biz);

        assertThat(detail(biz, store, goods.get(0)).get("skus").get(0).get("storePrice").asLong()).isEqualTo(880L);
        int two = measure("零售", "GET /biz/goods（2 件）", () -> list(biz, store)).size();
        for (int i = 2; i < 5; i++) {
            goods.add(approvedGoods(biz, "CAT210", "零售品" + i, ""));
        }
        List<String> five = measure("零售", "GET /biz/goods（5 件）", () -> list(biz, store));
        assertThat(five).as("列表查询条数不随件数增长").hasSize(two);
        measure("零售", "GET /biz/goods/{goodsNo}", () -> detail(biz, store, goods.get(0)).toString());
        measure("零售", "GET /biz/goods/{goodsNo}/draft", () -> perform(get("/biz/goods/" + goods.get(0) + "/draft"), biz));
        measure("零售", "GET /biz/category/tree", () -> perform(get("/biz/category/tree"), biz));
        measure("零售", "GET /biz/spu-std", () -> perform(get("/biz/spu-std").param("keyword", "零售"), biz));
        measure("零售", "GET /biz/my-spec-dims", () -> perform(get("/biz/my-spec-dims"), biz));
    }

    @Test
    @DisplayName("美业：服务类商品有服务定义时，时长归服务定义（详情与列表一致）")
    void beauty() throws Exception {
        String biz = merchant("19600301002", "美业验收店");
        String store = defaultStoreNo(biz);
        String goodsNo = approvedGoods(biz, "CAT340", "肩颈护理", ",\"durationMin\":60");
        assertThat(detail(biz, store, goodsNo).get("type").asString()).isEqualTo("SERVICE");
        PrdServiceDefinition d = new PrdServiceDefinition();
        d.setEntityNo(entityOf(biz, store, goodsNo));
        d.setGoodsNo(goodsNo);
        d.setDefinitionVersion(1);
        d.setDurationMin(60);
        serviceDefinitions.insert(d);

        assertThat(detail(biz, store, goodsNo).get("durationByDefinition").asBoolean()).isTrue();
        JsonNode row = rowOf(measure("美业", "GET /biz/goods", () -> list(biz, store)), biz, store, goodsNo);
        assertThat(row.get("durationByDefinition").asBoolean()).isTrue();
        measure("美业", "GET /biz/goods/{goodsNo}", () -> detail(biz, store, goodsNo).toString());
    }

    @Test
    @DisplayName("餐饮：菜单版本里的停售条目不算门店上下架")
    void food() throws Exception {
        String biz = merchant("19600301003", "餐饮验收店");
        String store = defaultStoreNo(biz);
        String goodsNo = approvedGoods(biz, "CAT210", "红烧牛肉面", "");
        toggle(biz, store, goodsNo, true);
        String before = detail(biz, store, goodsNo).get("status").asString();
        PrdCatalogItem menu = new PrdCatalogItem();
        menu.setEntityNo(entityOf(biz, store, goodsNo));
        menu.setStoreNo(store);
        menu.setCatalogVersionNo("CV-LUNCH");
        menu.setCatalogItemNo("CI-" + goodsNo);
        menu.setGoodsNo(goodsNo);
        menu.setEnabled(0);
        catalogItems.insert(menu);

        assertThat(before).isEqualTo("ON_SALE");
        assertThat(detail(biz, store, goodsNo).get("status").asString()).isEqualTo("ON_SALE");
        JsonNode row = rowOf(measure("餐饮", "GET /biz/goods", () -> list(biz, store)), biz, store, goodsNo);
        assertThat(row.get("status").asString()).isEqualTo("ON_SALE");
        measure("餐饮", "GET /biz/goods/{goodsNo}", () -> detail(biz, store, goodsNo).toString());
    }

    @Test
    @DisplayName("跨商户：别家的商品详情、草稿、规格改名都拿不到，列表里也没有")
    void otherMerchantCannotRead() throws Exception {
        String a = merchant("19600301004", "甲店");
        String b = merchant("19600301005", "乙店");
        String goodsNo = approvedGoods(a, "CAT210", "甲店独家", "");
        String dim = json.readTree(perform(post("/biz/spec-dims").contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"甲店口味\",\"usageType\":\"SALE\"}"), a)).get("data").get("templateNo").asString();

        assertThat(code(perform(get("/biz/goods/" + goodsNo), b))).isNotZero();
        assertThat(code(perform(get("/biz/goods/" + goodsNo + "/draft"), b))).isNotZero();
        assertThat(code(perform(post("/biz/my-spec-dims/" + dim + "/rename").contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"被改了\"}"), b))).isNotZero();
        assertThat(code(perform(post("/biz/my-spec-dims/" + dim + "/archive").contentType(MediaType.APPLICATION_JSON)
                .content("{}"), b))).isNotZero();
        assertThat(goodsNos(list(b, defaultStoreNo(b)))).doesNotContain(goodsNo);
        assertThat(json.readTree(perform(get("/biz/my-spec-dims"), b)).toString()).doesNotContain(dim);
    }

    @Test
    @DisplayName("在售/下架页签与行内状态同口径：主体总闸关着时，本店行开着也算下架")
    void saleTabsFollowTheEntityGate() throws Exception {
        String biz = merchant("19600301006", "总闸验收店");
        String store = defaultStoreNo(biz);
        String goodsNo = approvedGoods(biz, "CAT210", "总闸关的货", "");
        PrdCatalogItem storeRow = new PrdCatalogItem();
        storeRow.setEntityNo(entityOf(biz, store, goodsNo));
        storeRow.setStoreNo(store);
        storeRow.setCatalogVersionNo("");
        storeRow.setCatalogItemNo("CI-S-" + goodsNo);
        storeRow.setGoodsNo(goodsNo);
        storeRow.setEnabled(1);
        catalogItems.insert(storeRow);
        jdbc.update("update prd_goods set on_sale = 0 where goods_no = ?", goodsNo);

        assertThat(detail(biz, store, goodsNo).get("status").asString()).isEqualTo("OFF_SALE");
        assertThat(goodsNos(tab(biz, store, "ON_SALE", 1, 50))).doesNotContain(goodsNo);
        assertThat(goodsNos(tab(biz, store, "OFF_SALE", 1, 50))).contains(goodsNo);
    }

    @Test
    @DisplayName("缺货页签：只列可售为 0 的，分页按件数算")
    void outOfStockTabPages() throws Exception {
        String biz = merchant("19600301007", "缺货验收店");
        String store = defaultStoreNo(biz);
        approvedGoods(biz, "CAT210", "有货", "");
        List<String> empty = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            empty.add(approvedGoods(biz, "CAT210", "缺货" + i, "", 0));
        }

        String first = tab(biz, store, "OUT_OF_STOCK", 1, 2);
        String third = tab(biz, store, "OUT_OF_STOCK", 2, 2);

        assertThat(json.readTree(first).get("data").get("total").asLong()).isEqualTo(3L);
        assertThat(goodsNos(first)).containsExactly(empty.get(2), empty.get(1));
        assertThat(goodsNos(third)).containsExactly(empty.get(0));
    }

    @AfterAll
    static void writeMeasured() throws IOException {
        Path out = Path.of("target", "goods-read-sql.tsv");
        Files.createDirectories(out.getParent());
        Files.write(out, MEASURED);
    }

    // ---------- 计数 ----------

    private interface Call {
        String run() throws Exception;
    }

    /** 跑一次请求，记下 SQL 条数与各表条数；返回响应体与 SQL（前者塞在列表首位方便取用） */
    private List<String> measure(String industry, String endpoint, Call call) throws Exception {
        SqlCounter.start();
        String body;
        try {
            body = call.run();
        } finally {
            List<String> sqls = SqlCounter.stop();
            Map<String, Integer> byTable = SqlCounter.byTable(sqls);
            MEASURED.add(industry + "\t" + endpoint + "\t" + sqls.size() + "\t" + byTable);
            lastSqls = sqls;
        }
        lastBody = body;
        return lastSqls;
    }

    private List<String> lastSqls = List.of();
    private String lastBody = "";

    private JsonNode rowOf(List<String> ignored, String biz, String store, String goodsNo) throws Exception {
        for (JsonNode n : json.readTree(lastBody).get("data").get("records")) {
            if (goodsNo.equals(n.get("goodsNo").asString())) {
                return n;
            }
        }
        throw new AssertionError("列表里没有 " + goodsNo);
    }

    // ---------- 请求 ----------

    private MockMvc mvc() {
        return MockMvcBuilders.webAppContextSetup(context)
                .apply(org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity())
                .build();
    }

    private String perform(MockHttpServletRequestBuilder req, String token) throws Exception {
        return mvc().perform(req.header("Authorization", "Bearer " + token)).andReturn().getResponse().getContentAsString();
    }

    private int code(String body) throws Exception {
        return json.readTree(body).get("code").asInt();
    }

    private String list(String token, String store) throws Exception {
        String body = perform(get("/biz/goods").param("size", "50").header("X-Store-No", store), token);
        assertThat(code(body)).isZero();
        return body;
    }

    private String tab(String token, String store, String status, int page, int size) throws Exception {
        String body = perform(get("/biz/goods").param("status", status).param("page", String.valueOf(page))
                .param("size", String.valueOf(size)).header("X-Store-No", store), token);
        assertThat(code(body)).as(body).isZero();
        return body;
    }

    private List<String> goodsNos(String listBody) throws Exception {
        List<String> out = new ArrayList<>();
        json.readTree(listBody).get("data").get("records").forEach(n -> out.add(n.get("goodsNo").asString()));
        return out;
    }

    private JsonNode detail(String token, String store, String goodsNo) throws Exception {
        String body = perform(get("/biz/goods/" + goodsNo).header("X-Store-No", store), token);
        assertThat(code(body)).as(body).isZero();
        lastBody = body;
        return json.readTree(body).get("data");
    }

    /** 商品所属主体：取自详情里的商户号 */
    private String entityOf(String token, String store, String goodsNo) throws Exception {
        return detail(token, store, goodsNo).get("merchant").get("merchantNo").asString();
    }

    private void toggle(String token, String store, String goodsNo, boolean on) throws Exception {
        assertThat(code(perform(post("/biz/goods/" + goodsNo + "/toggle").header("X-Store-No", store)
                .contentType(MediaType.APPLICATION_JSON).content("{\"onSale\":" + on + "}"), token))).isZero();
    }

    private String approvedGoods(String token, String category, String title, String extra) throws Exception {
        return approvedGoods(token, category, title, extra, 10);
    }

    private String approvedGoods(String token, String category, String title, String extra, int stock) throws Exception {
        TestStoreCategory.open(mvc(), json, token, category);
        String body = mvc().perform(post("/biz/goods/save").header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"categoryNo\":\"" + category + "\",\"title\":\"" + title + "\""
                                + extra + ",\"skus\":[{\"optionValues\":[],\"price\":1000,\"stock\":" + stock + "}]}"))
                .andExpect(jsonPath("$.code").value(0)).andReturn().getResponse().getContentAsString();
        String goodsNo = json.readTree(body).get("data").get("goodsNo").asString();
        mvc().perform(post("/ops/goods/" + goodsNo + "/audit").header("Authorization", "Bearer " + TestLogin.admin(mvc(), json))
                .contentType(MediaType.APPLICATION_JSON).content("{\"approved\":true}"));
        return goodsNo;
    }

    private String defaultStoreNo(String token) throws Exception {
        return json.readTree(perform(get("/biz/store/list"), token)).get("data").get(0).get("storeNo").asString();
    }

    private String merchant(String phone, String name) throws Exception {
        String user = TestLogin.consumer(mvc(), json, otpStore, phone);
        String body = mvc().perform(post("/mp/merchant/apply").header("Authorization", "Bearer " + user)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"" + name + "\",\"subject\":\"INDIVIDUAL_BIZ\","
                                + "\"contactName\":\"张三\",\"contactPhone\":\"13900000000\","
                                + "\"category\":\"食品\",\"serviceScope\":\"COMMUNITY\",\"communityNos\":[\"CM001\"]}"))
                .andExpect(jsonPath("$.code").value(0)).andReturn().getResponse().getContentAsString();
        String applyNo = json.readTree(body).get("data").get("applyNo").asString();
        mvc().perform(post("/ops/merchant/apply/" + applyNo + "/audit").header("Authorization", "Bearer " + TestLogin.admin(mvc(), json))
                .contentType(MediaType.APPLICATION_JSON).content("{\"approved\":true}"));
        return TestLogin.merchantOwner(mvc(), json, otpStore, phone);
    }
}
