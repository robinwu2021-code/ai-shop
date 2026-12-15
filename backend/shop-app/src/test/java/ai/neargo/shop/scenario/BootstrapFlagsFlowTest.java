package ai.neargo.shop.scenario;

import ai.neargo.shop.platform.PlatformConfigService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

/**
 * 运营端的开关**到得了买家侧**（TDD-C 端裂变与商家招募 §4.1）。
 *
 * <p><b>此前到不了</b>：`/mp/config/bootstrap` 只发 yml 里那几个开关，而运营端那一屏改的是
 * 平台开关 —— 两边互不相干。于是「运营后台改一下」对 C 端的任何行为都不成立，
 * 要改只能改 yml 重启；而端上那几个判断干脆是编译期的，连重启都救不了，得重新发版。
 *
 * <p>样本用 `merchant.apply.mp-visible`：会员开店的入口已删，默认关，旧版小程序据此不再显示那张表。
 */
@SpringBootTest
@ActiveProfiles("test")
class BootstrapFlagsFlowTest {

    private static final String FLAG = "merchant.apply.mp-visible";

    @Autowired
    private WebApplicationContext context;
    @Autowired
    private ObjectMapper json;
    @Autowired
    private PlatformConfigService platformConfig;

    /** 开关是**共享配置**：改了不还原，后面的用例读到的是我改过的值 */
    private Boolean original;
    private Boolean originalPoints;

    @AfterEach
    void restore() {
        if (original != null) {
            platformConfig.saveFeatureFlag(FLAG, original, 0, "TEST");
            original = null;
        }
        if (originalPoints != null) {
            platformConfig.saveFeatureFlag("points", originalPoints, 0, "TEST");
            originalPoints = null;
        }
    }

    @Test
    @DisplayName("★★★ 入驻开关默认关着 —— 会员不再能开店，旧版小程序据此藏起入口")
    void flagOffByDefault() throws Exception {
        JsonNode features = bootstrap().get("features");
        assertThat(features.has(FLAG))
                .as("运营端的开关根本没进 bootstrap —— 那「后台关一下就止血」是句空话")
                .isTrue();
        assertThat(features.get(FLAG).asBoolean()).isFalse();
    }

    @Test
    @DisplayName("★★★ 运营关掉它，买家侧**下一次冷启动就拿到 false** —— 这是唯一的止血手段")
    void turningItOffReachesBuyers() throws Exception {
        original = bootstrap().get("features").get(FLAG).asBoolean();

        platformConfig.saveFeatureFlag(FLAG, true, 0, "TEST");
        assertThat(bootstrap().get("features").get(FLAG).asBoolean()).isTrue();

        platformConfig.saveFeatureFlag(FLAG, false, 0, "TEST");
        assertThat(bootstrap().get("features").get(FLAG).asBoolean())
                .as("关了却还发 true —— 被驳回时只能靠重新发版，那要几天")
                .isFalse();
    }

    @Test
    @DisplayName("★★ yml 里的开关仍然在 —— 合流不是替换")
    void ymlFlagsStillThere() throws Exception {
        assertThat(bootstrap().get("features").has("points"))
                .as("合流把 yml 那几个挤掉了").isTrue();
    }

    @Test
    void client_points_flag_cannot_override_disabled_source_integration() throws Exception {
        originalPoints = bootstrap().get("features").get("points").asBoolean();
        platformConfig.saveFeatureFlag("points", true, 0, "TEST");
        assertThat(bootstrap().get("features").get("points").asBoolean()).isFalse();
    }

    @Test
    @DisplayName("★★ 冷启动配置发商家版 App 的下载地址 —— 端上不自己拼域名")
    void bootstrapCarriesMerchantAppLinks() throws Exception {
        JsonNode app = bootstrap().get("merchantApp");
        assertThat(app).as("这一段要在，哪怕两档都是空的 —— 端上按空判断显不显示").isNotNull();
        assertThat(app.has("android")).isTrue();
        assertThat(app.has("ios")).isTrue();
    }

    @Test
    @DisplayName("★★ 游客可取 —— 冷启动时还没有登录态")
    void anonymousCanRead() throws Exception {
        int status = mvc().perform(get("/mp/config/bootstrap")).andReturn().getResponse().getStatus();
        assertThat(status).isEqualTo(200);
    }

    // ------------------------------------------------------------------ helpers

    private JsonNode bootstrap() throws Exception {
        String body = mvc().perform(get("/mp/config/bootstrap"))
                .andReturn().getResponse().getContentAsString();
        JsonNode r = json.readTree(body);
        assertThat(r.get("code").asInt()).as(body).isZero();
        return r.get("data");
    }

    private MockMvc mvc() {
        return MockMvcBuilders.webAppContextSetup(context)
                .apply(org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers
                        .springSecurity())
                .build();
    }
}
