package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import ai.neargo.shop.common.OtpStore;
import ai.neargo.shop.spi.user.StoreDirectoryPort;
import ai.neargo.shop.support.TestLogin;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** 门店对外电话（TDD-门店对外电话）：店主自己填，才给顾客看；联系人的号码不顶替。 */
@SpringBootTest
@ActiveProfiles("test")
class StorePublicPhoneFlowTest {
    private static final String CONTACT = "0912-000-111";

    @Autowired private OtpStore otpStore;
    @Autowired private WebApplicationContext context;
    @Autowired private ObjectMapper json;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private StoreDirectoryPort stores;

    private MockMvc mvc;
    private String token;
    private String storeNo;

    @Test
    void onlyWhatTheOwnerFillsInReachesCustomers() throws Exception {
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .apply(org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity())
                .build();
        token = TestLogin.merchantOwner(mvc, json, otpStore, "19600168051");
        String entityNo = data(send(post("/biz/merchant/quick-start"), "{\"storeName\":\"对外电话的店\"}"))
                .get("merchantNo").asString();
        storeNo = jdbc.queryForObject("SELECT store_no FROM mch_store WHERE entity_no=?", String.class, entityNo);

        // 快速开的店还没营业，顾客那边查不到；这里直接开通
        jdbc.update("UPDATE mch_entity SET status='ACTIVE' WHERE entity_no=?", entityNo);
        jdbc.update("UPDATE mch_store SET status='ACTIVE' WHERE store_no=?", storeNo);

        var before = data(send(get("/biz/store/settings"), null));
        assertThat(before.get("allowedActions").toString()).contains("EDIT_PUBLIC_PHONE");
        data(send(post("/biz/store/settings/contact"), "{\"expectedVersion\":\"" + version(before, "CONTACT")
                + "\",\"contactName\":\"小美\",\"contactPhone\":\"" + CONTACT + "\"}"));
        assertThat(card().publicPhone()).as("只填了联系人电话，顾客看不到任何号码").isNull();

        // 改过联系人，对外电话那一节的版本不受影响
        var saved = data(save(version(before, "PUBLIC_PHONE"), " 02-2345-6789 #12 "));
        assertThat(saved.get("profile").get("publicPhone").asString()).isEqualTo("02-2345-6789 #12");
        assertThat(saved.get("profile").get("contactPhone").asString()).isEqualTo(CONTACT);
        assertThat(card().publicPhone()).isEqualTo("02-2345-6789 #12");

        assertThat(save(version(before, "PUBLIC_PHONE"), "02-0000-0000").get("code").asInt())
                .as("拿旧版本再存").isEqualTo(10409);
        assertThat(save(version(saved, "PUBLIC_PHONE"), "找小美").get("code").asInt()).isEqualTo(10400);
        assertThat(card().publicPhone()).isEqualTo("02-2345-6789 #12");

        data(save(version(saved, "PUBLIC_PHONE"), ""));
        assertThat(card().publicPhone()).as("清掉后不退回联系人电话").isNull();
    }

    private StoreDirectoryPort.StoreCard card() {
        return stores.cards(List.of(storeNo)).get(storeNo);
    }

    private JsonNode save(String version, String phone) throws Exception {
        return send(post("/biz/store/settings/public-phone"),
                "{\"expectedVersion\":\"" + version + "\",\"publicPhone\":\"" + phone + "\"}");
    }

    private static String version(JsonNode view, String section) {
        return view.get("sectionVersions").get(section).asString();
    }

    private JsonNode send(MockHttpServletRequestBuilder request, String body) throws Exception {
        request.header("Authorization", "Bearer " + token).contentType(MediaType.APPLICATION_JSON);
        if (storeNo != null) { request.header("X-Store-No", storeNo); }
        if (body != null) { request.content(body); }
        return json.readTree(mvc.perform(request).andReturn().getResponse()
                .getContentAsString(java.nio.charset.StandardCharsets.UTF_8));
    }

    private static JsonNode data(JsonNode response) {
        assertThat(response.get("code").asInt()).as(response.toString()).isZero();
        return response.get("data");
    }
}
