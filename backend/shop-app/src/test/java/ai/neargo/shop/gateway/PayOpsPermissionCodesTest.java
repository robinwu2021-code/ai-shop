package ai.neargo.shop.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.auth.Realm;
import ai.neargo.shop.gateway.core.function.ModuleOwnership;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

/**
 * near-pay 运营端用到的每个权限码都能在 ai-shop 角色里授予（TDD-支付运营端经网关转发与权限下沉 §9）。
 *
 * <p>码表是 near-pay 登记文件的副本；near-pay 侧由 OpsV2PermissionCoverageTest 保证登记文件与接口注解一致。
 * 这里失败 = near-pay 加了新码，ai-shop 还缺常量或功能点。
 */
@SpringBootTest
@ActiveProfiles("test")
@DisplayName("支付运营 · near-pay 权限码在 ai-shop 可授予")
public class PayOpsPermissionCodesTest {

    private static final String CODES = "/contracts/near-pay-ops-v2-permission-codes.txt";
    /** near-pay 接入 OpsKit 后审批人用的码（同步自 near-pay docs/api/opskit-approver-permission-codes.txt）。 */
    private static final String APPROVER_CODES = "/contracts/near-pay-opskit-approver-permission-codes.txt";

    @Autowired
    JdbcTemplate jdbc;

    @Test
    @DisplayName("★★★ 每个码都是运营端常量")
    void everyCodeIsAnOperatorConstant() throws IOException {
        Set<String> constants = ModuleOwnership.codes(Realm.OPERATOR);
        assertThat(missing(nearPayCodes(), constants)).as("Perms.java 里缺的码").isEmpty();
    }

    @Test
    @DisplayName("★★★ 每个码都有功能点挂着（角色才勾得到）")
    void everyCodeHasAFunctionPoint() throws IOException {
        Set<String> points = new HashSet<>(jdbc.queryForList(
                "SELECT DISTINCT perm_code FROM sys_function_point WHERE perm_code LIKE 'pay:%'", String.class));
        assertThat(missing(nearPayCodes(), points)).as("没有功能点的码").isEmpty();
    }

    @Test
    @DisplayName("★★★ OpsKit 审批人用的码也可授予：是运营端常量、有功能点")
    void everyApproverCodeIsGrantable() throws IOException {
        Set<String> approver = nearPayApproverCodes();
        assertThat(missing(approver, ModuleOwnership.codes(Realm.OPERATOR))).as("Perms.java 里缺的审批人码").isEmpty();
        Set<String> points = new HashSet<>(jdbc.queryForList(
                "SELECT DISTINCT perm_code FROM sys_function_point WHERE perm_code LIKE 'pay:%'", String.class));
        assertThat(missing(approver, points)).as("没有功能点的审批人码").isEmpty();
    }

    @Test
    @DisplayName("新补的操作功能点授给超管、不授给其它岗位")
    void newActionPointsOnlyForSuperAdmin() {
        List<String> holders = jdbc.queryForList("""
                SELECT DISTINCT rp.role_code FROM sys_role_point rp
                WHERE rp.point_code IN ('ACT__PAY_PERMISSION_MANAGE', 'ACT__PAY_MERCHANT_REPAIR_APPROVE', 'ACT__PAY_FEE_PLAN_APPROVE')
                """, String.class);
        assertThat(holders).containsOnly("SUPER_ADMIN");
    }

    @Test
    @DisplayName("收款限制、争议案件：四个码可勾选、两个菜单已登记")
    void restrictionAndDisputeAreGrantable() {
        assertThat(jdbc.queryForList("""
                SELECT point_code FROM sys_function_point
                WHERE deleted = 0 AND backend_status = 'IMPLEMENTED'
                  AND (perm_code LIKE 'pay:restriction:%' OR perm_code LIKE 'pay:dispute:%')
                """, String.class)).containsExactlyInAnyOrder(
                "ACT__PAY_RESTRICTION_VIEW", "ACT__PAY_RESTRICTION_MANAGE", "ACT__PAY_DISPUTE_VIEW",
                "ACT__PAY_DISPUTE_MANAGE", "OPS_FINANCE__PAYCENTER_RESTRICTIONS", "OPS_FINANCE__PAYCENTER_DISPUTES");
    }

    @Test
    @DisplayName("资金结算六页：新码可勾选；「结算记录」恢复，旧「资金流水」停用")
    void fundsAndSettlementAreGrantable() {
        assertThat(jdbc.queryForList("""
                SELECT point_code FROM sys_function_point WHERE deleted = 0 AND backend_status = 'IMPLEMENTED'
                  AND perm_code IN ('pay:funds:view', 'pay:settle-rule:view', 'pay:settlement:manage', 'pay:settlement:view')
                """, String.class)).containsExactlyInAnyOrder(
                "ACT__PAY_FUNDS_VIEW", "ACT__PAY_SETTLE_RULE_VIEW", "ACT__PAY_SETTLEMENT_MANAGE",
                "OPS_FINANCE__PAYCENTER_FUND_SUMMARY", "OPS_FINANCE__PAYCENTER_FUND_ACCOUNTS",
                "OPS_FINANCE__PAYCENTER_FUND_LEDGER", "OPS_FINANCE__PAYCENTER_CLEARING_DETAILS",
                "OPS_FINANCE__PAYCENTER_SETTLEMENT_RULES", "OPS_FINANCE__PAYCENTER_SETTLEMENTS");
        assertThat(jdbc.queryForMap("SELECT backend_status, perm_code FROM sys_function_point"
                + " WHERE point_code = 'OPS_FINANCE__PAYCENTER_LEDGER_ENTRIES'"))
                .containsEntry("BACKEND_STATUS", "NOT_IMPLEMENTED").containsEntry("PERM_CODE", null);
    }

    @Test
    @DisplayName("支付运营码只授给约定的预置角色（V791），每条功能点授权恰好一行")
    void payOpsCodesAreGrantedToTheAgreedBuiltinRoles() {
        String granted = """
                 FROM sys_role_point rp JOIN sys_function_point fp ON fp.point_code = rp.point_code
                WHERE rp.deleted = 0 AND rp.end_code = 'OPS' AND rp.role_code <> 'SUPER_ADMIN'
                  AND (fp.perm_code LIKE 'pay:restriction:%' OR fp.perm_code LIKE 'pay:dispute:%'
                    OR fp.perm_code LIKE 'pay:outbox:%' OR fp.perm_code LIKE 'pay:settlement:%'
                    OR fp.perm_code IN ('pay:funds:view', 'pay:settle-rule:view', 'pay:order:view'))
                """;
        assertThat(jdbc.queryForList("SELECT DISTINCT CONCAT(rp.role_code, ' ', fp.perm_code)" + granted, String.class))
                .containsExactlyInAnyOrder(
                        "FINANCE pay:funds:view", "FINANCE pay:settlement:view", "FINANCE pay:settle-rule:view",
                        "FINANCE pay:dispute:view", "FINANCE pay:settlement:manage", "FINANCE pay:order:view",
                        "RISK pay:restriction:view", "RISK pay:restriction:manage", "RISK pay:dispute:view",
                        "RISK pay:dispute:manage", "RISK pay:order:view",
                        "TECH_OPS pay:outbox:view", "TECH_OPS pay:outbox:retry", "TECH_OPS pay:order:view",
                        "SUPPORT pay:order:view", "SUPPORT pay:dispute:view");
        assertThat(jdbc.queryForList("SELECT CONCAT(rp.role_code, ' ', rp.point_code)" + granted, String.class))
                .doesNotHaveDuplicates();
    }

    @Test
    @DisplayName("风控、技术运维、客服都有「门店订单」三个菜单（V792）")
    void storeOrderMenusAreGrantedToPayOrderViewers() {
        for (String role : List.of("RISK", "TECH_OPS", "SUPPORT")) {
            assertThat(jdbc.queryForList("SELECT point_code FROM sys_role_point WHERE deleted = 0 AND end_code = 'OPS'"
                    + " AND role_code = ? AND point_code LIKE 'OPS_FINANCE__STORE_ORDERS%'", String.class, role))
                    .as(role).containsExactlyInAnyOrder("OPS_FINANCE__STORE_ORDERS",
                            "OPS_FINANCE__STORE_ORDERS__TAB_TERMINAL", "OPS_FINANCE__STORE_ORDERS__TAB_ABNORMAL");
        }
    }

    @Test
    @DisplayName("near-pay 撤下的页面：功能点与授权都留着，但标未实现、不再给出权限码；主体审核照常")
    void retiredPagesAreDisabledWithoutLosingGrants() {
        List<String> retired = List.of("OPS_FINANCE__PAYCENTER_SV_ACCOUNTS", "OPS_FINANCE__PAYCENTER_SV_TRANSACTIONS",
                "OPS_FINANCE__PAYCENTER_ACCESS", "OPS_FINANCE__PAYCENTER_APPROVAL_FLOWS",
                "OPS_FINANCE__PAYCENTER_APP_APPLICATIONS", "ACT__PAY_COLLECTION_ENTRY_MANAGE");
        String in = "('" + String.join("','", retired) + "')";
        assertThat(jdbc.queryForList("SELECT point_code FROM sys_function_point WHERE deleted = 0"
                + " AND backend_status = 'NOT_IMPLEMENTED' AND perm_code IS NULL AND point_code IN " + in, String.class))
                .containsExactlyInAnyOrderElementsOf(retired);
        assertThat(jdbc.queryForList("SELECT DISTINCT point_code FROM sys_role_point WHERE point_code IN " + in,
                String.class)).containsExactlyInAnyOrderElementsOf(retired);
        assertThat(jdbc.queryForObject("SELECT backend_status FROM sys_function_point"
                + " WHERE point_code = 'OPS_FINANCE__PAYCENTER_MERCHANT_CHANGES'", String.class)).isEqualTo("IMPLEMENTED");
    }

    @Test
    void onlyRetiredEntitlementActionsAreDisabled() {
        assertThat(jdbc.queryForList("""
                SELECT point_code FROM sys_function_point WHERE point_code LIKE 'ACT__PAY_ENT_%'
                  AND deleted=0 AND backend_status='NOT_IMPLEMENTED' AND perm_code IS NULL
                """, String.class)).containsExactlyInAnyOrder(
                "ACT__PAY_ENT_FREEZE", "ACT__PAY_ENT_RECOVER", "ACT__PAY_ENT_VERIFY");
        assertThat(jdbc.queryForObject("""
                SELECT perm_code FROM sys_function_point WHERE point_code='ACT__PAY_ENT_READ' AND deleted=0
                """, String.class)).isEqualTo("ops:pay:ent:read");
    }

    private static Set<String> missing(Set<String> wanted, Set<String> have) {
        Set<String> out = new TreeSet<>(wanted);
        out.removeAll(have);
        return out;
    }

    public static Set<String> nearPayCodes() throws IOException {
        return read(CODES, 50);
    }

    public static Set<String> nearPayApproverCodes() throws IOException {
        return read(APPROVER_CODES, 5);
    }

    private static Set<String> read(String file, int atLeast) throws IOException {
        try (InputStream in = PayOpsPermissionCodesTest.class.getResourceAsStream(file)) {
            assertThat(in).as(file).isNotNull();
            Set<String> out = new TreeSet<>();
            for (String line : new String(in.readAllBytes(), StandardCharsets.UTF_8).split("\n")) {
                String code = line.strip();
                if (!code.isEmpty() && !code.startsWith("#")) {
                    out.add(code);
                }
            }
            assertThat(out).hasSizeGreaterThan(atLeast).allMatch(c -> c.startsWith("pay:"));
            return out;
        }
    }
}
