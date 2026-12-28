package ai.neargo.shop.gateway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.neargo.shop.gateway.core.integration.IntegrationGateFilter;
import ai.neargo.shop.gateway.core.integration.IntegrationRegistry;
import ai.neargo.shop.svc.ServiceLocator;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

/**
 * 网关代理的六类对象（零售、销售渠道、餐饮、美业、支付、库存）的统一接入配置（TDD-网关层与统一权限 §2.22）。不起 Spring。
 */
@DisplayName("网关 · 六类对象的接入配置")
class IntegrationRegistryTest {

    private static final ServiceLocator NONE = service -> Optional.empty();

    private static ServiceLocator only(String service, String url) {
        return name -> name.equals(service) ? Optional.of(url) : Optional.empty();
    }

    private static IntegrationRegistry registry(MockEnvironment env, ServiceLocator locator) {
        return new IntegrationRegistry(env, name -> switch (name) {
            case "FOOD", "BEAUTY" -> Optional.of("http://localhost:8086");
            default -> locator.baseUrlOf(name);
        });
    }

    @Test
    void onlyRemoteModulesRequireAnAddress() {
        if ("standalone".equals(System.getProperty("food.build.shape"))
                || "standalone".equals(System.getProperty("beauty.build.shape"))) {
            assertThatThrownBy(() -> new IntegrationRegistry(new MockEnvironment(), NONE))
                    .isInstanceOf(IllegalStateException.class).hasMessageMatching(".*(FOOD|BEAUTY).*");
        } else {
            new IntegrationRegistry(new MockEnvironment(), NONE);
        }
    }

    @Test
    void industryRoutesFollowPackagedModules() {
        for (String module : new String[] {"food", "beauty"}) {
            String shape = System.getProperty(module + ".build.shape", "retail");
            boolean included = !shape.equals("retail");
            String mode = shape.equals("standalone") ? "standalone" : "embedded";
            String opposite = mode.equals("embedded") ? "standalone" : "embedded";
            var stale = new MockEnvironment()
                    .withProperty("shop." + module + ".enabled", Boolean.toString(!included))
                    .withProperty("shop." + module + ".deployment", opposite)
                    .withProperty("shop.gateway.integrations." + module + ".enabled", Boolean.toString(!included))
                    .withProperty("shop.gateway.integrations." + module + ".mode", opposite);
            for (var env : new MockEnvironment[] {new MockEnvironment(), stale}) {
                var registry = registry(env, NONE);
                assertThat(registry.blocked("/biz/x/" + module + "/orders")).as(module).isEqualTo(!included);
                assertThat(registry.blocked("/mp/x/" + module + "/orders")).as(module).isEqualTo(!included);
                assertThat(registry.integrations().get(module).getMode()).isEqualTo(mode);
            }
        }
    }

    @Test
    @DisplayName("库存和支付沿用各自配置，销售渠道由构建决定")
    void defaultsComeFromTheExistingSwitches() {
        MockEnvironment env = new MockEnvironment()
                .withProperty("commerce.enabled", "true")
                .withProperty("shop.inventory.enabled", "true")
                .withProperty("shop.pay.deployment", "standalone");
        IntegrationRegistry registry = registry(env, only("PAY", "http://pay:8083"));
        assertThat(registry.integrations()).containsOnlyKeys("retail", "commerce", "food", "beauty", "pay", "inventory");
        assertThat(registry.integrations().get("commerce").isEnabled()).isEqualTo(Boolean.getBoolean("channel.build.embedded"));
        assertThat(registry.integrations().get("pay").getMode()).isEqualTo("standalone");
        assertThat(registry.integrations().get("inventory").isEnabled()).isTrue();
        assertThat(registry.integrations().get("retail").getMode()).isEqualTo("embedded");
    }

    @Test
    @DisplayName("★★★ 定位：按最长前缀、按段匹配（/ops/pay 不吞 /ops/payments 的地址）；不在任何对象下的地址不归谁")
    void ownerIsTheLongestSegmentPrefix() {
        IntegrationRegistry registry = registry(new MockEnvironment(), NONE);
        assertThat(registry.ownerOf("/biz/x/commerce/orders")).contains("commerce");
        assertThat(registry.ownerOf("/biz/goods")).contains("retail");
        assertThat(registry.ownerOf("/biz/payment/refund")).contains("pay");
        assertThat(registry.ownerOf("/ops/payments/refunds/R1/review")).contains("pay");
        assertThat(registry.ownerOf("/ops/pay")).contains("pay");
        assertThat(registry.ownerOf("/ops/payroll")).as("段边界：/ops/pay 不吞 /ops/payroll").contains("retail");
        assertThat(registry.ownerOf("/pay-ops/v1/refunds")).contains("pay");
        assertThat(registry.ownerOf("/internal/pay/v1/x")).isEmpty();
        assertThat(registry.ownerOf("/common/auth/login")).isEmpty();
    }

    @Test
    void salesChannelRoutesFollowTheJarEvenWithConflictingMallAndGatewaySettings() throws Exception {
        boolean packed = Boolean.getBoolean("channel.build.embedded");
        var stale = new MockEnvironment()
                .withProperty("commerce.enabled", Boolean.toString(!packed))
                .withProperty("shop.gateway.integrations.commerce.enabled", Boolean.toString(!packed))
                .withProperty("shop.gateway.integrations.commerce.mode", "standalone");
        for (var env : new MockEnvironment[] {new MockEnvironment(), stale}) {
            var registry = registry(env, NONE);
            assertThat(registry.integrations().get("commerce").getMode()).isEqualTo("embedded");
            var gate = new IntegrationGateFilter(registry);
            for (String path : new String[] {"/biz/x/commerce/orders", "/ops/x/commerce/providers"}) {
                var chain = new MockFilterChain();
                var response = new MockHttpServletResponse();
                gate.doFilter(new MockHttpServletRequest("GET", path), response, chain);
                assertThat(response.getStatus()).as(path).isEqualTo(packed ? 200 : 404);
                assertThat(chain.getRequest() != null).as(path).isEqualTo(packed);
            }
        }
    }

    @Test
    void disabledIntegrationAnswers404() throws Exception {
        var gate = new IntegrationGateFilter(registry(new MockEnvironment(), NONE));
        var blockedChain = new MockFilterChain();
        var blocked = new MockHttpServletResponse();
        gate.doFilter(new MockHttpServletRequest("GET", "/biz/inventory/items"), blocked, blockedChain);
        assertThat(blocked.getStatus()).isEqualTo(404);
        assertThat(blockedChain.getRequest()).isNull();

        MockFilterChain passChain = new MockFilterChain();
        MockHttpServletResponse pass = new MockHttpServletResponse();
        gate.doFilter(new MockHttpServletRequest("GET", "/biz/goods"), pass, passChain);
        assertThat(pass.getStatus()).isEqualTo(200);
        assertThat(passChain.getRequest()).isNotNull();
    }

    @Test
    @DisplayName("★★★ 显式配置覆盖默认值：只写一项，其余仍取默认")
    void explicitKeysOverrideDefaults() {
        MockEnvironment env = new MockEnvironment()
                .withProperty("shop.inventory.enabled", "true")
                .withProperty("shop.gateway.integrations.inventory.enabled", "false")
                .withProperty("shop.gateway.integrations.pay.read-timeout", "PT9S");
        IntegrationRegistry registry = registry(env, NONE);
        assertThat(registry.integrations().get("inventory").isEnabled()).isFalse();
        assertThat(registry.integrations().get("inventory").getEnds()).containsKey("biz");
        assertThat(registry.integrations().get("pay").getReadTimeout()).hasSeconds(9);
        assertThat(registry.blocked("/biz/inventory/items")).isTrue();
    }

    @Test
    @DisplayName("★★★ 启动校验：独立部署却没有服务地址，启动失败并指明是哪个对象")
    void standaloneWithoutAddressFailsAtStartup() {
        MockEnvironment env = new MockEnvironment().withProperty("shop.pay.deployment", "standalone");
        assertThatThrownBy(() -> registry(env, NONE))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("pay").hasMessageContaining("PAY");
        assertThat(registry(env, only("PAY", "http://pay:8083")).integrations().get("pay").getMode())
                .isEqualTo("standalone");
    }

    @Test
    @DisplayName("★★ 启动校验：同一前缀分给两个对象、前缀出了这一端、零售被关或远程化、取值不认识，都启动失败")
    void misconfigurationsFailAtStartup() {
        assertThatThrownBy(() -> registry(new MockEnvironment()
                .withProperty("shop.gateway.integrations.beauty.ends.biz[0]", "/biz/x/food"), NONE))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("/biz/x/food");
        assertThatThrownBy(() -> registry(new MockEnvironment()
                .withProperty("shop.gateway.integrations.food.ends.mp[0]", "/biz/x/food2"), NONE))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("mp");
        assertThatThrownBy(() -> registry(new MockEnvironment()
                .withProperty("shop.gateway.integrations.retail.enabled", "false"), NONE))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("retail");
        assertThatThrownBy(() -> registry(new MockEnvironment()
                .withProperty("shop.gateway.integrations.retail.mode", "standalone"), NONE))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("retail");
        assertThatThrownBy(() -> registry(new MockEnvironment()
                .withProperty("shop.gateway.integrations.pay.entry", "remote"), NONE))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("entry");
        assertThatThrownBy(() -> registry(new MockEnvironment()
                .withProperty("shop.gateway.integrations.pay.ends.app[0]", "/app/pay"), NONE))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("app");
    }

    @Test
    @DisplayName("★★ 新接入的对象可以只靠配置加进来；没列的端不为它建任何路由")
    void newIntegrationFromConfigOnly() {
        MockEnvironment env = new MockEnvironment()
                .withProperty("shop.gateway.integrations.workflow.enabled", "false")
                .withProperty("shop.gateway.integrations.workflow.service", "WORKFLOW")
                .withProperty("shop.gateway.integrations.workflow.entry", "proxy")
                .withProperty("shop.gateway.integrations.workflow.resources", "seed")
                .withProperty("shop.gateway.integrations.workflow.ends.ops[0]", "/ops/x/workflow");
        IntegrationRegistry registry = registry(env, NONE);
        assertThat(registry.ownerOf("/ops/x/workflow/tasks")).contains("workflow");
        assertThat(registry.blocked("/ops/x/workflow/tasks")).isTrue();
        assertThat(registry.ownerOf("/biz/x/workflow/tasks")).as("没开放 B 端").contains("retail");
        assertThat(Map.copyOf(registry.integrations())).containsKey("workflow");
    }
}
