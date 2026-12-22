package ai.neargo.commerce.starter.security;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

class ManagementAccountRoutePolicyTest {
    private final CommerceRoutePolicy policy = new CommerceRoutePolicy();

    @Test
    void existingManagementEndpointsUseAccountWithoutStoreTarget() {
        for (String endpoint : List.of(
                "GET /biz/management/context",
                "POST /biz/management/spaces",
                "GET /biz/space/resources",
                "GET /biz/space/recipients",
                "GET /biz/space/entities",
                "GET /biz/space/stores",
                "GET /biz/space/grant-options",
                "GET /biz/space/grant-command",
                "POST /biz/space/grants",
                "DELETE /biz/space/grant",
                // 旧路径别名（pocket/ai-shop-bapp 切换后删除）
                "GET /biz/management/spaces/M1/grant-options",
                "GET /biz/management/spaces/M1/grant-commands/GRANT_ISSUE",
                "GET /biz/brands",
                "POST /biz/brands",
                "GET /biz/brand",
                "PUT /biz/brand",
                "GET /biz/brand/commands",
                "POST /biz/brand/status-changes",
                "GET /biz/brand/audit-events",
                "GET /biz/brand/legal-entity-candidates",
                "PUT /biz/brand/legal-entity",
                "GET /biz/brand/legal-entity/commands",
                "GET /biz/chains",
                "POST /biz/chains",
                "GET /biz/chain",
                "PUT /biz/chain",
                "POST /biz/chain/status-changes",
                "GET /biz/chain/stores",
                "GET /biz/chain/entity-candidates",
                "GET /biz/chain/settlement-designations",
                "POST /biz/chain/settlement-designations",
                "POST /biz/chain/settlement-designations/accept",
                "POST /biz/store/chain-changes/check",
                "POST /biz/store/chain-changes",
                "GET /biz/chain/dispatches",
                "POST /biz/chain/dispatches",
                "POST /biz/chain/dispatches/preview",
                "GET /biz/chain/dispatch-progress",
                "POST /biz/chain/dispatches/nudge",
                "POST /biz/chain/dispatches/withdraw",
                "GET /biz/brand-marketing/context",
                "GET /biz/brand-marketing/command/get",
                "GET /biz/brand-marketing/activity/list",
                "GET /biz/brand-marketing/coupon/list",
                "GET /biz/brand-marketing/coupon-issue/list",
                "GET /biz/brand-marketing/cost-rule/list",
                "GET /biz/brand-marketing/cost-statement/list",
                "POST /biz/brand-marketing/activity/update",
                "POST /biz/brand-marketing/activity/publish",
                "POST /biz/brand-marketing/activity/pause",
                "POST /biz/brand-marketing/coupon/create",
                "POST /biz/brand-marketing/coupon/publish",
                "POST /biz/brand-marketing/coupon/pause",
                "POST /biz/brand-marketing/coupon-issue/preview",
                "POST /biz/brand-marketing/coupon-issue/create",
                "POST /biz/brand-marketing/cost-rule/create",
                "POST /biz/brand-marketing/cost-rule/publish",
                "POST /biz/brand-marketing/cost-statement/generate",
                "POST /biz/brand-marketing/cost-statement/confirm",
                "POST /biz/brand-marketing/cost-statement/cancel",
                "GET /biz/stores/S1/operating-context",
                "GET /biz/management/brand-changes/C1",
                "POST /biz/management/brand-changes/C1/decisions",
                "GET /biz/entity/payment-merchants")) {
            String[] parts = endpoint.split(" ");
            var route = policy.match(parts[0], parts[1]);
            assertEquals(CommerceRoutePolicy.Lane.ACCOUNT, route.lane(), endpoint);
            assertNull(route.pathStore(), endpoint);
            assertNull(route.capability(), endpoint);
            assertTrue(policy.allowsAccountRecovery(route, parts[0], parts[1], null, "OTHER"), endpoint);
        }
    }

    @Test
    void chainScopeHeaderNamesATargetNotASessionSelection() {
        for (String endpoint : List.of("POST /biz/store/chain-changes/check", "POST /biz/store/chain-changes",
                "GET /biz/chain", "GET /biz/chain/stores", "POST /biz/chain/settlement-designations",
                "POST /biz/chain/dispatches", "GET /biz/chain/dispatch-progress", "POST /biz/chain/dispatches/withdraw")) {
            String[] parts = endpoint.split(" ");
            var route = policy.match(parts[0], parts[1]);
            assertTrue(policy.allowsAccountRecovery(route, parts[0], parts[1], "S1", "OTHER"), endpoint);
        }
        // 其余管理路由上的 X-Store-No 仍按会话选店核对
        var context = policy.match("GET", "/biz/brands");
        assertFalse(policy.allowsAccountRecovery(context, "GET", "/biz/brands", "S1", "OTHER"));
    }

    @Test
    void unknownManagementPathsAndMethodsRemainDenied() {
        for (String endpoint : List.of(
                "POST /biz/management/context",
                "GET /biz/management/spaces",
                "DELETE /biz/management/spaces/M1/entities",
                "GET /biz/management/spaces/M1/resources",
                "POST /biz/management/spaces/M1/grants",
                "GET /biz/management/entities/E1/payment-merchants",
                "POST /biz/space/grant",
                "DELETE /biz/space/grants",
                "POST /biz/management/spaces/M1/resources",
                "GET /biz/management/spaces/M1/grants",
                "POST /biz/management/spaces/M1/grants/G1",
                "GET /biz/management/spaces/M1/unknown",
                "GET /biz/management/brands",
                "GET /biz/management/brands/B1",
                "GET /biz/management/brands/B1/stores",
                "PUT /biz/management/brands/B1/legal-entity",
                "DELETE /biz/brand",
                "GET /biz/brand/status-changes",
                "GET /biz/brand/unknown",
                "POST /biz/brand/legal-entity",
                "GET /biz/brands/B1",
                "DELETE /biz/chain",
                "GET /biz/chains/C1",
                "GET /biz/chain/settlement-designations/accept",
                "POST /biz/chain/stores",
                "GET /biz/chain/dispatches/preview",
                "DELETE /biz/chain/dispatches",
                "GET /biz/chain/dispatches/D1",
                "GET /biz/management/brands/B1/marketing/context",
                "POST /biz/management/brands/B1/marketing/commands",
                "GET /biz/brand-marketing/coupon/create",
                "POST /biz/brand-marketing/coupon/list",
                "POST /biz/brand-marketing/command/execute",
                "PUT /biz/stores/S1/operating-context",
                "POST /biz/management/brand-changes/C1",
                "GET /biz/management/brand-changes/C1/decisions",
                "POST /biz/entity/payment-merchants",
                "GET /biz/entity/payment-merchants/unknown",
                "GET /biz/management/brands/B1/",
                "GET /biz/management/brands/" + "b".repeat(65),
                "GET /biz/ops/chain")) {
            String[] parts = endpoint.split(" ");
            assertEquals(CommerceRoutePolicy.Lane.DENY, policy.match(parts[0], parts[1]).lane(), endpoint);
        }
    }

    @Test
    void unrelatedStoreEndpointsRetainTheirOriginalLaneAndStoreTarget() {
        var store = policy.match("GET", "/biz/stores/S1/context");
        assertEquals(CommerceRoutePolicy.Lane.BOOTSTRAP, store.lane());
        assertEquals("S1", store.pathStore());
        var current = policy.match("GET", "/biz/store/context");
        assertEquals(CommerceRoutePolicy.Lane.BOOTSTRAP, current.lane());
        assertNull(current.pathStore());
        var setting = policy.match("PUT", "/biz/store/pay-setting");
        assertEquals(CommerceRoutePolicy.Lane.END_PROTECTED, setting.lane());
        assertNull(setting.pathStore());
        assertEquals("biz:store:admin", setting.capability());
        var memberPolicy = new CommerceRoutePolicy(List.of(
                CommerceRoutePolicy.HostRoute.of("GET", "/biz/stores/[A-Za-z0-9_-]{1,64}/receivables/R1")));
        var member = memberPolicy.match("GET", "/biz/stores/S1/receivables/R1");
        assertEquals(CommerceRoutePolicy.Lane.BOOTSTRAP, member.lane());
        assertEquals("S1", member.pathStore());
    }

    @Test
    void storedValueGovernanceUsesAccountLaneAndUnlistedOnesStayDenied() {
        // 2026-11-19 对新模型门店开放储值治理：逐条登记，进账户通道（不要求选门店）
        for (String endpoint : List.of(
                "GET /biz/management/brands/B1/stored-value/activities",
                "POST /biz/management/brands/B1/stored-value/activities",
                "PUT /biz/management/brands/B1/stored-value/activities/A1/draft",
                "POST /biz/management/brands/B1/stored-value/issuer/activation",
                "POST /biz/entity/stored-value/financial-permissions",
                "GET /biz/management/stored-value/settlement-bills",
                "POST /biz/management/stored-value/settlement-bills/BILL1/payments",
                "POST /biz/management/stored-value/settlement-payments/P1/voids",
                "GET /biz/management/stores/S1/stored-value/issuer",
                "POST /biz/management/stores/S1/stored-value/financial-brand-changes")) {
            String[] parts = endpoint.split(" ");
            var route = policy.match(parts[0], parts[1]);
            assertEquals(CommerceRoutePolicy.Lane.ACCOUNT, route.lane(), endpoint);
            assertNull(route.pathStore(), endpoint);
        }
        // 没有列出来的储值管理入口、以及列出来的入口换一个方法，仍然关闭
        for (String endpoint : List.of(
                "POST /biz/management/stored-value/migration-manifests",
                "POST /biz/management/stored-value/migration-manifests/M1/map",
                "GET /biz/management/stored-value/issuers/I1",
                "DELETE /biz/management/stored-value/settlement-bills/BILL1",
                "GET /biz/management/brands/B1/stored-value/unknown",
                "PUT /biz/management/stored-value/settlement-bills")) {
            String[] parts = endpoint.split(" ");
            assertEquals(CommerceRoutePolicy.Lane.DENY, policy.match(parts[0], parts[1]).lane(), endpoint);
        }
    }
}
