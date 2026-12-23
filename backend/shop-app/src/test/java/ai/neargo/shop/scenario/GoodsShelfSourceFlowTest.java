package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.OtpStore;
import ai.neargo.shop.merchant.plan.mapper.PlanMappers.EntityPlanMapper;
import ai.neargo.shop.product.policy.CatalogItems;
import ai.neargo.shop.store.entity.PrdCatalogItem;
import ai.neargo.shop.store.entity.PrdGoods;
import ai.neargo.shop.store.mapper.CatalogMappers.CatalogItemMapper;
import ai.neargo.shop.store.mapper.GoodsMappers.GoodsMapper;
import ai.neargo.shop.support.MerchantApplications;
import ai.neargo.shop.support.TestLogin;
import ai.neargo.shop.support.TestPlan;
import ai.neargo.shop.support.TestStoreCategory;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.util.Map;
import java.util.stream.Collectors;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 上下架以门店层为准（TDD-上下架以门店层为准 AC1–AC6）：审核、平台处置、恢复门店都先动门店行，
 * 商品上的值只是汇总；被平台压下与审核驳回分得开。
 */
@SpringBootTest
@ActiveProfiles("test")
class GoodsShelfSourceFlowTest {

    @Autowired
    private OtpStore otpStore;

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private ObjectMapper json;

    @Autowired
    private EntityPlanMapper planMapper;

    @Autowired
    private GoodsMapper goodsMapper;

    @Autowired
    private CatalogItemMapper catalogItems;

    @Test
    @DisplayName("AC1 草稿点过下架再过审：归属门店要真的在售，不能只有商品值是 1")
    void approvalOpensTheOwningStoreEvenWhenRowsAlreadyExist() throws Exception {
        Shop shop = twoStores("18600730010", "过审兑现店");
        String goodsNo = draft(shop, "草稿先下架");
        toggle(shop, shop.a, goodsNo, false);
        assertThat(rows(goodsNo)).as("前提：下架给每家店播出了停售行").containsOnly(
                Map.entry(shop.a, 0), Map.entry(shop.b, 0));

        ok(biz(shop, shop.a, post("/biz/goods/" + goodsNo + "/submit")));
        audit(goodsNo, true);

        assertThat(rows(goodsNo)).containsEntry(shop.a, 1);
        assertThat(goods(goodsNo).getOnSale()).isEqualTo(1);
    }

    @Test
    @DisplayName("AC2 驳回：停业门店挂着的在售行也要停售")
    void rejectionTakesEveryStoreDown() throws Exception {
        Shop shop = twoStores("18600730020", "驳回全下店");
        String goodsNo = approved(shop, "停业店还挂着");
        toggle(shop, shop.a, goodsNo, true);
        toggle(shop, shop.b, goodsNo, true);
        ok(biz(shop, shop.a, post("/biz/store/status"))
                .content("{\"storeNo\":\"" + shop.b + "\",\"status\":\"READONLY\"}"));
        toggle(shop, shop.a, goodsNo, false);
        assertThat(rows(goodsNo)).as("前提：停业的 B 店那行仍在售").containsEntry(shop.b, 1);

        resave(shop, goodsNo);
        audit(goodsNo, false);

        assertThat(rows(goodsNo)).containsOnly(Map.entry(shop.a, 0), Map.entry(shop.b, 0));
        assertThat(goods(goodsNo).getOnSale()).isZero();
        assertThat(goods(goodsNo).getPlatformSuspended()).as("驳回不是平台压下").isZero();
    }

    @Test
    @DisplayName("AC3 恢复门店：没过审的商品不回架，门店行也不能留在售")
    void restoringAStoreSkipsGoodsThatAreNotApproved() throws Exception {
        Shop shop = twoStores("18600730030", "恢复时未过审店");
        String goodsNo = approved(shop, "恢复时在重审");
        toggle(shop, shop.a, goodsNo, true);
        offline(shop.a);
        toggle(shop, shop.b, goodsNo, false);
        resave(shop, goodsNo);

        restore(shop.a);

        assertThat(rows(goodsNo)).containsEntry(shop.a, 0);
        assertThat(goods(goodsNo).getOnSale()).isZero();
    }

    @Test
    @DisplayName("AC3 反面：门店下线期间重审并过审的商品，恢复门店后照旧回来")
    void restoringAStoreBringsBackGoodsApprovedMeanwhile() throws Exception {
        Shop shop = twoStores("18600730031", "恢复时已过审店");
        String goodsNo = approved(shop, "下线期间改过");
        toggle(shop, shop.a, goodsNo, true);
        offline(shop.a);
        toggle(shop, shop.b, goodsNo, false);
        resave(shop, goodsNo);
        audit(goodsNo, true);

        restore(shop.a);

        assertThat(rows(goodsNo)).containsEntry(shop.a, 1);
        assertThat(goods(goodsNo).getOnSale()).isEqualTo(1);
    }

    @Test
    @DisplayName("恢复门店只动这家店：下线期间新开的门店不会跟着有货")
    void restoringAStoreLeavesOtherStoresAlone() throws Exception {
        Shop shop = twoStores("18600730032", "恢复不外溢店");
        String goodsNo = approved(shop, "只恢复一家");
        toggle(shop, shop.a, goodsNo, true);
        toggle(shop, shop.b, goodsNo, true);
        offline(shop.a);
        String later = openStore(shop.token, "后开的店");

        restore(shop.a);

        assertThat(rows(goodsNo)).containsEntry(shop.a, 1).doesNotContainKey(later);
    }

    @Test
    @DisplayName("AC4 恢复门店不能绕过商品级的平台下架")
    void restoringAStoreDoesNotLiftTheGoodsSuspension() throws Exception {
        Shop shop = twoStores("18600730040", "两层处置店");
        String goodsNo = approved(shop, "先下线门店再下架商品");
        toggle(shop, shop.a, goodsNo, true);
        toggle(shop, shop.b, goodsNo, true);
        offline(shop.a);
        suspendSku(goodsNo);

        restore(shop.a);

        assertThat(rows(goodsNo)).containsOnly(Map.entry(shop.a, 0), Map.entry(shop.b, 0));
        assertThat(goods(goodsNo).getOnSale()).isZero();
        assertThat(goods(goodsNo).getPlatformSuspended()).isEqualTo(1);
    }

    @Test
    @DisplayName("AC5 门店下线期间商家自己下架的，恢复门店不替他上架")
    void restoringAStoreRespectsTheMerchantTakingGoodsDownMeanwhile() throws Exception {
        Shop shop = twoStores("18600730050", "处置期间自主下架店");
        String goodsNo = approved(shop, "处置期间下架");
        toggle(shop, shop.a, goodsNo, true);
        offline(shop.a);
        toggle(shop, shop.a, goodsNo, false);

        restore(shop.a);

        assertThat(rows(goodsNo)).containsEntry(shop.a, 0);
    }

    @Test
    @DisplayName("AC6 强制下架有自己的标记：重新提审仍在，过审才清")
    void forceOffIsMarkedUntilApproved() throws Exception {
        Shop shop = twoStores("18600730060", "强制下架标记店");
        String goodsNo = approved(shop, "强制下架标记");
        toggle(shop, shop.a, goodsNo, true);
        assertThat(marked(shop, goodsNo)).isFalse();

        ok(ops(post("/ops/goods/" + goodsNo + "/force-off")).content("{\"reason\":\"主图与实物不符\"}"));
        assertThat(marked(shop, goodsNo)).isTrue();
        assertThat(rows(goodsNo).values()).containsOnly(0);

        resave(shop, goodsNo);
        audit(goodsNo, false);
        assertThat(marked(shop, goodsNo)).as("重新提审又被驳回，平台的处置还没解除").isTrue();

        resave(shop, goodsNo);
        audit(goodsNo, true);
        assertThat(marked(shop, goodsNo)).isFalse();
    }

    @Test
    @DisplayName("AC6 平台下架也有标记，运营列表看得到；商家重新上架后清掉")
    void suspensionIsMarkedUntilTheMerchantRelists() throws Exception {
        Shop shop = twoStores("18600730061", "平台下架标记店");
        String goodsNo = approved(shop, "平台下架标记");
        toggle(shop, shop.a, goodsNo, true);

        suspendSku(goodsNo);
        assertThat(marked(shop, goodsNo)).isTrue();
        JsonNode listed = data(ops(get("/ops/goods")).param("keyword", "平台下架标记")).get("records").get(0);
        assertThat(listed.get("goodsNo").asString()).isEqualTo(goodsNo);
        assertThat(listed.get("platformSuspended").asBoolean()).isTrue();

        toggle(shop, shop.a, goodsNo, true);
        assertThat(marked(shop, goodsNo)).isFalse();
    }

    // ---------------------------------------------------------------- 装配

    private record Shop(String token, String a, String b) {
    }

    private Shop twoStores(String phone, String name) throws Exception {
        String user = TestLogin.merchantOwner(mvc(), json, otpStore, phone);
        String body = MerchantApplications.submit(mvc(), json, user, "{\"name\":\"" + name
                + "\",\"subject\":\"INDIVIDUAL_BIZ\",\"contactName\":\"张三\",\"contactPhone\":\"13900000000\","
                + "\"category\":\"食品\",\"serviceScope\":\"COMMUNITY\",\"communityNos\":[\"CM001\"]}");
        String applyNo = json.readTree(body).get("data").get("applyNo").asString();
        ok(ops(post("/ops/merchant/apply/" + applyNo + "/audit")).content("{\"approved\":true}"));
        String token = TestLogin.merchantOwner(mvc(), json, otpStore, phone);
        TestPlan.grantPro(mvc(), json, planMapper, token);
        String a = data(get("/biz/store/list").header("Authorization", "Bearer " + token)).get(0).get("storeNo").asString();
        String b = openStore(token, name + "·分店");
        TestStoreCategory.open(mvc(), json, token, a, "CAT210");
        TestStoreCategory.open(mvc(), json, token, b, "CAT210");
        return new Shop(token, a, b);
    }

    private String openStore(String token, String name) throws Exception {
        return data(post("/biz/store/create").header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"" + name + "\",\"address\":\"某某路 5 号\"}")).get("storeNo").asString();
    }

    private String draft(Shop shop, String title) throws Exception {
        return data(biz(shop, shop.a, post("/biz/goods/save")).content(saveBody(null, title))).get("goodsNo").asString();
    }

    private String approved(Shop shop, String title) throws Exception {
        String goodsNo = draft(shop, title);
        audit(goodsNo, true);
        return goodsNo;
    }

    /** 停售商品直接改主行，进待审 */
    private void resave(Shop shop, String goodsNo) throws Exception {
        ok(biz(shop, shop.a, post("/biz/goods/save")).content(saveBody(goodsNo, "改过的标题")));
        assertThat(goods(goodsNo).getAuditStatus()).isEqualTo("AUDITING");
    }

    private static String saveBody(String goodsNo, String title) {
        return "{" + (goodsNo == null ? "" : "\"goodsNo\":\"" + goodsNo + "\",") + "\"categoryNo\":\"CAT210\",\"title\":\""
                + title + "\",\"type\":\"NORMAL\",\"skus\":[{\"optionValues\":[],\"price\":1000,\"stock\":10}]}";
    }

    private void audit(String goodsNo, boolean approved) throws Exception {
        ok(ops(post("/ops/goods/" + goodsNo + "/audit"))
                .content("{\"approved\":" + approved + ",\"reason\":\"图片不清楚\"}"));
    }

    private void toggle(Shop shop, String storeNo, String goodsNo, boolean onSale) throws Exception {
        ok(biz(shop, storeNo, post("/biz/goods/" + goodsNo + "/toggle")).content("{\"onSale\":" + onSale + "}"));
    }

    private void offline(String storeNo) throws Exception {
        String entityNo = DataScopeContext.executeWithoutScope(() -> catalogItems.selectList(CatalogItems.storeLevel()
                .eq(PrdCatalogItem::getStoreNo, storeNo))).get(0).getEntityNo();
        ok(ops(post("/ops/merchant/violations")).content("{\"merchantNo\":\"" + entityNo
                + "\",\"type\":\"SERVICE\",\"action\":\"STORE_OFFLINE\",\"storeNo\":\"" + storeNo
                + "\",\"detail\":\"卫生投诉核实\"}"));
    }

    private void restore(String storeNo) throws Exception {
        ok(ops(post("/ops/store/restore")).content("{\"storeNo\":\"" + storeNo + "\"}"));
    }

    /** 按 SKU 下架：不撤过审 */
    private void suspendSku(String goodsNo) throws Exception {
        String skuNo = data(ops(get("/ops/goods/" + goodsNo))).get("skus").get(0).get("skuNo").asString();
        ok(ops(post("/ops/skus/" + skuNo + "/force-off")).content("{\"reason\":\"净含量标错了\"}"));
    }

    private boolean marked(Shop shop, String goodsNo) throws Exception {
        JsonNode merchant = data(biz(shop, shop.a, get("/biz/goods/" + goodsNo))).get("platformSuspended");
        JsonNode platform = data(ops(get("/ops/goods/" + goodsNo))).get("platformSuspended");
        assertThat(merchant.asBoolean()).as("商家与运营看到的一致").isEqualTo(platform.asBoolean());
        return merchant.asBoolean();
    }

    private Map<String, Integer> rows(String goodsNo) {
        return DataScopeContext.executeWithoutScope(() -> catalogItems.selectList(CatalogItems.storeLevel()
                        .eq(PrdCatalogItem::getGoodsNo, goodsNo)))
                .stream().collect(Collectors.toMap(PrdCatalogItem::getStoreNo, PrdCatalogItem::getEnabled));
    }

    private PrdGoods goods(String goodsNo) {
        return DataScopeContext.executeWithoutScope(() -> goodsMapper.selectOne(
                Wrappers.<PrdGoods>lambdaQuery().eq(PrdGoods::getGoodsNo, goodsNo)));
    }

    private MockHttpServletRequestBuilder biz(Shop shop, String storeNo, MockHttpServletRequestBuilder request) {
        return request.header("Authorization", "Bearer " + shop.token).header("X-Store-No", storeNo)
                .contentType(MediaType.APPLICATION_JSON);
    }

    private MockHttpServletRequestBuilder ops(MockHttpServletRequestBuilder request) throws Exception {
        return request.header("Authorization", "Bearer " + TestLogin.admin(mvc(), json))
                .contentType(MediaType.APPLICATION_JSON);
    }

    private void ok(MockHttpServletRequestBuilder request) throws Exception {
        data(request);
    }

    private JsonNode data(MockHttpServletRequestBuilder request) throws Exception {
        String body = mvc().perform(request).andExpect(jsonPath("$.code").value(0))
                .andReturn().getResponse().getContentAsString();
        return json.readTree(body).get("data");
    }

    private MockMvc mvc() {
        return MockMvcBuilders.webAppContextSetup(context).apply(SecurityMockMvcConfigurers.springSecurity()).build();
    }
}
