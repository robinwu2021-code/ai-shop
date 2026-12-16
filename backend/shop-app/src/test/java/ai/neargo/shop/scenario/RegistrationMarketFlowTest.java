package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import ai.neargo.shop.common.OtpStore;
import ai.neargo.shop.spi.user.MerchantAdminPort;
import ai.neargo.shop.merchant.service.MerchantLoginService;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * TDD-注册地区与三步建店 AC1–AC4、AC6、AC9 的真实链路：走 {@code /biz/auth/login}、
 * {@code /biz/merchant/quick-start}、{@code /biz/stores/mine} 与 H2 的 {@code usr_account} / {@code mch_store}。
 *
 * <p>测试世界：部署默认 CN，可注册地区 {@code CN,TW}（见 application-test.yml）。
 */
@SpringBootTest
@ActiveProfiles("test")
class RegistrationMarketFlowTest {

    @Autowired
    private WebApplicationContext context;
    @Autowired
    private ObjectMapper json;
    @Autowired
    private OtpStore otpStore;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private MerchantLoginService logins;
    @Autowired
    private MerchantAdminPort merchantAdminPort;

    private MockMvc mvc() {
        return MockMvcBuilders.webAppContextSetup(context)
                .apply(org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers
                        .springSecurity())
                .build();
    }

    private static String probePhone() {
        return "1670" + String.format("%07d", ThreadLocalRandom.current().nextInt(10_000_000));
    }

    /** 登录并返回 token；marketCode 为 null 时请求体里不带这个字段（旧端的样子）。 */
    private String login(MockMvc mvc, String phone, String marketCode) throws Exception {
        otpStore.save(phone, "135790");
        String market = marketCode == null ? "" : ",\"marketCode\":\"" + marketCode + "\"";
        String body = mvc.perform(post("/biz/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"grantType\":\"PHONE_OTP\",\"principal\":\"" + phone
                                + "\",\"credential\":\"135790\",\"agreed\":true" + market + "}"))
                .andReturn().getResponse().getContentAsString();
        String token = json.readTree(body).path("data").path("token").asString();
        assertThat(token).as(body).startsWith("btk_");
        return token;
    }

    /** 老板是商家全局登录人（TDD-商家端独立登录与员工帐号）：按 E.164 手机找 login_no */
    private String userNoOf(String phone) {
        return jdbc.queryForObject("select login_no from mch_login_credential where scope_key='*' and cred_type='PHONE'"
                + " and cred_value=?", String.class, ai.neargo.shop.common.PhoneRegions.e164(phone).orElseThrow());
    }

    private String marketOf(String phone) {
        return jdbc.queryForObject("select market from mch_login where login_no=?", String.class, userNoOf(phone));
    }

    @Test
    @DisplayName("AC1 / AC2 新号带可注册地区建号即写入；已有账号再带别的地区登录不改")
    void marketIsFixedAtRegistrationOnly() throws Exception {
        var mvc = mvc();
        String phone = probePhone();
        login(mvc, phone, "TW");
        assertThat(marketOf(phone)).isEqualTo("TW");

        login(mvc, phone, "CN");
        assertThat(marketOf(phone)).as("已有账号的地区不随登录参数改").isEqualTo("TW");
        assertThat(logins.marketOf(userNoOf(phone))).isEqualTo("TW");
    }

    @Test
    @DisplayName("AC3 不在可注册地区或不带地区：建号写部署默认")
    void unknownOrMissingMarketFallsBackToTheDeploymentDefault() throws Exception {
        var mvc = mvc();
        String unknown = probePhone();
        login(mvc, unknown, "AE");
        assertThat(marketOf(unknown)).isEqualTo("CN");

        String missing = probePhone();
        login(mvc, missing, null);
        assertThat(marketOf(missing)).isEqualTo("CN");
    }

    @Test
    @DisplayName("AC4 存量账号 market 为空：按部署默认")
    void legacyAccountWithoutMarketReadsTheDeploymentDefault() throws Exception {
        String phone = probePhone();
        login(mvc(), phone, "TW");
        jdbc.update("update mch_login set market = null where login_no=?", userNoOf(phone));
        // 帐号没有地区：读出为空，开店时按部署默认（BizStoreSetupTest#ac4ac5… 覆盖兜底）
        assertThat(logins.marketOf(userNoOf(phone))).isNull();
    }

    @Test
    @DisplayName("AC6 quick-start 传了与账号不同的市场：10400，且不建任何主体；不传则用账号市场")
    void quickStartRejectsAMarketOtherThanTheAccounts() throws Exception {
        var mvc = mvc();
        /*
         * 账号 TW、请求 CN：CN 在测试库里是启用的，所以拦住它的只能是「必须等于账号市场」这一条 ——
         * 反过来（账号 CN、请求 TW）会先被「TW 未启用」拦下，撤掉被测那一行也照样绿（已实测）。
         */
        String phone = probePhone();
        String token = login(mvc, phone, "TW");
        String body = mvc.perform(post("/biz/merchant/quick-start").header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"storeName\":\"换市场的店\",\"market\":\"CN\"}"))
                .andReturn().getResponse().getContentAsString();
        assertThat(json.readTree(body).path("code").asInt()).as(body).isEqualTo(10400);
        assertThat(jdbc.queryForObject("select count(*) from mch_account where user_no=?", Integer.class,
                userNoOf(phone))).as("被拒之前不能先建壳").isZero();

        String cnPhone = probePhone();
        String cnToken = login(mvc, cnPhone, "CN");
        String ok = mvc.perform(post("/biz/merchant/quick-start").header("Authorization", "Bearer " + cnToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"storeName\":\"不传市场的店\",\"addressDetail\":\" 3F-2 \"}"))
                .andReturn().getResponse().getContentAsString();
        assertThat(json.readTree(ok).path("code").asInt()).as(ok).isZero();
        assertThat(jdbc.queryForObject("select e.market from mch_entity e join mch_account a"
                + " on a.entity_no = e.entity_no where a.login_no=?", String.class, userNoOf(cnPhone)))
                .isEqualTo("CN");
        assertThat(jdbc.queryForObject(
                "select s.address_detail from mch_store s join mch_account a on a.entity_no = s.entity_no"
                        + " where a.login_no=?", String.class, userNoOf(cnPhone)))
                .as("AC9 楼层门牌随建店落库").isEqualTo("3F-2");
    }

    @Test
    @DisplayName("AC9 自填行业与子业态落库，/biz/stores/mine 带回")
    void selfDescribedIndustryIsStoredAndReadBack() throws Exception {
        var mvc = mvc();
        String phone = probePhone();
        login(mvc, phone, "CN");
        merchantAdminPort.quickStart(new MerchantAdminPort.QuickStartCommand(userNoOf(phone), "阿花的店", "中山路 1 号",
                null, null, "花艺", "永生花", "2 楼"));
        assertThat(jdbc.queryForMap("select s.industry_text, s.sub_industry_text, s.address_detail from mch_store s"
                + " join mch_account a on a.entity_no = s.entity_no where a.login_no=?", userNoOf(phone)))
                .containsEntry("industry_text", "花艺").containsEntry("sub_industry_text", "永生花")
                .containsEntry("address_detail", "2 楼");

        // 建店之后重新登录，会话里才有这家店
        String token = login(mvc, phone, null);
        String body = mvc.perform(get("/biz/stores/mine").header("Authorization", "Bearer " + token))
                .andReturn().getResponse().getContentAsString();
        JsonNode store = json.readTree(body).path("data").path(0).path("stores").path(0);
        assertThat(store.path("industryText").asString()).as(body).isEqualTo("花艺");
        assertThat(store.path("subIndustryText").asString()).as(body).isEqualTo("永生花");
    }

    @Test
    @DisplayName("TDD-子行业与能力端验收 B4/B6 建店存下行业与子行业码，/biz/stores/mine 原样带回；存量门店回落经营类型")
    void subIndustryCodesAreStoredAndReadBack() throws Exception {
        var mvc = mvc();
        String phone = probePhone();
        login(mvc, phone, "CN");
        merchantAdminPort.quickStart(new MerchantAdminPort.QuickStartCommand(userNoOf(phone), "早安小馆", "中山路 2 号",
                null, null, null, null, null, null, null, null, "RETAIL", "RETAIL_CVS"));
        assertThat(jdbc.queryForMap("select s.industry_code, s.sub_industry_code from mch_store s"
                + " join mch_account a on a.entity_no = s.entity_no where a.login_no=?", userNoOf(phone)))
                .containsEntry("industry_code", "RETAIL").containsEntry("sub_industry_code", "RETAIL_CVS");

        String token = login(mvc, phone, null);
        String body = mvc.perform(get("/biz/stores/mine").header("Authorization", "Bearer " + token))
                .andReturn().getResponse().getContentAsString();
        JsonNode store = json.readTree(body).path("data").path(0).path("stores").path(0);
        assertThat(store.path("industryCode").asString()).as(body).isEqualTo("RETAIL");
        assertThat(store.path("subIndustryCode").asString()).as(body).isEqualTo("RETAIL_CVS");

        jdbc.update("update mch_store set industry_code=null, sub_industry_code=null where entity_no ="
                + " (select entity_no from mch_account where login_no=?)", userNoOf(phone));
        body = mvc.perform(get("/biz/stores/mine").header("Authorization", "Bearer " + token))
                .andReturn().getResponse().getContentAsString();
        store = json.readTree(body).path("data").path(0).path("stores").path(0);
        // 测试环境不走 commerce 建店，经营类型为空；回落的口径是「等于经营类型」，与改动前一致
        assertThat(List.of(store.path("industryCode"), store.path("subIndustryCode")))
                .as("存量门店没存码：回落经营类型 " + body).containsOnly(store.path("businessTypeCode"));
    }

    @Test
    @DisplayName("TDD-双地图 AC5 quick-start 带坐标与坐标系：落 mch_store.lat_e6/lng_e6/coord_sys；只给一半 10400 且不建壳")
    void quickStartPersistsTheMapPickedCoordinates() throws Exception {
        // 测试库只启用了 CN（TW 会先被「市场未启用」拦下，被测的坐标规则就跑不到），所以两条都用 CN 账号
        var mvc = mvc();
        String half = probePhone();
        String halfToken = login(mvc, half, "CN");
        String rejected = mvc.perform(post("/biz/merchant/quick-start").header("Authorization", "Bearer " + halfToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"storeName\":\"半个坐标的店\",\"latE6\":30259000,\"coordSys\":\"gcj02\"}"))
                .andReturn().getResponse().getContentAsString();
        assertThat(json.readTree(rejected).path("code").asInt()).as(rejected).isEqualTo(10400);
        assertThat(jdbc.queryForObject("select count(*) from mch_account where user_no=?", Integer.class,
                userNoOf(half))).as("被拒之前不能先建壳").isZero();

        String phone = probePhone();
        String token = login(mvc, phone, "CN");
        String ok = mvc.perform(post("/biz/merchant/quick-start").header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"storeName\":\"西湖边的店\",\"address\":\"北山街 1 号\","
                                + "\"latE6\":30259000,\"lngE6\":120130000,\"coordSys\":\"gcj02\"}"))
                .andReturn().getResponse().getContentAsString();
        assertThat(json.readTree(ok).path("code").asInt()).as(ok).isZero();
        assertThat(jdbc.queryForMap("select s.lat_e6, s.lng_e6, s.coord_sys from mch_store s join mch_account a"
                + " on a.entity_no = s.entity_no where a.login_no=?", userNoOf(phone)))
                .containsEntry("lat_e6", 30259000).containsEntry("lng_e6", 120130000)
                .containsEntry("coord_sys", "gcj02");
    }

    @Test
    @DisplayName("AC12 手机号账号：profile 的 account 是手机号（与 phone 同格式）")
    void phoneAccountProfileCarriesThePhoneAsAccount() throws Exception {
        var mvc = mvc();
        String phone = probePhone();
        String token = login(mvc, phone, null);
        String body = mvc.perform(get("/biz/merchant/profile").header("Authorization", "Bearer " + token))
                .andReturn().getResponse().getContentAsString();
        JsonNode data = json.readTree(body).path("data");
        assertThat(data.path("account").asString()).as(body).isEqualTo(phone);
        assertThat(data.path("account").asString()).isEqualTo(data.path("phone").asString());
    }
}
