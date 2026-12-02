package ai.neargo.shop.scenario;

import ai.neargo.shop.common.BizDetailedException;
import ai.neargo.shop.common.OtpStore;
import ai.neargo.shop.merchant.plan.mapper.PlanMappers.EntityPlanMapper;
import ai.neargo.shop.spi.user.StoreAvailability;
import ai.neargo.shop.spi.user.StoreDirectoryPort;
import ai.neargo.shop.support.TestLogin;
import ai.neargo.shop.support.TestPlan;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 门店状态三维拆分（TDD-门店状态三维拆分 §5）：生命周期 / 营业 / 下线 各管各的，谁改谁的那一维。
 *
 * <p>每条用例守的都是「改了一维、别的维不能跟着动」：旧模型里一个 status 字段承载全部，
 * 解除下线会把商家自停的店一并开回来，主体解冻会把运营单独停的店一并恢复。
 */
@SpringBootTest
@ActiveProfiles("test")
class StoreStateSplitFlowTest {

    @Autowired
    private OtpStore otpStore;

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private ObjectMapper json;

    @Autowired
    private EntityPlanMapper planMapper;

    @Autowired
    private StoreDirectoryPort storeDirectory;

    private MockMvc mvc() {
        return MockMvcBuilders.webAppContextSetup(context)
                .apply(SecurityMockMvcConfigurers.springSecurity())
                .build();
    }

    // ---------------------------------------------------------------- AC1 / AC2 商家启停

    @Test
    @DisplayName("AC1/AC2 商家停用只写 DISABLED；下线中的店启用被拒（70021），解除只清下线、DISABLED 保留")
    void disableEnableAndRestoreKeepLifecycle() throws Exception {
        String biz = merchant("18600731001", "三维·启停");
        String merchantNo = merchantNoOf(biz);
        TestPlan.grantPro(planMapper, merchantNo);
        String storeB = createStore(biz, "三维·启停分店");
        String ops = opsLogin();

        // AC1：停用 → lifecycle=DISABLED，营业维与下线维不动
        JsonNode disabled = setStatus(biz, storeB, "{\"lifecycle\":\"DISABLED\"}");
        assertThat(disabled.get("code").asInt()).isZero();
        JsonNode st = opsRow(ops, merchantNo, storeB).get("state");
        assertThat(st.get("lifecycle").asString()).isEqualTo("DISABLED");
        assertThat(st.get("businessState").asString()).isEqualTo("OPEN");
        assertThat(st.get("offline").asBoolean()).isFalse();
        assertThat(st.get("acceptingOrders").asBoolean()).isFalse();
        // 停用的店不接新单，已有单照常履约（端口可用度码 READONLY）
        assertThat(storeDirectory.statuses(java.util.List.of(storeB))).containsEntry(storeB, "READONLY");

        // 运营在它停用期间把它强制下线
        violateOffline(ops, merchantNo, storeB);
        assertThat(opsRow(ops, merchantNo, storeB).get("state").get("offline").asBoolean()).isTrue();

        // AC2：下线中的店商家不能自己启用
        assertThat(setStatus(biz, storeB, "{\"lifecycle\":\"ACTIVE\"}").get("code").asInt()).isEqualTo(70021);

        // AC4：解除只清 offline_violation_no —— 商家自停的 DISABLED 不能被平台顺手开回来
        mvc().perform(post("/ops/store/restore").contentType(org.springframework.http.MediaType.APPLICATION_JSON).content("{\"storeNo\":\"" + storeB + "\"}").header("Authorization", "Bearer " + ops))
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.status").value("DISABLED"))
                .andExpect(jsonPath("$.data.state.offline").value(false))
                .andExpect(jsonPath("$.data.offlineViolationNo").doesNotExist());
        // 没下线的店再解除 → 拒
        String again = mvc().perform(post("/ops/store/restore").contentType(org.springframework.http.MediaType.APPLICATION_JSON).content("{\"storeNo\":\"" + storeB + "\"}")
                        .header("Authorization", "Bearer " + ops))
                .andReturn().getResponse().getContentAsString();
        assertThat(json.readTree(again).get("code").asInt()).isNotEqualTo(0);

        // 商家自己启用 → ACTIVE、能接单；旧形状 {"active":true} 仍可用
        assertThat(setStatus(biz, storeB, "{\"active\":true}").get("code").asInt()).isZero();
        assertThat(opsRow(ops, merchantNo, storeB).get("state").get("acceptingOrders").asBoolean()).isTrue();
    }

    // ---------------------------------------------------------------- AC4 下线留痕

    @Test
    @DisplayName("AC4 强制下线把违规号写进 offline_violation_no，生命周期不动；筛选 offline=true 能找到")
    void offlineRecordsViolationNo() throws Exception {
        String biz = merchant("18600731011", "三维·下线");
        String merchantNo = merchantNoOf(biz);
        String store = defaultStoreNo(biz);
        String ops = opsLogin();

        violateOffline(ops, merchantNo, store);
        JsonNode row = opsRow(ops, merchantNo, store);
        assertThat(row.get("status").asString()).isEqualTo("ACTIVE");
        assertThat(row.get("offlineViolationNo").asString()).isNotBlank();
        assertThat(row.get("state").get("offline").asBoolean()).isTrue();
        assertThat(row.get("state").get("acceptingOrders").asBoolean()).isFalse();
        assertThat(storeDirectory.statuses(java.util.List.of(store))).containsEntry(store, "SUSPENDED");

        // 同一家店再下线一次 → 拒（违规号只挂一个，解除才能再处置）
        String twice = mvc().perform(post("/ops/merchant/violations")
                        .header("Authorization", "Bearer " + ops)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"merchantNo\":\"" + merchantNo + "\",\"type\":\"SERVICE\",\"action\":\"STORE_OFFLINE\","
                                + "\"storeNo\":\"" + store + "\",\"detail\":\"重复\"}"))
                .andReturn().getResponse().getContentAsString();
        assertThat(json.readTree(twice).get("code").asInt()).isNotEqualTo(0);

        JsonNode offline = opsList(ops, merchantNo, Map.of("offline", "true"));
        assertThat(offline).hasSize(1);
        assertThat(offline.get(0).get("storeNo").asString()).isEqualTo(store);
        assertThat(opsList(ops, merchantNo, Map.of("offline", "false"))).isEmpty();
    }

    // ---------------------------------------------------------------- AC3 停业

    @Test
    @DisplayName("AC3 运营停业要原因；停业的店不接单（70110 reason=PAUSED），恢复后接单")
    void pauseRequiresReasonAndRejectsOrders() throws Exception {
        String biz = merchant("18600731021", "三维·停业");
        String merchantNo = merchantNoOf(biz);
        String store = defaultStoreNo(biz);
        String ops = opsLogin();

        // 没原因 → 拒
        assertThat(businessState(ops, store, "PAUSED", "").get("code").asInt()).isNotEqualTo(0);
        // 非法状态 → 拒
        assertThat(businessState(ops, store, "CLOSED", "x").get("code").asInt()).isNotEqualTo(0);

        JsonNode paused = businessState(ops, store, "PAUSED", "食安抽检");
        assertThat(paused.get("code").asInt()).isZero();
        JsonNode st = paused.get("data").get("state");
        assertThat(st.get("lifecycle").asString()).isEqualTo("ACTIVE");
        assertThat(st.get("businessState").asString()).isEqualTo("PAUSED");
        assertThat(st.get("pauseReason").asString()).isEqualTo("OPS");
        assertThat(st.get("acceptingOrders").asBoolean()).isFalse();
        assertThat(paused.get("data").get("pausedAt").asLong()).isPositive();

        // 下单闸门读同一个定义：停业 → 70110，reason=PAUSED
        var state = storeDirectory.state(store).orElseThrow();
        assertThatThrownBy(() -> StoreAvailability.requireAcceptingOrders(state))
                .isInstanceOfSatisfying(BizDetailedException.class, e -> {
                    assertThat(e.errorCode().code()).isEqualTo(70110);
                    assertThat(e.details()).containsEntry("reason", "PAUSED");
                });
        // 已有单照常履约：端口码 READONLY（不是 SUSPENDED）
        assertThat(storeDirectory.statuses(java.util.List.of(store))).containsEntry(store, "READONLY");

        // 筛选：businessState=PAUSED / acceptingOrders=false 都能找到它
        assertThat(opsList(ops, merchantNo, Map.of("businessState", "PAUSED"))).hasSize(1);
        assertThat(opsList(ops, merchantNo, Map.of("acceptingOrders", "true"))).isEmpty();

        // B 端门店列表也带 state 块
        String list = mvc().perform(get("/biz/store/list").header("Authorization", "Bearer " + biz))
                .andReturn().getResponse().getContentAsString();
        assertThat(json.readTree(list).get("data").get(0).get("state").get("businessState").asString())
                .isEqualTo("PAUSED");

        JsonNode open = businessState(ops, store, "OPEN", "复检通过");
        assertThat(open.get("data").get("state").get("acceptingOrders").asBoolean()).isTrue();
        assertThat(open.get("data").get("state").get("pauseReason").isNull()).isTrue();
        assertThat(opsList(ops, merchantNo, Map.of("acceptingOrders", "true"))).hasSize(1);
    }

    // ---------------------------------------------------------------- AC5 关店

    @Test
    @DisplayName("AC5 关店是终态：CLOSED 后不能停业/启用；默认店不能直接关")
    void closedIsTerminal() throws Exception {
        String biz = merchant("18600731031", "三维·关店");
        String merchantNo = merchantNoOf(biz);
        TestPlan.grantPro(planMapper, merchantNo);
        String storeB = createStore(biz, "三维·关店分店");
        String storeA = defaultStoreNo(biz);
        String ops = opsLogin();

        assertThat(close(ops, storeA).get("code").asInt()).as("默认店要先转默认").isNotEqualTo(0);

        JsonNode closed = close(ops, storeB);
        assertThat(closed.get("code").asInt()).isZero();
        assertThat(closed.get("data").get("status").asString()).isEqualTo("CLOSED");
        assertThat(closed.get("data").get("state").get("acceptingOrders").asBoolean()).isFalse();
        // 重复关幂等
        assertThat(close(ops, storeB).get("code").asInt()).isZero();

        assertThat(businessState(ops, storeB, "PAUSED", "x").get("code").asInt()).isNotEqualTo(0);
        assertThat(setStatus(biz, storeB, "{\"lifecycle\":\"ACTIVE\"}").get("code").asInt()).isNotEqualTo(0);
        assertThat(opsList(ops, merchantNo, Map.of("lifecycle", "CLOSED"))).hasSize(1);
    }

    // ---------------------------------------------------------------- AC6 主体冻结级联

    @Test
    @DisplayName("AC6 主体冻结把营业中的店停成 ENTITY_FROZEN；解冻只恢复这些，运营单独停的店不跟着开")
    void entityFreezeCascades() throws Exception {
        String biz = merchant("18600731041", "三维·冻结");
        String merchantNo = merchantNoOf(biz);
        TestPlan.grantPro(planMapper, merchantNo);
        String storeB = createStore(biz, "三维·冻结分店");
        String storeA = defaultStoreNo(biz);
        String ops = opsLogin();

        assertThat(businessState(ops, storeB, "PAUSED", "运营单独停").get("code").asInt()).isZero();

        merchantStatus(ops, merchantNo, "FROZEN");
        JsonNode a = opsRow(ops, merchantNo, storeA).get("state");
        assertThat(a.get("businessState").asString()).isEqualTo("PAUSED");
        assertThat(a.get("pauseReason").asString()).isEqualTo("ENTITY_FROZEN");
        assertThat(a.get("lifecycle").asString()).as("冻结不改生命周期").isEqualTo("ACTIVE");
        assertThat(opsRow(ops, merchantNo, storeB).get("state").get("pauseReason").asString()).isEqualTo("OPS");

        // 主体冻结停的店不能单店恢复 —— 那等于绕过主体处置
        assertThat(businessState(ops, storeA, "OPEN", "想单开").get("code").asInt()).isNotEqualTo(0);

        merchantStatus(ops, merchantNo, "ACTIVE");
        JsonNode a2 = opsRow(ops, merchantNo, storeA).get("state");
        assertThat(a2.get("businessState").asString()).isEqualTo("OPEN");
        assertThat(a2.get("acceptingOrders").asBoolean()).isTrue();
        JsonNode b2 = opsRow(ops, merchantNo, storeB).get("state");
        assertThat(b2.get("businessState").asString()).isEqualTo("PAUSED");
        assertThat(b2.get("pauseReason").asString()).isEqualTo("OPS");
    }

    // ---------------------------------------------------------------- 装配

    private JsonNode setStatus(String biz, String storeNo, String body) throws Exception {
        return json.readTree(mvc().perform(post("/biz/store/status")
                        .header("Authorization", "Bearer " + biz)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body.replaceFirst("\\{", "{\"storeNo\":\"" + storeNo + "\",")))
                .andReturn().getResponse().getContentAsString());
    }

    private JsonNode businessState(String ops, String storeNo, String state, String reason) throws Exception {
        return json.readTree(mvc().perform(post("/ops/store/business-state")
                        .header("Authorization", "Bearer " + ops)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"storeNo\":\"" + storeNo + "\",\"state\":\"" + state
                                + "\",\"reason\":\"" + reason + "\"}"))
                .andReturn().getResponse().getContentAsString());
    }

    private JsonNode close(String ops, String storeNo) throws Exception {
        return json.readTree(mvc().perform(post("/ops/store/close")
                        .header("Authorization", "Bearer " + ops)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"storeNo\":\"" + storeNo + "\",\"reason\":\"撤店\"}"))
                .andReturn().getResponse().getContentAsString());
    }

    private void merchantStatus(String ops, String merchantNo, String status) throws Exception {
        mvc().perform(post("/ops/merchant/status")
                        .header("Authorization", "Bearer " + ops)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"merchantNo\":\"" + merchantNo + "\",\"status\":\"" + status + "\",\"remark\":\"三维拆分测试\"}"))
                .andExpect(jsonPath("$.code").value(0));
    }

    private void violateOffline(String ops, String merchantNo, String storeNo) throws Exception {
        mvc().perform(post("/ops/merchant/violations")
                        .header("Authorization", "Bearer " + ops)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"merchantNo\":\"" + merchantNo + "\",\"type\":\"SERVICE\",\"action\":\"STORE_OFFLINE\","
                                + "\"storeNo\":\"" + storeNo + "\",\"detail\":\"三维拆分测试\"}"))
                .andExpect(jsonPath("$.code").value(0));
    }

    private JsonNode opsList(String ops, String merchantNo, Map<String, String> filters) throws Exception {
        var req = get("/ops/stores").param("merchantNo", merchantNo).header("Authorization", "Bearer " + ops);
        filters.forEach(req::param);
        String body = mvc().perform(req).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        JsonNode root = json.readTree(body);
        assertThat(root.get("code").asInt()).as(body).isZero();
        return root.get("data").get("records");
    }

    private JsonNode opsRow(String ops, String merchantNo, String storeNo) throws Exception {
        for (JsonNode r : opsList(ops, merchantNo, Map.of())) {
            if (storeNo.equals(r.get("storeNo").asString())) {
                return r;
            }
        }
        throw new AssertionError("运营列表里没有门店 " + storeNo);
    }

    private String defaultStoreNo(String token) throws Exception {
        String body = mvc().perform(get("/biz/store/list").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        for (JsonNode r : json.readTree(body).get("data")) {
            if (r.get("isDefault").asBoolean()) {
                return r.get("storeNo").asString();
            }
        }
        return json.readTree(body).get("data").get(0).get("storeNo").asString();
    }

    private String createStore(String token, String name) throws Exception {
        String body = mvc().perform(post("/biz/store/create").header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"" + name + "\",\"address\":\"某某路 9 号\"}"))
                .andExpect(jsonPath("$.code").value(0))
                .andReturn().getResponse().getContentAsString();
        return json.readTree(body).get("data").get("storeNo").asString();
    }

    private String merchantNoOf(String bizToken) throws Exception {
        String body = mvc().perform(get("/biz/merchant/profile").header("Authorization", "Bearer " + bizToken))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return json.readTree(body).get("data").get("merchantNo").asString();
    }

    private String merchant(String phone, String name) throws Exception {
        String user = TestLogin.consumer(mvc(), json, otpStore, phone);
        String body = mvc().perform(post("/mp/merchant/apply").header("Authorization", "Bearer " + user)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"" + name + "\",\"subject\":\"INDIVIDUAL_BIZ\","
                                + "\"contactName\":\"张三\",\"contactPhone\":\"13900000000\","
                                + "\"category\":\"食品\",\"serviceScope\":\"COMMUNITY\","
                                + "\"communityNos\":[\"CM001\"]}"))
                .andExpect(jsonPath("$.code").value(0))
                .andReturn().getResponse().getContentAsString();
        String applyNo = json.readTree(body).get("data").get("applyNo").asString();
        mvc().perform(post("/ops/merchant/apply/" + applyNo + "/audit")
                .header("Authorization", "Bearer " + opsLogin())
                .contentType(MediaType.APPLICATION_JSON).content("{\"approved\":true}"));
        return TestLogin.merchantOwner(mvc(), json, otpStore, phone);
    }

    private String opsLogin() throws Exception {
        return TestLogin.admin(mvc(), json);
    }
}
