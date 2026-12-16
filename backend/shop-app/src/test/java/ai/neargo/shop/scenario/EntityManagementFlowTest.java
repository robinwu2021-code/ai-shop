package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import ai.neargo.shop.common.OtpStore;
import ai.neargo.shop.spi.pay.CollectingAccountPort;
import ai.neargo.shop.support.TestLogin;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 主体与身分对齐 pocket（09-API设计 §1、§2；TDD-n_base四域落地 WP5）：
 * 新建主体归进建它的人的集团；主体列表带集团号与进件就绪；身分列表带集团号与默认标；主体形态只收三个新值、旧值读时映射。
 */
@SpringBootTest
@ActiveProfiles("test")
class EntityManagementFlowTest {
    @Autowired WebApplicationContext context;
    @Autowired ObjectMapper json;
    @Autowired OtpStore otp;
    @Autowired JdbcTemplate jdbc;
    @MockitoBean CollectingAccountPort collecting;

    MockMvc mvc() {
        return MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    String login() throws Exception {
        String phone = "158" + String.format("%08d", Math.abs(UUID.randomUUID().hashCode() % 100000000));
        return TestLogin.merchantOwner(mvc(), json, otp, phone);
    }

    JsonNode create(String token, String key, String name, String legalForm) throws Exception {
        return send(post("/biz/entities").contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(
                Map.of("requestNo", key, "name", name, "legalForm", legalForm))), token);
    }

    JsonNode send(org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder req, String token)
            throws Exception {
        return json.readTree(mvc().perform(req.header("Authorization", "Bearer " + token))
                .andReturn().getResponse().getContentAsString());
    }

    @Test
    void createdEntitiesJoinTheCreatorsGroupAndListCarriesGroupAndPaymentReadiness() throws Exception {
        String token = login();
        var first = create(token, "GRP-1", "First", "ENTERPRISE");
        assertThat(first.path("code").asInt()).as(first.toString()).isZero();
        String e1 = first.path("data").path("entity").path("entityNo").asString();
        String e2 = create(token, "GRP-2", "Second", "INDIVIDUAL").path("data").path("entity").path("entityNo").asString();

        String owner = jdbc.queryForObject("SELECT login_no FROM mch_account WHERE entity_no=? AND is_owner=1",
                String.class, e1);
        String group = jdbc.queryForObject("SELECT management_no FROM mch_group WHERE owner_actor_no=?",
                String.class, "USER:" + owner);
        assertThat(jdbc.queryForObject("SELECT management_no FROM mch_entity WHERE entity_no=?", String.class, e1))
                .isEqualTo(group);
        assertThat(jdbc.queryForObject("SELECT management_no FROM mch_entity WHERE entity_no=?", String.class, e2))
                .as("同一个人建的第二个主体进同一个集团，不另建").isEqualTo(group);

        when(collecting.livePayMerchantNos(anyString())).thenReturn(Set.of());
        when(collecting.livePayMerchantNos(e1)).thenReturn(Set.of("PM1"));
        var listed = send(get("/biz/entities"), token);
        assertThat(listed.path("code").asInt()).as(listed.toString()).isZero();
        Map<String, JsonNode> byNo = new java.util.HashMap<>();
        listed.path("data").valueStream().forEach(e -> byNo.put(e.path("entityNo").asString(), e));
        assertThat(byNo.get(e1).path("managementNo").asString()).isEqualTo(group);
        assertThat(byNo.get(e1).path("paymentReady").asBoolean()).isTrue();
        assertThat(byNo.get(e2).path("paymentReady").asBoolean()).isFalse();
        assertThat(byNo.get(e2).path("status").asString()).isEqualTo("PENDING_LICENSE");

        // 身分列表（已登录切身分用）：老板身分带集团号，恰好一个默认
        var mine = send(get("/biz/auth/identities/mine"), token);
        assertThat(mine.path("code").asInt()).as(mine.toString()).isZero();
        var identities = mine.path("data").path("identities");
        assertThat(identities.size()).isEqualTo(1);
        assertThat(identities.get(0).path("managementNo").asString()).isEqualTo(group);
        assertThat(identities.get(0).path("isDefault").asBoolean()).isTrue();
        assertThat(mine.path("data").path("ticket").asString()).as("切身分的票据照旧给").isNotBlank();
    }

    @Test
    void legalFormAcceptsOnlyTheThreeNewValuesAndReadsLegacyValuesAsNew() throws Exception {
        String token = login();
        for (String legacy : new String[] {"COMPANY", "SOLE", "PERSONAL", "MICRO"}) {
            assertThat(create(token, "LF-" + legacy, "Legacy", legacy).path("code").asInt())
                    .as("写入不收旧值 " + legacy).isEqualTo(10400);
        }
        var natural = create(token, "LF-NP", "Natural", "NATURAL_PERSON");
        assertThat(natural.path("code").asInt()).as(natural.toString()).isZero();
        assertThat(natural.path("data").path("entity").path("legalForm").asString()).isEqualTo("NATURAL_PERSON");
        String no = natural.path("data").path("entity").path("entityNo").asString();

        when(collecting.livePayMerchantNos(anyString())).thenReturn(Set.of());
        Map<String, String> legacyToNew = Map.of("COMPANY", "ENTERPRISE", "SOLE", "INDIVIDUAL",
                "PERSONAL", "NATURAL_PERSON", "MICRO", "NATURAL_PERSON");
        for (var e : legacyToNew.entrySet()) {
            jdbc.update("UPDATE mch_entity SET legal_form=? WHERE entity_no=?", e.getKey(), no);
            var listed = send(get("/biz/entities"), token);
            assertThat(listed.path("data").get(0).path("legalForm").asString()).as("旧值 " + e.getKey())
                    .isEqualTo(e.getValue());
        }
    }
}
