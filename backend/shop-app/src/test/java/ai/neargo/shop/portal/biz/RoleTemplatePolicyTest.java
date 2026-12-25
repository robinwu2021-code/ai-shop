package ai.neargo.shop.portal.biz;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ai.neargo.commerce.api.common.CommerceModel;
import ai.neargo.commerce.api.common.PlanTier;
import ai.neargo.commerce.api.foundation.FoundationQueryFacade.Entitlements;
import ai.neargo.commerce.api.foundation.FoundationQueryFacade.Interval;
import ai.neargo.commerce.api.foundation.FoundationQueryFacade.PlanCard;
import ai.neargo.commerce.api.foundation.FoundationQueryFacade.PlanCatalog;
import ai.neargo.commerce.api.foundation.FoundationQueryFacade.Right;
import ai.neargo.commerce.api.foundation.FoundationQueryFacade.StoreContext;
import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.auth.BizPerms;
import ai.neargo.shop.auth.Realm;
import ai.neargo.shop.gateway.core.function.FunctionRegistry;
import ai.neargo.shop.merchant.service.RoleCatalog;
import ai.neargo.shop.platform.perm.PermConfigService;
import ai.neargo.shop.platform.perm.PermConfigService.MenuFunctionVO;
import ai.neargo.shop.platform.perm.PermConfigService.MenuPointVO;
import ai.neargo.shop.portal.biz.feature.StoreFeatureMatrix;
import ai.neargo.shop.portal.biz.feature.StoreFeatureMatrix.PayActivation;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

/** 店长模板带上某个码之后，哪些门店还能分配「店长」（TDD-店长预约权限 §1）。功能矩阵走真实计算。 */
class RoleTemplatePolicyTest {

    private static final String STORE = "ST-A";
    private static final String BIZ = "END_BIZ_APP";
    private static final RoleCatalog.Meta ANY_INDUSTRY = new RoleCatalog.Meta("CORE", 20, "", "", "");
    private static final List<String> WITH_STOCK = List.of(BizPerms.ORDER_VIEW, BizPerms.POS_SHIFT_OTHERS,
            BizPerms.STOCK, BizPerms.STOCK_ALIGN);
    private static final List<String> WITH_BOOKING = List.copyOf(BizPerms.of(Set.of(BizPerms.MANAGER)));

    @AfterEach
    void clear() {
        BizContext.clear();
    }

    @Test
    @DisplayName("开通了预约功能的门店：带预约两项的店长模板可以分配")
    void bookingStoreCanAssignManager() {
        assertThat(accepts("SERVICE", WITH_BOOKING, BIZ, "END_SERVICE")).isTrue();
    }

    @Test
    @DisplayName("V10 的库存两项不挡任何行业")
    void stockCodesDoNotHideManager() {
        assertThat(accepts("SERVICE", WITH_STOCK, BIZ, "END_SERVICE")).isTrue();
        assertThat(accepts("RETAIL", WITH_STOCK, BIZ, "END_RETAIL")).isTrue();
        assertThat(accepts("FNB", WITH_STOCK, BIZ, "END_FNB")).isTrue();
    }

    @Test
    @DisplayName("★★★ 现状：没有预约功能的门店会选不到带预约两项的店长 —— 这条没改之前 V12 不能执行")
    void bookingCodesHideManagerWhereBookingIsNotEnabled() {
        assertThat(accepts("RETAIL", WITH_BOOKING, BIZ, "END_RETAIL")).as("零售").isFalse();
        assertThat(accepts("FNB", WITH_BOOKING, BIZ, "END_FNB")).as("餐饮").isFalse();
        assertThat(accepts("SERVICE", WITH_BOOKING, BIZ)).as("美业免费版").isFalse();
    }

    private static boolean accepts(String businessType, List<String> template, String... entitlements) {
        BizContext.set(new BizContext("E1", Set.of(), Set.of(), Set.of(STORE), STORE, true, Map.of(), Map.of()));
        var points = BizPerms.assignableCodes().stream().map(code -> new MenuPointVO(code, code, null, null, null,
                code, "IMPLEMENTED", true, null, "ACTION", 0)).toList();
        var config = mock(PermConfigService.class);
        when(config.functions("BIZ")).thenReturn(List.of(new MenuFunctionVO("BIZ_ROLE_PERMS", "", null, null, 0, points)));
        var registry = mock(FunctionRegistry.class);
        when(registry.registered(any(Realm.class), anyString())).thenReturn(true);

        var rights = List.of(entitlements).stream().map(code -> new Right(code, code, "ACTIVE", new Interval(1L, null),
                List.of(), List.of(), null, null, "CHECK_END_ACCESS")).toList();
        var store = new StoreContext(STORE, "E1", CommerceModel.STORE_V1, businessType, "ACTIVE", "ACTIVE", true,
                List.of("OWNER"), true, 100L, 7L, null, null,
                new Entitlements(STORE, CommerceModel.STORE_V1, 7L, rights, 100L, null));
        var catalog = new PlanCatalog(businessType, 1L, "PUBLISHED", List.of(new PlanCard("P", "PV", PlanTier.PRO, "", "",
                List.of(entitlements), "ON_SALE", List.of(), "INCLUDED", true)));
        var features = mock(BizStoreFeatureController.class);
        when(features.features(STORE)).thenReturn(
                StoreFeatureMatrix.forStore(store, catalog, Set.of("*"), PayActivation.ACTIVE));
        @SuppressWarnings("unchecked")
        ObjectProvider<BizStoreFeatureController> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(features);
        return new RoleTemplatePolicy(config, registry, provider).current().accepts(ANY_INDUSTRY, template);
    }
}
