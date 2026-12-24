package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import ai.neargo.shop.promotion.dto.CouponVOs.CouponSaveCmd;
import ai.neargo.shop.promotion.entity.EntIssueBatch;
import ai.neargo.shop.promotion.entity.PmtCoupon;
import ai.neargo.shop.promotion.service.CouponGrantService;
import ai.neargo.shop.promotion.service.CouponGrantService.DirectTarget;
import ai.neargo.shop.promotion.service.CouponTemplateService;
import ai.neargo.shop.support.TestLogin;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** 运营端发券记录：平台发给单个人的、商家批量发的都在；只看某商家的运营看不到别家（TDD-会员营销通用能力-会员接口）。 */
@SpringBootTest
@ActiveProfiles("test")
class OpsCouponIssueListFlowTest {

    @Autowired private WebApplicationContext context;
    @Autowired private ObjectMapper json;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private CouponTemplateService templates;
    @Autowired private CouponGrantService grants;

    private MockMvc mvc;
    private String mine;
    private String other;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        String id = UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        mine = merchant("OCI-A-" + id);
        other = merchant("OCI-B-" + id);
    }

    @Test
    @DisplayName("一张券两种发放都查得到：批量的带受众和跳过数，单个人的带说明；按商家、按券筛，不存在的券是空页")
    void listsBothKinds() throws Exception {
        String coupon = coupon(mine);
        grants.issue(mine, coupon, "@ALL", null, "BOSS-1", null, false);
        grants.issueTo(coupon, "OCI-USER", 1, new DirectTarget("USER", "客诉补偿"), "OPS-1");
        String admin = TestLogin.admin(mvc, json);

        JsonNode page = list(admin, "couponNo", coupon);
        assertThat(page.path("total").asInt()).isEqualTo(2);
        JsonNode single = page.path("records").get(0);
        assertThat(single.path("issueMode").asString()).isEqualTo(EntIssueBatch.SINGLE_USER);
        assertThat(single.path("targetDesc").asString()).isEqualTo("客诉补偿");
        assertThat(single.path("operatorNo").asString()).isEqualTo("OPS-1");
        JsonNode bulk = page.path("records").get(1);
        assertThat(bulk.path("issueMode").asString()).isEqualTo(PmtCoupon.ISSUE_TARGETED);
        assertThat(bulk.path("operatorNo").asString()).isEqualTo("BOSS-1");
        assertThat(bulk.path("entityName").asString()).isEqualTo(mine);
        assertThat(bulk.path("couponNo").asString()).isEqualTo(coupon);
        assertThat(bulk.path("audiences").isArray()).isTrue();
        assertThat(bulk.path("skipReasons").isArray()).isTrue();

        assertThat(list(admin, "entityNo", mine).path("total").asInt()).isEqualTo(2);
        assertThat(list(admin, "entityNo", other).path("records")).isEmpty();
        assertThat(list(admin, "couponNo", "NO-SUCH").path("records")).isEmpty();
    }

    @Test
    @DisplayName("只看某商家的运营：别家的记录列不出来，拿别家的券号去筛也是空")
    void scopedOperatorSeesOnlyTheirMerchant() throws Exception {
        String own = coupon(mine);
        String foreign = coupon(other);
        grants.issue(mine, own, "@ALL", null, "BOSS-1", null, false);
        grants.issue(other, foreign, "@ALL", null, "BOSS-2", null, false);
        String staff = "OCI" + UUID.randomUUID().toString().replace("-", "").substring(0, 20);
        jdbc.update("INSERT INTO ops_staff (staff_no, username, password, real_name, roles, status, merchant_no, created_at,"
                + " updated_at) SELECT ?, ?, password, 'issue scope', '[]', 'ACTIVE', ?, NOW(), NOW()"
                + " FROM ops_staff WHERE username='admin'", staff, staff, mine);
        // 判权只看 sys_role_member，ops_staff.roles 已停用
        jdbc.update("INSERT INTO sys_role_member (end_code, subject_no, role_code, scope_no, created_at, updated_at)"
                + " VALUES ('OPS', ?, 'CAMPAIGN_OPS', '', NOW(), NOW())", staff);
        String scoped = TestLogin.operator(mvc, json, staff, "admin123");

        assertThat(list(scoped, "couponNo", own).path("total").asInt()).isOne();
        assertThat(list(scoped, "couponNo", foreign).path("records")).isEmpty();
        assertThat(list(scoped, "entityNo", other).path("records")).isEmpty();
    }

    private JsonNode list(String token, String name, String value) throws Exception {
        JsonNode body = json.readTree(mvc.perform(get("/ops/promotion/coupon-issue/list").param(name, value)
                        .header("Authorization", "Bearer " + token)).andReturn().getResponse().getContentAsString());
        assertThat(body.path("code").asInt()).as(body.toString()).isZero();
        return body.path("data");
    }

    private String coupon(String entityNo) {
        return templates.save(entityNo, new CouponSaveCmd(null, "批量发", PmtCoupon.CASH, 300L, null, null, 0L, null,
                PmtCoupon.SCOPE_ALL, List.of(), null, PmtCoupon.RELATIVE, null, null, 30, PmtCoupon.ISSUE_TARGETED,
                PmtCoupon.REDEEM_ORDER, 1, 50, 2, null), "OP").couponNo();
    }

    private String merchant(String no) {
        jdbc.update("INSERT INTO mch_entity(entity_no,name,status,tenant_no,created_at,updated_at) "
                + "VALUES (?,?,'ACTIVE','MAIN',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)", no, no);
        return no;
    }
}
