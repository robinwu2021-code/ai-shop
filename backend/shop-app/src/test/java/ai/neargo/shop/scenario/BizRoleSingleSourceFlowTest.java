package ai.neargo.shop.scenario;

import ai.neargo.shop.merchant.service.OwnershipTransferService;
import ai.neargo.shop.support.TestLogin;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

/**
 * TDD-B端角色授权单一真源：B 端判权只认 mch_role / mch_role_point / mch_grant，老板两层各存一处，
 * 运营端角色只在 sys_role_member；09 §6 员工与角色端点的契约。
 */
@SpringBootTest
@ActiveProfiles("test")
@DisplayName("B 端角色授权单一真源")
class BizRoleSingleSourceFlowTest {

    @Autowired private ai.neargo.shop.common.OtpStore otpStore;
    @Autowired private WebApplicationContext context;
    @Autowired private ObjectMapper json;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private OwnershipTransferService ownershipTransfer;

    private MockMvc mvc() {
        return MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    // ---------------------------------------------------------------- AC1 约束

    @Test
    @DisplayName("AC1 sys_role / sys_role_point 写不进 BIZ 行；授权行角色与权限码互斥")
    void biz_rows_are_rejected_by_check() {
        assertThatThrownBy(() -> jdbc.update("INSERT INTO sys_role(role_code, name, end_code, created_at, updated_at)"
                + " VALUES('BIZ_TRY', '试', 'BIZ', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)"))
                .isInstanceOf(DataAccessException.class).hasMessageContaining("ck_sys_role_not_biz");
        assertThatThrownBy(() -> jdbc.update("INSERT INTO sys_role_point(role_code, point_code, end_code, created_at,"
                + " updated_at) VALUES('BIZ_TRY', 'P', 'BIZ', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)"))
                .isInstanceOf(DataAccessException.class).hasMessageContaining("ck_sys_role_point_not_biz");
        assertThatThrownBy(() -> jdbc.update("INSERT INTO mch_grant(tenant_no, grant_no, management_no, actor_no,"
                + " resource_type, resource_no, grant_kind, role_code, permission_code, status)"
                + " VALUES('MAIN', 'G-CK-1', 'M-CK', 'MCH:X', 'STORE', 'S', 'ROLE', 'CLERK', 'biz:goods', 'ACTIVE')"))
                .isInstanceOf(DataAccessException.class).hasMessageContaining("ck_grant_kind");
        // 运营端行照常
        jdbc.update("INSERT INTO sys_role(role_code, name, end_code, created_at, updated_at)"
                + " VALUES('OPS_CK_OK', '试', 'OPS', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)");
        jdbc.update("DELETE FROM sys_role WHERE role_code='OPS_CK_OK'");
    }

    // ---------------------------------------------------------------- AC2 判权只按库

    @Test
    @DisplayName("AC2 运营改了预置角色的权限码，持有者下一个请求就按库判权（不回落代码里的静态表）")
    void builtin_role_points_in_db_decide_access() throws Exception {
        String owner = merchant("18700280001", "单一真源店");
        String store = firstStore(owner);
        String staffNo = addStaff(owner, "18700280011");
        grant(owner, staffNo, store, "COURIER", true);
        String staff = TestLogin.merchantStaff(mvc(), json, otpStore, "18700280011");
        mvc().perform(get("/biz/order").header("Authorization", "Bearer " + staff))
                .andExpect(jsonPath("$.code").value(0));

        String admin = TestLogin.admin(mvc(), json);
        try {
            mvc().perform(put("/ops/biz-role/points").header("Authorization", "Bearer " + admin)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"roleCode\":\"COURIER\",\"points\":[\"biz:ship\"]}"))
                    .andExpect(jsonPath("$.code").value(0))
                    .andExpect(jsonPath("$.data.perms[0]").value("biz:ship"));
            mvc().perform(get("/biz/order").header("Authorization", "Bearer " + staff))
                    .andExpect(jsonPath("$.code").value(70006));
            assertThat(perms(staff)).containsExactly("biz:ship");
        } finally {
            mvc().perform(put("/ops/biz-role/points").header("Authorization", "Bearer " + admin)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"roleCode\":\"COURIER\",\"points\":[\"biz:ship\",\"biz:order:view\"]}"))
                    .andExpect(jsonPath("$.code").value(0));
        }
        // 老板角色不可改，管人的码授不出去
        mvc().perform(put("/ops/biz-role/points").header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"roleCode\":\"OWNER\",\"points\":[\"biz:ship\"]}"))
                .andExpect(jsonPath("$.code").value(10403));
        mvc().perform(put("/ops/biz-role/points").header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"roleCode\":\"CLERK\",\"points\":[\"biz:store:admin\"]}"))
                .andExpect(jsonPath("$.code").value(70015));
        // 商家拿不到这个端点
        mvc().perform(put("/ops/biz-role/points").header("Authorization", "Bearer " + owner)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"roleCode\":\"CLERK\",\"points\":[\"biz:ship\"]}"))
                .andExpect(result -> assertThat(result.getResponse().getContentAsString()).doesNotContain("\"code\":0"));
    }

    // ---------------------------------------------------------------- AC3 老板不能停用

    @Test
    @DisplayName("AC3 主体老板不能被停用")
    void owner_cannot_be_disabled() throws Exception {
        String owner = merchant("18700280002", "老板停用店");
        String ownerAccount = jdbc.queryForObject("SELECT mch_account_no FROM mch_account WHERE entity_no=? AND is_owner=1",
                String.class, entityOf(owner));
        mvc().perform(post("/biz/staff/status").header("Authorization", "Bearer " + owner)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"mchAccountNo\":\"" + ownerAccount + "\",\"active\":false}"))
                .andExpect(jsonPath("$.code").value(10400));
        assertThat(jdbc.queryForObject("SELECT status FROM mch_account WHERE mch_account_no=?", String.class,
                ownerAccount)).isEqualTo("ACTIVE");
    }

    // ---------------------------------------------------------------- AC4 集团所有人

    @Test
    @DisplayName("AC4 集团所有人站在集团下另一个主体的门店里，按那个主体的老板解析")
    void group_owner_sees_all_entities_stores() throws Exception {
        String ownerA = merchant("18700280003", "集团甲店");
        String ownerB = merchant("18700280004", "集团乙店");
        String entityA = entityOf(ownerA);
        String entityB = entityOf(ownerB);
        String storeB = firstStore(ownerB);

        // 还不在一个集团：带乙的门店号回落到自己的主体
        assertThat(contextAt(ownerA, storeB).get("merchantNo").asString()).isEqualTo(entityA);

        String group = "MG-AC4-" + System.nanoTime() % 100000;
        jdbc.update("INSERT INTO mch_group(tenant_no, management_no, name, owner_actor_no, status,"
                + " bootstrap_source_account_no, auth_revision) VALUES('MAIN', ?, '集团', ?, 'ACTIVE', 'SYS', 0)",
                group, ownerActor(entityA));
        jdbc.update("UPDATE mch_entity SET management_no=? WHERE entity_no IN (?, ?)", group, entityA, entityB);

        JsonNode at = contextAt(ownerA, storeB);
        assertThat(at.get("merchantNo").asString()).isEqualTo(entityB);
        assertThat(at.get("currentStoreNo").asString()).isEqualTo(storeB);
        assertThat(at.get("owner").asBoolean()).isTrue();
        assertThat(at.get("perms").toString()).contains("*");
        // 乙的老板不是集团所有人：带甲的门店号仍回落到他自己的主体
        assertThat(contextAt(ownerB, firstStore(ownerA)).get("merchantNo").asString()).isEqualTo(entityB);
    }

    // ---------------------------------------------------------------- AC5 换负责人

    @Test
    @DisplayName("AC5 换负责人：主体老板与集团所有人两层同时改，集团授权版本 +1")
    void updates_both_layers_and_bumps_revision() throws Exception {
        String owner = merchant("18700280005", "换负责人店");
        String entity = entityOf(owner);
        String staffNo = addStaff(owner, "18700280015");
        String oldOwner = jdbc.queryForObject("SELECT mch_account_no FROM mch_account WHERE entity_no=? AND is_owner=1",
                String.class, entity);
        String group = "MG-AC5-" + System.nanoTime() % 100000;
        jdbc.update("INSERT INTO mch_group(tenant_no, management_no, name, owner_actor_no, status,"
                + " bootstrap_source_account_no, auth_revision) VALUES('MAIN', ?, '集团', ?, 'ACTIVE', 'SYS', 3)",
                group, ownerActor(entity));
        jdbc.update("UPDATE mch_entity SET management_no=? WHERE entity_no=?", group, entity);

        ownershipTransfer.transfer(entity, staffNo, "SYS:test");

        assertThat(jdbc.queryForObject("SELECT is_owner FROM mch_account WHERE mch_account_no=?", Boolean.class,
                staffNo)).isTrue();
        assertThat(jdbc.queryForObject("SELECT is_owner FROM mch_account WHERE mch_account_no=?", Boolean.class,
                oldOwner)).isFalse();
        Map<String, Object> g = jdbc.queryForMap("SELECT owner_actor_no, auth_revision FROM mch_group"
                + " WHERE management_no=?", group);
        // 新老板是全局登录人（AC15）：集团主人键同老板一样是 USER:<login_no>
        String newOwnerLogin = jdbc.queryForObject("SELECT login_no FROM mch_account WHERE mch_account_no=?",
                String.class, staffNo);
        assertThat(g.get("owner_actor_no")).isEqualTo("USER:" + newOwnerLogin);
        assertThat(((Number) g.get("auth_revision")).intValue()).isEqualTo(4);
        // 重复确认是幂等的
        ownershipTransfer.transfer(entity, staffNo, "SYS:test");
        assertThat(jdbc.queryForObject("SELECT auth_revision FROM mch_group WHERE management_no=?", Integer.class,
                group)).isEqualTo(4);
    }

    // ---------------------------------------------------------------- AC6 运营端角色只有一处

    @Test
    @DisplayName("AC6 建运营账号不写 ops_staff.roles，角色只在 sys_role_member；旧单角色接口已删")
    void roles_come_from_role_member_only() throws Exception {
        String admin = TestLogin.admin(mvc(), json);
        mvc().perform(post("/ops/staffs").header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"single-source@example.com\",\"realName\":\"新同事\",\"roles\":[\"RISK\"]}"))
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.staff.roles[0]").value("RISK"));
        Map<String, Object> row = jdbc.queryForMap("SELECT staff_no, roles FROM ops_staff WHERE username=?",
                "single-source@example.com");
        assertThat(row.get("roles")).isNull();
        assertThat(jdbc.queryForList("SELECT role_code FROM sys_role_member WHERE end_code='OPS' AND deleted=0"
                + " AND subject_no=?", String.class, row.get("staff_no"))).containsExactly("RISK");
        mvc().perform(post("/ops/staffs/" + row.get("staff_no") + "/role").header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"role\":\"AUDITOR\"}"))
                .andExpect(result -> assertThat(result.getResponse().getContentAsString()).doesNotContain("\"code\":0"));
        assertThat(jdbc.queryForList("SELECT role_code FROM sys_role_member WHERE end_code='OPS' AND deleted=0"
                + " AND subject_no=?", String.class, row.get("staff_no"))).containsExactly("RISK");
    }

    // ---------------------------------------------------------------- 09 §6 契约

    @Test
    @DisplayName("09 §6 /biz/roles = 平台预置 + 本主体自定义；预置改删 403；在用的删 409")
    void roles_list_and_builtin_guards() throws Exception {
        String mine = merchant("18700280006", "角色列表店");
        String other = merchant("18700280007", "别家角色店");
        String otherRole = createRole(other, "别家的", "\"biz:order:view\"");
        String myRole = createRole(mine, "我家的", "\"biz:order:view\"");

        var codes = new HashSet<String>();
        for (JsonNode r : data(mvc().perform(get("/biz/roles").header("Authorization", "Bearer " + mine))
                .andReturn().getResponse().getContentAsString())) {
            codes.add(r.get("roleCode").asString());
        }
        assertThat(codes).containsAll(List.of("OWNER", "MANAGER", "CLERK", "PICKER", "COURIER", "CS", myRole))
                .doesNotContain(otherRole);

        // 旧路径别名（pocket 切换后删除）：改/删角色仍受同一权限
        mvc().perform(post("/biz/role/MANAGER").header("Authorization", "Bearer " + mine)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"改过的店长\",\"perms\":[\"biz:order:view\"]}"))
                .andExpect(jsonPath("$.code").value(10403));
        mvc().perform(post("/biz/role/CLERK/delete").header("Authorization", "Bearer " + mine))
                .andExpect(jsonPath("$.code").value(10403));

        String store = firstStore(mine);
        String staffNo = addStaff(mine, "18700280016");
        grant(mine, staffNo, store, myRole, true);
        mvc().perform(post("/biz/role/delete").contentType(MediaType.APPLICATION_JSON).content("{\"roleCode\":\"" + myRole + "\"}").header("Authorization", "Bearer " + mine))
                .andExpect(jsonPath("$.code").value(10409));
        // 收回之后（授权行 REVOKED）就能删
        grant(mine, staffNo, store, myRole, false);
        mvc().perform(post("/biz/role/delete").contentType(MediaType.APPLICATION_JSON).content("{\"roleCode\":\"" + myRole + "\"}").header("Authorization", "Bearer " + mine))
                .andExpect(jsonPath("$.code").value(0));
    }

    @Test
    @DisplayName("09 §6 /biz/staff/{mchAccountNo}/store 增删一条 STORE 级角色授权（mch_grant）")
    void store_grant_adds_and_revokes_one_grant_row() throws Exception {
        String owner = merchant("18700280008", "授权行店");
        String store = firstStore(owner);
        String staffNo = addStaff(owner, "18700280018");
        grant(owner, staffNo, store, "CLERK", true);
        Map<String, Object> row = jdbc.queryForMap("SELECT grant_kind, resource_type, resource_no, role_code,"
                + " permission_code, status FROM mch_grant WHERE actor_no=?", "MCH:" + staffNo);
        assertThat(row).containsEntry("grant_kind", "ROLE").containsEntry("resource_type", "STORE")
                .containsEntry("resource_no", store).containsEntry("role_code", "CLERK")
                .containsEntry("permission_code", "").containsEntry("status", "ACTIVE");
        grant(owner, staffNo, store, "CLERK", false);
        assertThat(jdbc.queryForList("SELECT status FROM mch_grant WHERE actor_no=?", String.class, "MCH:" + staffNo))
                .containsExactly("REVOKED");
    }

    @Test
    @DisplayName("S-1 店员的 /biz/context：有收款、现金实收、交自己的班，没有库存；pos:* 可在角色页勾选")
    void clerk_context_carries_pos_codes_without_stock() throws Exception {
        String owner = merchant("18700280031", "手持收银店");
        String store = firstStore(owner);
        String staffNo = addStaff(owner, "18700280032");
        grant(owner, staffNo, store, "CLERK", true);
        String clerk = TestLogin.merchantStaff(mvc(), json, otpStore, "18700280032");
        List<String> perms = new java.util.ArrayList<>();
        contextAt(clerk, store).get("perms").forEach(p -> perms.add(p.asString()));
        assertThat(perms).contains("mch:pay:collect", "pay:cash:receive", "pos:shift:own")
                .doesNotContain("biz:stock", "mch:pay:refund", "pos:shift:others");
        assertThat(rolePerms(owner)).contains("pos:shift:own", "pos:terminal:activate", "pos:device:update");
    }

    @Test
    @DisplayName("S-3 /biz/context 带操作人：staffNo 一律是 mch_account_no（员工是自己的帐号，老板是 OWNER 帐号）")
    void context_carries_operator_identity() throws Exception {
        String owner = merchant("18700280041", "操作人店");
        String store = firstStore(owner);
        String staffNo = addStaff(owner, "18700280042");
        jdbc.update("UPDATE mch_account SET display_name='阿明', employee_code='0042' WHERE mch_account_no=?", staffNo);
        grant(owner, staffNo, store, "CLERK", true);
        String clerk = TestLogin.merchantStaff(mvc(), json, otpStore, "18700280042");

        JsonNode staffCtx = contextAt(clerk, store);
        assertThat(staffCtx.get("staffNo").asString()).isEqualTo(staffNo);
        assertThat(staffCtx.get("displayName").asString()).isEqualTo("阿明");
        assertThat(staffCtx.get("employeeCode").asString()).isEqualTo("0042");

        JsonNode ownerCtx = contextAt(owner, store);
        String entity = ownerCtx.get("merchantNo").asString();
        Map<String, Object> ownerRow = jdbc.queryForMap("SELECT mch_account_no, login_no FROM mch_account"
                + " WHERE entity_no=? AND is_owner=1", entity);
        assertThat(ownerCtx.get("staffNo").asString()).isEqualTo(ownerRow.get("mch_account_no"));
        assertThat(ownerCtx.get("userNo").asString()).isEqualTo(ownerRow.get("login_no"));

        // 06 号契约 §6.9：PIN 开关在主体上，默认关
        assertThat(ownerCtx.get("pinEnabled").asBoolean()).isFalse();
        jdbc.update("UPDATE mch_entity SET pos_pin_enabled=1 WHERE entity_no=?", entity);
        assertThat(contextAt(clerk, store).get("pinEnabled").asBoolean()).isTrue();
    }

    @Test
    @DisplayName("09 §6 /biz/role-perms 只返回功能点目录里 B 端、后端已实现的点")
    void role_perms_only_done_biz_points() throws Exception {
        String owner = merchant("18700280009", "可勾点店");
        assertThat(rolePerms(owner)).contains("biz:review", "biz:finance").doesNotContain("biz:store:admin");
        jdbc.update("UPDATE sys_function_point SET backend_status='NOT_IMPLEMENTED' WHERE point_code='biz:review'");
        try {
            assertThat(rolePerms(owner)).doesNotContain("biz:review").contains("biz:finance");
        } finally {
            jdbc.update("UPDATE sys_function_point SET backend_status='IMPLEMENTED' WHERE point_code='biz:review'");
        }
    }

    @Test
    @DisplayName("09 §6 POST /biz/staff/login 改员工登录方式：要 Idempotency-Key，撞号 409，老板不走这里")
    void staff_login_update() throws Exception {
        String owner = merchant("18700280010", "改登录方式店");
        String staffNo = addStaff(owner, "18700280020");
        addStaff(owner, "18700280021");
        String body = "{\"mchAccountNo\":\"" + staffNo + "\",\"loginPhone\":\"18700280022\",\"employeeCode\":\"8801\"}";

        mvc().perform(post("/biz/staff/login").header("Authorization", "Bearer " + owner)
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(result -> assertThat(result.getResponse().getContentAsString()).doesNotContain("\"code\":0"));
        for (int i = 0; i < 2; i++) {   // 同键重放得到同一结果
            mvc().perform(post("/biz/staff/login").header("Authorization", "Bearer " + owner)
                            .header("Idempotency-Key", "login-1").contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(jsonPath("$.code").value(0))
                    .andExpect(jsonPath("$.data.mchAccountNo").value(staffNo));
        }
        Map<String, Object> row = jdbc.queryForMap("SELECT c.cred_value AS login_phone, a.employee_code FROM mch_account a"
                + " JOIN mch_login_credential c ON c.login_no=a.login_no AND c.cred_type='PHONE'"
                + " WHERE a.mch_account_no=?", staffNo);
        assertThat(row).containsEntry("login_phone", "+8618700280022").containsEntry("employee_code", "8801");

        mvc().perform(post("/biz/staff/login").header("Authorization", "Bearer " + owner)
                        .header("Idempotency-Key", "login-2").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"mchAccountNo\":\"" + staffNo + "\",\"loginPhone\":\"18700280021\"}"))
                .andExpect(jsonPath("$.code").value(10409));
        String ownerAccount = jdbc.queryForObject("SELECT mch_account_no FROM mch_account WHERE entity_no=? AND is_owner=1",
                String.class, entityOf(owner));
        mvc().perform(post("/biz/staff/login").header("Authorization", "Bearer " + owner)
                        .header("Idempotency-Key", "login-3").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"mchAccountNo\":\"" + ownerAccount + "\",\"employeeCode\":\"8802\"}"))
                // 老板固定 1001，编号不能改（19 号方案 A8：70006 OWNER_EMPLOYEE_CODE_FIXED，原为 10409）
                .andExpect(jsonPath("$.code").value(70006));
    }

    // ---------------------------------------------------------------- 装配

    private List<String> rolePerms(String owner) throws Exception {
        var out = new java.util.ArrayList<String>();
        for (JsonNode o : data(mvc().perform(get("/biz/role-perms").header("Authorization", "Bearer " + owner))
                .andExpect(jsonPath("$.code").value(0)).andReturn().getResponse().getContentAsString())) {
            out.add(o.get("code").asString());
        }
        return out;
    }

    private List<String> perms(String token) throws Exception {
        var out = new java.util.ArrayList<String>();
        for (JsonNode p : data(mvc().perform(get("/biz/context").header("Authorization", "Bearer " + token))
                .andReturn().getResponse().getContentAsString()).get("perms")) {
            out.add(p.asString());
        }
        return out;
    }

    private JsonNode contextAt(String token, String storeNo) throws Exception {
        return data(mvc().perform(get("/biz/context").header("Authorization", "Bearer " + token)
                        .header("X-Store-No", storeNo))
                .andExpect(jsonPath("$.code").value(0)).andReturn().getResponse().getContentAsString());
    }

    private String entityOf(String token) throws Exception {
        return data(mvc().perform(get("/biz/context").header("Authorization", "Bearer " + token))
                .andReturn().getResponse().getContentAsString()).get("merchantNo").asString();
    }

    /** 集团所有人的写法：与建集团同一规则（有 C 端用户按 USER:，否则 MCH:） */
    private String ownerActor(String entityNo) {
        Map<String, Object> a = jdbc.queryForMap("SELECT mch_account_no, user_no FROM mch_account WHERE entity_no=?"
                + " AND is_owner=1", entityNo);
        return a.get("user_no") != null ? "USER:" + a.get("user_no") : "MCH:" + a.get("mch_account_no");
    }

    private JsonNode data(String body) {
        return json.readTree(body).get("data");
    }

    private String addStaff(String owner, String phone) throws Exception {
        return data(mvc().perform(post("/biz/staff").header("Authorization", "Bearer " + owner)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"loginPhone\":\"" + phone + "\"}"))
                .andExpect(jsonPath("$.code").value(0))
                .andReturn().getResponse().getContentAsString()).get("mchAccountNo").asString();
    }

    private void grant(String owner, String staffNo, String store, String role, boolean granted) throws Exception {
        mvc().perform(post("/biz/staff/store").header("Authorization", "Bearer " + owner)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"mchAccountNo\":\"" + staffNo + "\",\"storeNo\":\"" + store + "\",\"role\":\"" + role + "\",\"granted\":" + granted + "}"))
                .andExpect(jsonPath("$.code").value(0));
    }

    private String createRole(String owner, String name, String permsJson) throws Exception {
        return data(mvc().perform(post("/biz/roles").header("Authorization", "Bearer " + owner)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"" + name + "\",\"perms\":[" + permsJson + "]}"))
                .andExpect(jsonPath("$.code").value(0))
                .andReturn().getResponse().getContentAsString()).get("roleCode").asString();
    }

    private String firstStore(String ownerToken) throws Exception {
        return data(mvc().perform(get("/biz/store/list").header("Authorization", "Bearer " + ownerToken))
                .andReturn().getResponse().getContentAsString()).get(0).get("storeNo").asString();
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
                .header("Authorization", "Bearer " + TestLogin.admin(mvc(), json))
                .contentType(MediaType.APPLICATION_JSON).content("{\"approved\":true}"));
        return TestLogin.merchantOwner(mvc(), json, otpStore, phone);
    }
}
