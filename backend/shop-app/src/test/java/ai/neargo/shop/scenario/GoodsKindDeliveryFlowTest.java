package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.OtpStore;
import ai.neargo.shop.support.MerchantApplications;
import ai.neargo.shop.support.TestLogin;
import ai.neargo.shop.support.TestStoreCategory;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** 线上按商品种类交接（TDD-付清后按商品种类交接）：从建品、下单到付款都走真实接口。 */
@SpringBootTest
@ActiveProfiles("test")
class GoodsKindDeliveryFlowTest {

    @Autowired
    private OtpStore otpStore;
    @Autowired
    private WebApplicationContext context;
    @Autowired
    private ObjectMapper json;
    @Autowired
    private JdbcTemplate jdbc;

    @Test
    @DisplayName("★★ 在架的虚拟商品：预览、下单都拒绝，不留下订单")
    void virtualGoodsCannotBeOrderedOnline() throws Exception {
        String owner = merchant("18600290001", "种类交接·虚拟");
        Goods goods = service(owner);
        jdbc.update("UPDATE prd_goods SET type='VIRTUAL' WHERE goods_no=?", goods.goodsNo());
        String buyer = TestLogin.consumer(mvc(), json, otpStore, "13000290001");

        int refused = ErrorCode.GOODS_KIND_NOT_SELLABLE.code();
        JsonNode preview = call(auth(post("/mp/order/preview"), buyer).content(order(goods, 1)));
        assertThat(preview.get("code").asInt()).as("%s", preview).isEqualTo(refused);
        JsonNode created = call(auth(post("/mp/order"), buyer).header("Idempotency-Key", "gk-virtual")
                .content(order(goods, 1)));
        assertThat(created.get("code").asInt()).as("%s", created).isEqualTo(refused);
        assertThat(created.get("msg").asString()).contains("到店洗护");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ord_item WHERE goods_no=?", Long.class, goods.goodsNo()))
                .isZero();
    }

    // ---------------------------------------------------------------- helpers

    private record Goods(String goodsNo, String skuNo) {
    }

    private Goods service(String owner) throws Exception {
        TestStoreCategory.open(mvc(), json, owner, "CAT310");
        String goodsNo = ok(auth(post("/biz/goods/save"), owner)
                .content("{\"categoryNo\":\"CAT310\",\"title\":\"到店洗护\",\"type\":\"SERVICE\","
                        + "\"fulfillments\":[\"STORE_VERIFY\"],"
                        + "\"skus\":[{\"optionValues\":[],\"price\":1000,\"stock\":50}]}")).get("goodsNo").asString();
        ok(auth(post("/ops/goods/" + goodsNo + "/audit"), TestLogin.admin(mvc(), json)).content("{\"approved\":true}"));
        ok(auth(post("/biz/goods/" + goodsNo + "/toggle"), owner).content("{\"onSale\":true}"));
        return new Goods(goodsNo, ok(get("/mp/goods/" + goodsNo)).get("skus").get(0).get("skuNo").asString());
    }

    private static String order(Goods goods, int qty) {
        return "{\"fulfillment\":\"STORE_VERIFY\",\"items\":[{\"goodsNo\":\"" + goods.goodsNo() + "\",\"skuNo\":\""
                + goods.skuNo() + "\",\"qty\":" + qty + "}]}";
    }

    private String merchant(String phone, String name) throws Exception {
        String user = TestLogin.merchantOwner(mvc(), json, otpStore, phone);
        String body = MerchantApplications.submit(mvc(), json, user, "{\"name\":\"" + name
                + "\",\"subject\":\"INDIVIDUAL_BIZ\",\"contactName\":\"张三\",\"contactPhone\":\"13900000000\","
                + "\"category\":\"食品\",\"serviceScope\":\"COMMUNITY\",\"communityNos\":[\"CM001\"]}");
        String applyNo = json.readTree(body).get("data").get("applyNo").asString();
        ok(auth(post("/ops/merchant/apply/" + applyNo + "/audit"), TestLogin.admin(mvc(), json))
                .content("{\"approved\":true}"));
        return TestLogin.merchantOwner(mvc(), json, otpStore, phone);
    }

    private MockMvc mvc() {
        return MockMvcBuilders.webAppContextSetup(context)
                .apply(SecurityMockMvcConfigurers.springSecurity()).build();
    }

    private static MockHttpServletRequestBuilder auth(MockHttpServletRequestBuilder request, String token) {
        return request.header("Authorization", "Bearer " + token).contentType(MediaType.APPLICATION_JSON);
    }

    private JsonNode call(MockHttpServletRequestBuilder request) throws Exception {
        return json.readTree(mvc().perform(request).andReturn().getResponse().getContentAsString());
    }

    private JsonNode ok(MockHttpServletRequestBuilder request) throws Exception {
        JsonNode body = call(request);
        assertThat(body.get("code").asInt()).as("请求该成功：%s", body).isZero();
        return body.get("data");
    }
}
