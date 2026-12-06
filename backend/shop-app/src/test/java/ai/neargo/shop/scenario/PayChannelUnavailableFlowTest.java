package ai.neargo.shop.scenario;

import ai.neargo.shop.support.TestLogin;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

/**
 * 没有任何支付通道实现时，进件要说人话。
 *
 * <p><b>这不是假想的处境，这就是今天的生产</b>：{@code PayApplymentGateway} 只有一个实现
 * （{@code StubApplymentGateway}），而它挂在 {@code shop.pay.stub} 上、生产默认关
 * （「假装支付成功」是资金事故）。于是生产上那张 map 是空的，
 * 商家点「提交进件」必然失败 —— 问题只在于失败时说什么。
 *
 * <p>原先说的是 {@code BAD_REQUEST}「请求参数有误」。商家把结算账号、执照照片、
 * 联系人一整张表填完，得到这么一句，只能回去反复改那几个字段 ——
 * <b>而无论怎么改都一样被拒</b>。这与门店额度那条踩过的坑是同一类
 * （见 {@code StoreAndStaffFlowTest.quotaIsEnforced} 的注释）：
 * 把「你改不了的事」说成「你填错了」，人就会一直试。
 *
 * <p>所以这个类**刻意把 stub 关掉**（{@code properties}），复现生产装配。
 * 别的用例跑在 {@code testcfg} 的 {@code stub: true} 下，那是在验通了之后的链路。
 */
@SpringBootTest(properties = {
        // 关掉假网关 = 复现生产装配（唯一实现挂在这个开关上，生产默认关）
        "shop.pay.stub=false",
        /*
         * **必须另开一个库**。改了 properties 就是另一个 Spring 上下文，
         * 而上下文初始化会把 schema-test.sql 再跑一遍 —— 跑在同一个
         * `jdbc:h2:mem:shop` 上就是往已经有数据的表里重插种子，
         * 整个上下文起不来（sys_industry 主键冲突），症状与本用例毫无关系。
         * 与 JobRunRecordFlowTest 同一手法。
         */
        "spring.datasource.url=jdbc:h2:mem:pay-nochannel;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
})
@ActiveProfiles("test")
class PayChannelUnavailableFlowTest {

    @Autowired
    private ai.neargo.shop.common.OtpStore otpStore;

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private ObjectMapper json;

    private MockMvc mvc() {
        return MockMvcBuilders.webAppContextSetup(context)
                .apply(org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers
                        .springSecurity())
                .build();
    }

    @Test
    @DisplayName("★★ 台湾 P0 S4b：旧收款进件写口只读 —— 回升级提示，不写 mch_payment_merchant，明文账号不回显")
    void legacySubmitIsReadOnly() throws Exception {
        String token = merchant("19600131001", "通道未接通·提交");
        String body = mvc().perform(post("/biz/merchant/payment")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"payChannel\":\"WECHAT\",\"settleAccount\":\"6222021234567890123\","
                                + "\"licenses\":[\"https://cdn/license.jpg\"],"
                                + "\"contactName\":\"张三\",\"contactPhone\":\"13900000000\"}"))
                .andReturn().getResponse().getContentAsString();
        assertThat(json.readTree(body).get("code").asInt()).isEqualTo(10426);
        assertThat(json.readTree(body).path("data").path("reason").asString()).isEqualTo("LEGACY_PAYMENT_ONBOARDING_READ_ONLY");
        assertThat(body).doesNotContain("6222021234567890123");
    }

    @Test
    @DisplayName("★ 通道没接通不影响「收款设置」页打开 —— 他至少要看得见自己卡在哪")
    void statusPageStillOpens() throws Exception {
        String token = merchant("19600131002", "通道未接通·查看");

        mvc().perform(get("/biz/merchant/payment").header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.code").value(0));
    }

    // ------------------------------------------------------------ 脚手架

    private String merchant(String phone, String name) throws Exception {
        String user = login(phone);
        String body = mvc().perform(post("/mp/merchant/apply").header("Authorization", "Bearer " + user)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"" + name + "\",\"subject\":\"INDIVIDUAL_BIZ\","
                                + "\"contactName\":\"张三\",\"contactPhone\":\"13900000000\","
                                + "\"category\":\"食品\",\"serviceScope\":\"COMMUNITY\","
                                + "\"communityNos\":[\"CM001\"]}"))
                .andExpect(jsonPath("$.code").value(0))
                .andReturn().getResponse().getContentAsString();
        String applyNo = json.readTree(body).get("data").get("applyNo").asString();

        String bd = opsLogin();
        mvc().perform(post("/ops/merchant/apply/" + applyNo + "/audit")
                        .header("Authorization", "Bearer " + bd)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"approved\":true}"))
                .andExpect(jsonPath("$.code").value(0));
        // A7：/biz/** 只认 btk_，这里必须换 B 端令牌
        return TestLogin.merchantOwner(mvc(), json, otpStore, phone);
    }

    private String login(String phone) throws Exception {
        return TestLogin.consumer(mvc(), json, otpStore, phone);
    }

    private String opsLogin() throws Exception {
        String body = mvc().perform(post("/ops/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"bd\",\"password\":\"bd123\"}"))
                .andReturn().getResponse().getContentAsString();
        return json.readTree(body).get("data").get("token").asString();
    }
}
