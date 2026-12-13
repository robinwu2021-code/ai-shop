package ai.neargo.shop.commercebridge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.common.OtpStore;
import ai.neargo.shop.portal.biz.BizFoundationController;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 本机切店（09-API设计 §4，TDD-n_base四域落地 AC13）：服务端改绑设备当前门店，返回新店上下文。
 *
 * <p>上下文本身由 {@code GET /biz/store/context} 渲染（这里替身掉，它要整套商城持久层）；
 * 测的是改绑、授权、幂等、门店状态，以及渲染那一刻本次请求已经站在新店里。
 */
@SpringBootTest(
        properties = {
            "shop.auth.token-store=db",
            "shop.pos-pin.pepper=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
            "shop.sms.stub=true",
            "commerce.enabled=true",
            "commerce.access.active-key-id=test",
            "commerce.access.keys.test=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
            "spring.autoconfigure.exclude=ai.neargo.commerce.starter.CommercePersistenceAutoConfiguration,"
                + "ai.neargo.commerce.starter.CommerceStoreRelinkAutoConfiguration,"
                + "ai.neargo.common.security.SecurityAutoConfiguration,ai.neargo.common.security.SessionStoreAutoConfiguration,"
                + "ai.neargo.common.data.DataAutoConfiguration",
            "spring.datasource.url=jdbc:h2:mem:device_switch;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1"
        })
@ActiveProfiles("test")
class DeviceStoreSwitchTest {

    @org.springframework.boot.test.context.TestConfiguration(proxyBeanMethods = false)
    static class TestPersistence {
        @org.springframework.context.annotation.Bean
        ai.neargo.commerce.core.spi.CommerceUnitOfWork uow(
                javax.sql.DataSource ds, org.springframework.transaction.PlatformTransactionManager manager) {
            return new ai.neargo.commerce.persistence.JdbcCommerceUnitOfWork(ds, manager);
        }
    }

    @Autowired WebApplicationContext context;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired OtpStore otp;
    @MockitoBean BizFoundationController foundation;
    MockMvc mvc;
    /** 渲染上下文那一刻，本次请求的当前门店 */
    final List<String> renderedIn = new ArrayList<>();

    @BeforeEach
    void setup() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        renderedIn.clear();
        when(foundation.context(anyString(), org.mockito.ArgumentMatchers.isNull())).thenAnswer(call -> {
            renderedIn.add(call.getArgument(0) + "@" + BizContext.current().currentStoreNo());
            return null;
        });
    }

    private String login(String phone) throws Exception {
        mvc.perform(post("/biz/auth/otp/send").contentType(MediaType.APPLICATION_JSON)
                .content("{\"phone\":\"" + phone + "\"}"));
        var body = mvc.perform(post("/biz/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"grantType\":\"PHONE_OTP\",\"principal\":\"" + phone + "\",\"agreed\":true,"
                                + "\"credential\":\"" + otp.peek(phone).orElseThrow() + "\"}"))
                .andReturn().getResponse().getContentAsString();
        return json.readTree(body).path("data").path("token").asText();
    }

    /** 快速开店后重新登录；返回 {令牌, 门店, 主体} */
    private String[] owner(String phone) throws Exception {
        JsonNode profile = json.readTree(mvc.perform(post("/biz/merchant/quick-start")
                        .header("Authorization", "Bearer " + login(phone)).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"storeName\":\"Switch shop\"}"))
                .andReturn().getResponse().getContentAsString()).path("data");
        String store = profile.path("currentStoreNo").asText();
        String entity = jdbc.queryForObject("SELECT entity_no FROM mch_store WHERE store_no=?", String.class, store);
        return new String[] {login(phone), store, entity};
    }

    private JsonNode send(MockHttpServletRequestBuilder req, String[] who, String device) throws Exception {
        req.header("Authorization", "Bearer " + who[0]).header("X-Store-No", who[1]);
        if (device != null) req.header("X-Device-Id", device);
        return json.readTree(mvc.perform(req).andReturn().getResponse().getContentAsString());
    }

    private JsonNode switchTo(String[] who, String device, String key, String store) throws Exception {
        return send(post("/biz/devices/current/store").header("Idempotency-Key", key)
                .contentType(MediaType.APPLICATION_JSON).content("{\"storeNo\":\"" + store + "\"}"), who, device);
    }

    private Map<String, Object> binding(String device) {
        return jdbc.queryForMap("SELECT entity_no, store_no, status FROM mch_device_binding WHERE device_id=?", device);
    }

    @Test
    void switchRebindsTheDeviceAndRendersTheNewStoresContext() throws Exception {
        String[] owner = owner("15965030001");
        String second = "SW" + System.nanoTime() % 1_000_000_000L;
        jdbc.update("INSERT INTO mch_store(tenant_no, store_no, entity_no, name, status, is_default)"
                + " VALUES('MAIN', ?, ?, 'Second shop', 'ACTIVE', 0)", second, owner[2]);

        JsonNode ok = switchTo(owner, "DEV-1", "K1", second);
        assertEquals(0, ok.path("code").asInt(-1), ok.toString());
        assertEquals(List.of(second + "@" + second), renderedIn, "上下文按新店渲染，且渲染时本次请求已站在新店里");
        assertEquals(Map.of("ENTITY_NO", owner[2], "STORE_NO", second, "STATUS", "BOUND"), upper(binding("DEV-1")));

        // 同键同店重放照常成功；同键换店拒绝
        assertEquals(0, switchTo(owner, "DEV-1", "K1", second).path("code").asInt(-1));
        assertEquals(10409, switchTo(owner, "DEV-1", "K1", owner[1]).path("code").asInt(-1));
        assertEquals(0, switchTo(owner, "DEV-1", "K2", owner[1]).path("code").asInt(-1));
        assertEquals(owner[1], binding("DEV-1").get("store_no"));

        // 别人的店：解析不进去 = 无授权，绑定不动
        String[] other = owner("15965030002");
        assertEquals(10403, switchTo(owner, "DEV-1", "K3", other[1]).path("code").asInt(-1));
        assertEquals(owner[1], binding("DEV-1").get("store_no"));

        // 不是营业中的店不能切
        jdbc.update("UPDATE mch_store SET status='DISABLED' WHERE store_no=?", second);
        assertEquals(10409, switchTo(owner, "DEV-1", "K4", second).path("code").asInt(-1));

        // 设备号必带
        assertEquals(10400, switchTo(owner, null, "K5", owner[1]).path("code").asInt(-1));
    }

    @Test
    void unbindNeedsAccessToTheDevicesCurrentStore() throws Exception {
        String[] owner = owner("15965030011");
        String[] other = owner("15965030012");
        assertEquals(0, switchTo(owner, "DEV-2", "U1", owner[1]).path("code").asInt(-1));

        assertEquals(10403, send(delete("/biz/devices/current"), other, "DEV-2").path("code").asInt(-1));
        assertEquals("BOUND", binding("DEV-2").get("status"));

        assertEquals(0, send(delete("/biz/devices/current"), owner, "DEV-2").path("code").asInt(-1));
        var row = binding("DEV-2");
        assertEquals("UNBOUND", row.get("status"));
        assertNull(row.get("store_no"));
        // 已解绑再解：照常成功
        assertEquals(0, send(delete("/biz/devices/current"), other, "DEV-2").path("code").asInt(-1));
        assertFalse(renderedIn.isEmpty());
    }

    /** 19 号方案 A3/A4：切店响应带门店代码与设备密钥；同键重放给回同一个；改绑换新、旧的作废；解绑清密钥 */
    @Test
    void switchIssuesLoginCodeAndDeviceSecret() throws Exception {
        String[] owner = owner("15965030021");
        JsonNode first = switchTo(owner, "DEV-3", "S1", owner[1]);
        assertEquals(0, first.path("code").asInt(-1), first.toString());
        String token = first.path("data").path("deviceToken").asText();
        assertEquals(43, token.length(), "32 字节 base64url");
        assertEquals(jdbc.queryForObject("SELECT login_code FROM mch_store WHERE store_no=?", String.class, owner[1]),
                first.path("data").path("loginCode").asText());
        assertEquals(64, secretHash("DEV-3").length());
        org.junit.jupiter.api.Assertions.assertNotEquals(token, secretHash("DEV-3"), "库里只存哈希");

        assertEquals(token, switchTo(owner, "DEV-3", "S1", owner[1]).path("data").path("deviceToken").asText(),
                "同键重放 10 分钟内给回同一个");
        String fresh = switchTo(owner, "DEV-3", "S2", owner[1]).path("data").path("deviceToken").asText();
        org.junit.jupiter.api.Assertions.assertNotEquals(token, fresh);

        assertEquals(0, send(delete("/biz/devices/current"), owner, "DEV-3").path("code").asInt(-1));
        assertNull(secretHash("DEV-3"), "解绑清密钥");
    }

    private String secretHash(String device) {
        return jdbc.queryForObject("SELECT device_secret_hash FROM mch_device_binding WHERE device_id=?", String.class, device);
    }

        private static Map<String, Object> upper(Map<String, Object> row) {
        var out = new java.util.HashMap<String, Object>();
        row.forEach((k, v) -> out.put(k.toUpperCase(java.util.Locale.ROOT), v));
        return out;
    }
}
