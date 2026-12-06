package ai.neargo.shop.scenario;

import ai.neargo.shop.common.OtpStore;
import ai.neargo.shop.support.TestLogin;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.JsonNode;
import java.util.UUID;
import ai.neargo.shop.platform.LegacyApplyGuard;
import org.springframework.test.util.ReflectionTestUtils;
import ai.neargo.shop.merchant.service.StoreOperationalReviewService;
import ai.neargo.shop.common.config.ModuleDataSources;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

@SpringBootTest
@ActiveProfiles("test")
class MerchantPlatformOnboardingFlowTest {
    @Autowired WebApplicationContext context;
    @Autowired ObjectMapper json;
    @Autowired OtpStore otp;
    @Autowired JdbcTemplate jdbc;
    record Shop(String token, String entity, String store) {}
    MockMvc mvc() { return MockMvcBuilders.webAppContextSetup(context)
            .apply(org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity()).build(); }
    Shop shop() throws Exception {
        String phone = "159" + String.format("%08d", Math.abs(UUID.randomUUID().hashCode() % 100000000));
        String token = TestLogin.merchantOwner(mvc(), json, otp, phone);
        var response = json.readTree(mvc().perform(post("/biz/merchant/quick-start")
                .header("Authorization", "Bearer " + token).contentType(MediaType.APPLICATION_JSON)
                .content("{\"storeName\":\"platform probe\"}")).andReturn().getResponse().getContentAsString());
        assertThat(response.path("code").asInt()).as(response.toString()).isZero();
        String entity = response.path("data").path("merchantNo").asString();
        return new Shop(token, entity, jdbc.queryForObject("SELECT store_no FROM mch_store WHERE entity_no=? LIMIT 1", String.class, entity));
    }
    String body(String name) {
        return "{\"profile\":{\"subject\":\"PERSONAL\",\"name\":\""+name+"\",\"owner\":\"Owner\",\"ownerPhone\":\"+886912345678\",\"industry\":\"RETAIL\"},\"licenses\":[],\"agreed\":true}";
    }
    JsonNode submit(Shop shop, String body) throws Exception {
        return json.readTree(mvc().perform(post("/biz/merchant/onboarding").header("Authorization", "Bearer "+shop.token())
                .header("X-Store-No", shop.store()).header("X-Entity-No",shop.entity())
                .contentType(MediaType.APPLICATION_JSON).content(body)).andReturn().getResponse().getContentAsString());
    }
    /** 台湾 P0 S5a：旧入驻送审只读 —— 旧 App 拿到升级提示，不写 mch_entity_apply、主体仍待补证照。 */
    @Test void legacyOnboardingSubmitIsReadOnly() throws Exception {
        var s=shop();
        var result=submit(s,body("Legacy"));
        assertThat(result.path("code").asInt()).as(result.toString()).isEqualTo(10426);
        assertThat(result.path("data").path("reason").asString()).isEqualTo("LEGACY_ONBOARDING_READ_ONLY");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM mch_entity_apply WHERE entity_no=?",Integer.class,s.entity())).isZero();
        assertThat(jdbc.queryForObject("SELECT status FROM mch_entity WHERE entity_no=?",String.class,s.entity())).isEqualTo("PENDING_LICENSE");
    }

    /**
     * S5a × T18：旧入驻审核只读后，建店送审的待开通门店仍由方案单开通 ——
     * submitCreated → PENDING_OPEN+PENDING → activatePaid → ACTIVE，全程不经 mch_entity_apply、不要求主体已审。
     */
    @Test void planOrderStillOpensSubmittedStoreWithoutLegacyApply() throws Exception {
        var s=shop();
        var reviews=context.getBean(StoreOperationalReviewService.class);
        reviews.submitCreated(s.entity(),s.store());
        assertThat(jdbc.queryForMap("SELECT status,operational_review FROM mch_store WHERE store_no=?",s.store()).values())
                .containsExactly("PENDING_OPEN","PENDING");
        new TransactionTemplate(context.getBean(ModuleDataSources.PLATFORM_TX_MANAGER,PlatformTransactionManager.class))
                .executeWithoutResult(tx->reviews.activatePaid("MAIN",s.entity(),s.store(),"STORE","PO-S5A",Long.MAX_VALUE,System.currentTimeMillis()));
        assertThat(jdbc.queryForMap("SELECT status,operational_review FROM mch_store WHERE store_no=?",s.store()).values())
                .containsExactly("ACTIVE","APPROVED");
        assertThat(jdbc.queryForObject("SELECT status FROM mch_entity WHERE entity_no=?",String.class,s.entity())).isEqualTo("PENDING_LICENSE");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM mch_entity_apply WHERE entity_no=?",Integer.class,s.entity())).isZero();
    }

    /** R5：App 与 C 端的旧入驻申请写口与 S5a 同一开关；按生产缺省（只读）打开验证，不写 mch_entity_apply。 */
    @Test void legacyApplyWritesFollowTheReadOnlySwitch() throws Exception {
        var s=shop();
        var guard=context.getBean(LegacyApplyGuard.class);
        ReflectionTestUtils.setField(guard,"readOnly",true);
        try {
            String body="{\"name\":\"Legacy\",\"subject\":\"INDIVIDUAL_BIZ\",\"contactName\":\"Owner\",\"contactPhone\":\"13900000000\"}";
            var app=json.readTree(mvc().perform(post("/biz/merchant/apply").header("Authorization","Bearer "+s.token())
                    .header("X-Store-No",s.store()).contentType(MediaType.APPLICATION_JSON).content(body))
                    .andReturn().getResponse().getContentAsString());
            assertThat(app.path("code").asInt()).as(app.toString()).isEqualTo(10426);
            assertThat(app.path("data").path("reason").asString()).isEqualTo("LEGACY_APPLY_READ_ONLY");
            String consumer=TestLogin.consumer(mvc(),json,otp,"159"+String.format("%08d",Math.abs(UUID.randomUUID().hashCode()%100000000)));
            var mp=json.readTree(mvc().perform(post("/mp/merchant/apply").header("Authorization","Bearer "+consumer)
                    .contentType(MediaType.APPLICATION_JSON).content(body)).andReturn().getResponse().getContentAsString());
            assertThat(mp.path("code").asInt()).as(mp.toString()).isEqualTo(10409);
            var edit=json.readTree(mvc().perform(post("/mp/merchant/apply/MA-NONE").header("Authorization","Bearer "+consumer)
                    .contentType(MediaType.APPLICATION_JSON).content(body)).andReturn().getResponse().getContentAsString());
            assertThat(edit.path("data").path("reason").asString()).isEqualTo("LEGACY_APPLY_READ_ONLY");
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM mch_entity_apply WHERE entity_no=?",Integer.class,s.entity())).isZero();
        } finally {
            ReflectionTestUtils.setField(guard,"readOnly",false);
        }
    }
}
