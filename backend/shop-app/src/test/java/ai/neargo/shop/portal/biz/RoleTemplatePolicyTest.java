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
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

/** 「美业店长」（V12）哪些门店选得到，以及共用的「店长」为什么不带预约权限（TDD-店长预约权限）。功能矩阵走真实计算。 */
class RoleTemplatePolicyTest {

    private static final String STORE = "ST-A";
    private static final String BIZ = "END_BIZ_APP";
    private static final RoleCatalog.Meta ANY_INDUSTRY = new RoleCatalog.Meta("CORE", 20, "", "", "");
    private static final List<String> MANAGER = BizPerms.of(Set.of(BizPerms.MANAGER)).stream().toList();

    private boolean printEnabled = true;

    @AfterEach
    void clear() {
        BizContext.clear();
    }

    @Test
    @DisplayName("开通了预约和收款的服务业门店选得到美业店长")
    void beautyStoreCanAssignBeautyManager() throws IOException {
        assertThat(beautyManager("SERVICE", PayActivation.ACTIVE, BIZ, "END_SERVICE")).isTrue();
    }

    @Test
    @DisplayName("别的行业、没开通预约、没开通收款的门店都选不到美业店长")
    void othersCannotAssignBeautyManager() throws IOException {
        assertThat(beautyManager("RETAIL", PayActivation.ACTIVE, BIZ, "END_RETAIL")).as("零售").isFalse();
        assertThat(beautyManager("FOOD", PayActivation.ACTIVE, BIZ, "END_FNB")).as("餐饮").isFalse();
        assertThat(beautyManager("RETAIL", PayActivation.ACTIVE, BIZ, "END_SERVICE")).as("行业不对").isFalse();
        assertThat(beautyManager("SERVICE", PayActivation.ACTIVE, BIZ)).as("美业免费版").isFalse();
        assertThat(beautyManager("SERVICE", PayActivation.NOT_ACTIVE, BIZ, "END_SERVICE")).as("没开通收款").isFalse();
    }

    @Test
    @DisplayName("打印功能没开：打印的码没有登记，选不到美业店长")
    void printingOffHidesBeautyManager() throws IOException {
        printEnabled = false;
        assertThat(beautyManager("SERVICE", PayActivation.ACTIVE, BIZ, "END_SERVICE")).isFalse();
    }

    @Test
    @DisplayName("★ 共用的店长各行业都选得到；带上预约权限，没有预约功能的门店就选不到了")
    void sharedManagerStaysWithoutBooking() {
        var withBooking = new ArrayList<>(MANAGER);
        withBooking.add(BizPerms.BOOKING_VIEW);
        for (var store : Map.of("SERVICE", "END_SERVICE", "RETAIL", "END_RETAIL", "FOOD", "END_FNB").entrySet()) {
            assertThat(accepts(store.getKey(), PayActivation.ACTIVE, ANY_INDUSTRY, MANAGER, BIZ, store.getValue()))
                    .as(store.getKey()).isTrue();
        }
        assertThat(accepts("RETAIL", PayActivation.ACTIVE, ANY_INDUSTRY, withBooking, BIZ, "END_RETAIL")).isFalse();
    }

    @Test
    @DisplayName("★ 排班功能认 biz:store 之后，餐饮店长仍然只有餐饮门店选得到")
    void scheduleFeatureDoesNotWidenFoodManager() throws IOException {
        var points = points("V8__food_role_templates.sql", "FNB_MANAGER");
        assertThat(points).contains(BizPerms.STORE);
        var food = new RoleCatalog.Meta("BUSINESS", 86, "", "FOOD", "");
        assertThat(accepts("FOOD", PayActivation.ACTIVE, food, points, BIZ, "END_FNB")).as("餐饮").isTrue();
        assertThat(accepts("SERVICE", PayActivation.ACTIVE, food, points, BIZ, "END_SERVICE")).as("美业").isFalse();
        assertThat(accepts("RETAIL", PayActivation.ACTIVE, food, points, BIZ, "END_RETAIL")).as("零售").isFalse();
    }

    /** 码与行业直接读迁移，不另抄一份。 */
    private boolean beautyManager(String businessType, PayActivation pay, String... entitlements)
            throws IOException {
        String sql = migration("V12__beauty_manager_template.sql");
        var points = points("V12__beauty_manager_template.sql", "BEAUTY_MANAGER");
        assertThat(points).hasSize(18).doesNotHaveDuplicates().containsAll(MANAGER);
        var industry = Pattern.compile("'industry','(\\w+)'").matcher(sql);
        assertThat(industry.find()).isTrue();
        return accepts(businessType, pay, new RoleCatalog.Meta("BUSINESS", 88, "", industry.group(1), ""), points,
                entitlements);
    }

    private static String migration(String file) throws IOException {
        return Files.readString(Path.of("src/main/resources/db/n_base", file));
    }

    private static List<String> points(String file, String template) throws IOException {
        return Pattern.compile("'" + template + "' AS code,'([a-z:]+)'").matcher(migration(file)).results()
                .map(m -> m.group(1)).toList();
    }

    private boolean accepts(String businessType, PayActivation pay, RoleCatalog.Meta meta,
            List<String> template, String... entitlements) {
        BizContext.set(new BizContext("E1", Set.of(), Set.of(), Set.of(STORE), STORE, true, Map.of(), Map.of()));
        var points = BizPerms.assignableCodes().stream().map(code -> new MenuPointVO(code, code, null, null, null,
                code, "IMPLEMENTED", true, null, "ACTION", 0)).toList();
        var config = mock(PermConfigService.class);
        when(config.functions("BIZ")).thenReturn(List.of(new MenuFunctionVO("BIZ_ROLE_PERMS", "", null, null, 0, points)));
        var registry = mock(FunctionRegistry.class);
        when(registry.registered(any(Realm.class), anyString())).thenAnswer(
                call -> printEnabled || !call.getArgument(1, String.class).startsWith("biz:print:"));

        var rights = List.of(entitlements).stream().map(code -> new Right(code, code, "ACTIVE", new Interval(1L, null),
                List.of(), List.of(), null, null, "CHECK_END_ACCESS")).toList();
        var store = new StoreContext(STORE, "E1", CommerceModel.STORE_V1, businessType, "ACTIVE", "ACTIVE", true,
                List.of("OWNER"), true, 100L, 7L, null, null,
                new Entitlements(STORE, CommerceModel.STORE_V1, 7L, rights, 100L, null));
        var catalog = new PlanCatalog(businessType, 1L, "PUBLISHED", List.of(new PlanCard("P", "PV", PlanTier.PRO, "", "",
                List.of(entitlements), "ON_SALE", List.of(), "INCLUDED", true)));
        var features = mock(BizStoreFeatureController.class);
        when(features.features(STORE)).thenReturn(
                StoreFeatureMatrix.forStore(store, catalog, Set.of("*"), pay));
        @SuppressWarnings("unchecked")
        ObjectProvider<BizStoreFeatureController> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(features);
        return new RoleTemplatePolicy(config, registry, provider).current().accepts(meta, template);
    }
}
