package ai.neargo.shop.scenario;

import ai.neargo.shop.common.OtpStore;
import ai.neargo.shop.merchant.plan.mapper.PlanMappers.EntityPlanMapper;
import ai.neargo.shop.support.MerchantApplications;
import ai.neargo.shop.support.TestLogin;
import ai.neargo.shop.support.TestPlan;
import ai.neargo.shop.support.TestStoreCategory;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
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

import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * 顾客线上买到店服务，到店出示核销码（GS-24）：从建品、下单、付款到核销都走真实接口。
 *
 * <p>服务单没有自提点，此前核销只认自提点，于是连店主都核不了（TDD-服务单核销权限）。
 */
@SpringBootTest
@ActiveProfiles("test")
@ExtendWith(OutputCaptureExtension.class)
class ServiceOrderVerifyFlowTest {

    private static final int OK = 0;
    private static final int BIZ_ROLE_FORBIDDEN = 70006;

    @Autowired
    private OtpStore otpStore;
    @Autowired
    private WebApplicationContext context;
    @Autowired
    private ObjectMapper json;
    @Autowired
    private EntityPlanMapper planMapper;
    @Autowired
    private JdbcTemplate jdbc;

    private MockMvc mvc() {
        return MockMvcBuilders.webAppContextSetup(context)
                .apply(SecurityMockMvcConfigurers.springSecurity()).build();
    }

    @Test
    @DisplayName("★★★ 本店店员能核服务单：订单完成；再扫回「已核销」；记录不挂自提点、时间线不写「已取货」")
    void clerkOfTheSellingStoreVerifies(CapturedOutput output) throws Exception {
        String owner = merchant("18600280001", "服务核销·本店");
        String store = defaultStore(owner);
        String clerk = staff(owner, "18600280002", store, "CLERK");
        Ordered order = buyService(owner, "13000280001");

        JsonNode first = verify(clerk, store, order.verifyCode()).get("data");
        assertThat(first.get("success").asBoolean()).as("本店店员核不了服务单：%s", first).isTrue();
        assertThat(first.get("subOrderNo").asString()).isEqualTo(order.subOrderNo());

        JsonNode after = orderOf(order);
        assertThat(after.get("status").asString()).isEqualTo("COMPLETED");
        assertThat(after.toString()).contains("已核销").doesNotContain("已取货");

        JsonNode again = verify(clerk, store, order.verifyCode()).get("data");
        assertThat(again.get("success").asBoolean()).isFalse();
        assertThat(again.get("reason").asString()).isEqualTo("ALREADY_VERIFIED");
        assertThat(again.get("subOrderNo").asString()).isEqualTo(order.subOrderNo());

        assertThat(jdbc.queryForList("SELECT pickup_no FROM ful_verify_log WHERE sub_order_no = ? AND result = 'SUCCESS'",
                String.class, order.subOrderNo())).containsExactly("");
        assertThat(output.getAll()).as("微信发货上报已下线，没有上报实现是正常状态").doesNotContain("[wxship]");
    }

    @Test
    @DisplayName("★★★ 别店的人核不了：同主体另一家店的店员、别的商家，都与「码不存在」回包相同，订单不动")
    void othersCannotTellTheCodeIsAlive() throws Exception {
        String owner = merchant("18600280011", "服务核销·总店");
        TestPlan.grantPro(planMapper, merchantNoOf(owner));
        String store = defaultStore(owner);
        String branch = createStore(owner, "服务核销·分店");
        String branchClerk = staff(owner, "18600280012", branch, "CLERK");
        String stranger = merchant("18600280013", "服务核销·别家");
        Ordered order = buyService(owner, "13000280011");

        JsonNode missing = verify(branchClerk, branch, "not-a-code").get("data");
        assertThat(missing.get("reason").asString()).isEqualTo("CODE_NOT_FOUND");
        assertThat(verify(branchClerk, branch, order.verifyCode()).get("data")).isEqualTo(missing);
        assertThat(verify(stranger, null, order.verifyCode()).get("data")).isEqualTo(missing);
        assertThat(orderOf(order).get("status").asString()).isEqualTo("FULFILLING");

        // 对照：同一个码，店主站在分店也核得了（总店也是他的），说明上面拒的是人不是单
        assertThat(verify(owner, branch, order.verifyCode()).get("data").get("success").asBoolean()).isTrue();
        assertThat(store).isNotEqualTo(branch);
    }

    @Test
    @DisplayName("★★★ 没有核销权限的人核不了：本店理货员回 70006；在别店有权限也不能带过来用")
    void verifyPermissionIsJudgedAtTheSellingStore() throws Exception {
        String owner = merchant("18600280021", "服务核销·权限总店");
        TestPlan.grantPro(planMapper, merchantNoOf(owner));
        String store = defaultStore(owner);
        String branch = createStore(owner, "服务核销·权限分店");
        Ordered order = buyService(owner, "13000280021");

        String picker = staff(owner, "18600280022", store, "PICKER");
        assertThat(verify(picker, store, order.verifyCode()).get("code").asInt()).isEqualTo(BIZ_ROLE_FORBIDDEN);

        // 总店理货员、分店店员：站在分店时接口放行（分店有 biz:verify），但这张单是总店的
        String mixed = staff(owner, "18600280023", store, "PICKER");
        grant(owner, staffNoOf("18600280023"), branch, "CLERK");
        JsonNode body = verify(mixed, branch, order.verifyCode());
        assertThat(body.get("code").asInt()).as("接口该放行，由单子的门店来拒：%s", body).isEqualTo(OK);
        assertThat(body.get("data").get("reason").asString()).isEqualTo("CODE_NOT_FOUND");
        assertThat(orderOf(order).get("status").asString()).isEqualTo("FULFILLING");
    }

    // ---------------------------------------------------------------- helpers

    private record Ordered(String buyer, String subOrderNo, String verifyCode) {
    }

    /** 建一件只支持到店核销的服务，下单、付款；下单请求里不带自提点 */
    private Ordered buyService(String owner, String buyerPhone) throws Exception {
        TestStoreCategory.open(mvc(), json, owner, "CAT310");
        String goodsNo = ok(biz(post("/biz/goods/save"), owner, null)
                .content("{\"categoryNo\":\"CAT310\",\"title\":\"到店洗护\",\"type\":\"SERVICE\","
                        + "\"fulfillments\":[\"STORE_VERIFY\"],"
                        + "\"skus\":[{\"optionValues\":[],\"price\":1000,\"stock\":50}]}")).get("goodsNo").asString();
        ok(biz(post("/ops/goods/" + goodsNo + "/audit"), TestLogin.admin(mvc(), json), null)
                .content("{\"approved\":true}"));
        ok(biz(post("/biz/goods/" + goodsNo + "/toggle"), owner, null).content("{\"onSale\":true}"));

        String buyer = TestLogin.consumer(mvc(), json, otpStore, buyerPhone);
        String skuNo = ok(get("/mp/goods/" + goodsNo)).get("skus").get(0).get("skuNo").asString();
        String payOrderNo = ok(biz(post("/mp/order"), buyer, null).header("Idempotency-Key", "sv-" + buyerPhone)
                .content("{\"fulfillment\":\"STORE_VERIFY\",\"items\":[{\"goodsNo\":\"" + goodsNo
                        + "\",\"skuNo\":\"" + skuNo + "\",\"qty\":1}]}")).get("payOrderNo").asString();
        ok(biz(post("/mp/order/" + payOrderNo + "/pay"), buyer, null));
        mvc().perform(post("/pay/callback/stub").contentType(MediaType.APPLICATION_JSON)
                .content("{\"outTradeNo\":\"" + payOrderNo + "\",\"transactionId\":\"TX-sv-" + buyerPhone
                        + "\",\"sign\":\"stub-secret\"}"));

        JsonNode row = ok(biz(get("/mp/order"), buyer, null)).get("records").get(0);
        assertThat(row.get("status").asString()).as("服务单付款后直接履约中").isEqualTo("FULFILLING");
        assertThat(row.path("pickupNo").asString("")).as("前提：服务单没有自提点").isEmpty();
        return new Ordered(buyer, row.get("orderNo").asString(), row.get("verifyCode").asString());
    }

    private JsonNode orderOf(Ordered order) throws Exception {
        return ok(biz(get("/mp/order/" + order.subOrderNo()), order.buyer(), null));
    }

    private JsonNode verify(String token, String storeNo, String code) throws Exception {
        return call(biz(post("/biz/pickup/verify"), token, storeNo).content("{\"verifyCode\":\"" + code + "\"}"));
    }

    private String staff(String owner, String phone, String storeNo, String role) throws Exception {
        String staffNo = ok(biz(post("/biz/staff"), owner, null).content("{\"loginPhone\":\"" + phone + "\"}"))
                .get("mchAccountNo").asString();
        staffNos.put(phone, staffNo);
        grant(owner, staffNo, storeNo, role);
        return TestLogin.merchantStaff(mvc(), json, otpStore, phone);
    }

    private final Map<String, String> staffNos = new HashMap<>();

    private String staffNoOf(String phone) {
        return staffNos.get(phone);
    }

    private void grant(String owner, String staffNo, String storeNo, String role) throws Exception {
        ok(biz(post("/biz/staff/store"), owner, null).content("{\"mchAccountNo\":\"" + staffNo + "\",\"storeNo\":\""
                + storeNo + "\",\"role\":\"" + role + "\"}"));
    }

    private String merchantNoOf(String owner) throws Exception {
        return ok(biz(get("/biz/merchant/profile"), owner, null)).get("merchantNo").asString();
    }

    private String defaultStore(String owner) throws Exception {
        return ok(biz(get("/biz/store/list"), owner, null)).get(0).get("storeNo").asString();
    }

    private String createStore(String owner, String name) throws Exception {
        return ok(biz(post("/biz/store/create"), owner, null)
                .content("{\"name\":\"" + name + "\",\"address\":\"某某路 2 号\"}")).get("storeNo").asString();
    }

    private String merchant(String phone, String name) throws Exception {
        String user = TestLogin.merchantOwner(mvc(), json, otpStore, phone);
        String body = MerchantApplications.submit(mvc(), json, user, "{\"name\":\"" + name
                + "\",\"subject\":\"INDIVIDUAL_BIZ\",\"contactName\":\"张三\",\"contactPhone\":\"13900000000\","
                + "\"category\":\"食品\",\"serviceScope\":\"COMMUNITY\",\"communityNos\":[\"CM001\"]}");
        String applyNo = json.readTree(body).get("data").get("applyNo").asString();
        ok(biz(post("/ops/merchant/apply/" + applyNo + "/audit"), TestLogin.admin(mvc(), json), null)
                .content("{\"approved\":true}"));
        return TestLogin.merchantOwner(mvc(), json, otpStore, phone);
    }

    private static MockHttpServletRequestBuilder biz(MockHttpServletRequestBuilder req, String token, String storeNo) {
        req.header("Authorization", "Bearer " + token).contentType(MediaType.APPLICATION_JSON);
        return storeNo == null ? req : req.header("X-Store-No", storeNo);
    }

    private JsonNode call(MockHttpServletRequestBuilder req) throws Exception {
        return json.readTree(mvc().perform(req).andReturn().getResponse().getContentAsString());
    }

    private JsonNode ok(MockHttpServletRequestBuilder req) throws Exception {
        JsonNode body = call(req);
        assertThat(body.get("code").asInt()).as("请求该成功：%s", body).isEqualTo(OK);
        return body.get("data");
    }
}
