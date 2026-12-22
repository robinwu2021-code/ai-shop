package ai.neargo.shop.commercebridge;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 门店准入表能被读出来，与网关的资源行放在一起看（TDD-权限统一到网关层-修复方案 第 1 步）。 */
@DisplayName("门店准入 · 路由表可读")
class StoreAdmissionRoutesTest {

    @Test
    @DisplayName("★★ 只描述 B 端入口；路径变量、通配方法都能匹配")
    void describesMerchantRoutesOnly() {
        assertThat(StoreAdmissionRoutes.describe("GET", "/biz/role-templates")).doesNotStartWith("DENY");
        assertThat(StoreAdmissionRoutes.describe("GET", "/biz/role-template/diff")).doesNotStartWith("DENY");
        assertThat(StoreAdmissionRoutes.describe("POST", "/biz/role-template/adopt")).doesNotStartWith("DENY");
        assertThat(StoreAdmissionRoutes.describe("POST", "/biz/role-template/apply")).doesNotStartWith("DENY");
        assertThat(StoreAdmissionRoutes.describe("GET", "/biz/role-template/apply")).startsWith("DENY");
        assertThat(StoreAdmissionRoutes.describe("GET", "/ops/auth/me")).isNull();
        assertThat(StoreAdmissionRoutes.describe("GET", "/mp/goods")).isNull();
        assertThat(StoreAdmissionRoutes.describe("GET", null)).isNull();
        // 登录、建店这类账户级入口不要求选门店
        assertThat(StoreAdmissionRoutes.describe("POST", "/biz/merchant/quick-start")).isNotBlank();
        assertThat(StoreAdmissionRoutes.describe("*", "/biz/goods")).isNotBlank();
        assertThat(StoreAdmissionRoutes.describe("GET", "/biz/register/products"))
                .isEqualTo(StoreAdmissionRoutes.describe("GET", "/biz/goods")).doesNotStartWith("DENY");
        assertThat(StoreAdmissionRoutes.describe("POST", "/biz/register/products")).startsWith("DENY");
        assertThat(StoreAdmissionRoutes.describe("GET", "/biz/register/holds")).doesNotStartWith("DENY");
        for (String resource : new String[]{"holds", "hold-claims", "hold-releases", "hold-payments"}) {
            assertThat(StoreAdmissionRoutes.describe("POST", "/biz/register/" + resource)).doesNotStartWith("DENY");
        }
        assertThat(StoreAdmissionRoutes.describe("GET", "/biz/register/hold-payments")).startsWith("DENY");
        assertThat(StoreAdmissionRoutes.describe("GET", "/biz/stores/{storeNo}/features")).isNotBlank();
        // 实时通知：Pocket 现在只调建连，回执不在 PocketRoutesAdmissionTest 的清单里，在这里盯住
        assertThat(StoreAdmissionRoutes.describe("POST", "/biz/realtime/stream")).doesNotStartWith("DENY");
        assertThat(StoreAdmissionRoutes.describe("POST", "/biz/realtime/ack")).doesNotStartWith("DENY");
    }

    @Test
    @DisplayName("★★ 不经过门店准入的两类如实标出来，不照着准入表误标成关闭")
    void routesThatBypassAdmissionAreNotShownAsDenied() {
        assertThat(StoreAdmissionRoutes.describe("GET", "/biz/pay/v2/onboardings")).startsWith("NOT_APPLIED");
        assertThat(StoreAdmissionRoutes.describe("POST", "/biz/auth/captcha/challenge")).startsWith("NOT_APPLIED");
        assertThat(StoreAdmissionRoutes.describe("POST", "/biz/auth/login")).startsWith("NOT_APPLIED");
    }

    @Test
    @DisplayName("★★★ 没登记进准入表的门店路由默认关闭：它在这里显示为 DENY，而不是悄悄没有")
    void unknownStoreRouteIsShownAsDenied() {
        assertThat(StoreAdmissionRoutes.describe("GET", "/biz/stores/{storeNo}/no-such-feature")).startsWith("DENY");
    }
}
