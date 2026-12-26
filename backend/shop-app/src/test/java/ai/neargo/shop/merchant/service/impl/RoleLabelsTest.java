package ai.neargo.shop.merchant.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ai.neargo.shop.auth.BizPerms;
import ai.neargo.shop.common.Messages;
import ai.neargo.shop.merchant.dto.RoleVO;
import ai.neargo.shop.merchant.entity.MchRole;
import ai.neargo.shop.merchant.entity.MchStore;
import ai.neargo.shop.merchant.mapper.MerchantMappers.MchRoleMapper;
import ai.neargo.shop.merchant.mapper.MerchantMappers.MchStoreMapper;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.context.support.ResourceBundleMessageSource;

/** 岗位列表里的岗位名与权限名跟着请求语言走，用真实词条验证（D72） */
class RoleLabelsTest {

    private static final Locale ARABIC = Locale.forLanguageTag("ar");

    @BeforeEach
    void messages() {
        var source = new ResourceBundleMessageSource();
        source.setBasename("i18n/messages");
        source.setDefaultEncoding("UTF-8");
        source.setFallbackToSystemLocale(false);
        new Messages(source);
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""), MchStore.class);
    }

    @AfterEach
    void clear() {
        LocaleContextHolder.resetLocaleContext();
    }

    @Test
    void theOwnerIsNamedInTheRequestLanguage() {
        assertThat(name(Locale.SIMPLIFIED_CHINESE, BizPerms.OWNER, "老板")).isEqualTo("老板");
        assertThat(name(Locale.TRADITIONAL_CHINESE, BizPerms.OWNER, "老板")).isEqualTo("老闆");
        assertThat(name(Locale.ENGLISH, BizPerms.OWNER, "老板")).isEqualTo("Owner");
        assertThat(name(ARABIC, BizPerms.OWNER, "老板")).isEqualTo("المالك");
    }

    /** 每个内建岗位，平台起过的每一个名称，在英文与阿拉伯文下都不能剩中文 */
    @Test
    void everyNameThePlatformGaveIsTranslated() {
        Map<String, List<String>> given = Map.ofEntries(
                Map.entry("OWNER", List.of("老板")), Map.entry("MANAGER", List.of("店长")),
                Map.entry("CLERK", List.of("收银员", "店员")), Map.entry("PICKER", List.of("理货员", "仓管")),
                Map.entry("COURIER", List.of("配送员")), Map.entry("CS", List.of("客服")),
                Map.entry("ORDER_TAKER", List.of("开单员")), Map.entry("TECHNICIAN", List.of("技师")),
                Map.entry("SYS_FINANCE", List.of("财务")), Map.entry("SYS_PRODUCT_MANAGER", List.of("商品管理员")),
                Map.entry("SYS_MARKETING", List.of("营销专员")), Map.entry("SYS_RECEPTIONIST", List.of("前台接待")),
                Map.entry("SYS_FNB_WAITER", List.of("餐饮服务员")), Map.entry("SYS_FNB_CASHIER", List.of("餐饮收银员")),
                Map.entry("SYS_FNB_MANAGER", List.of("餐饮店长")), Map.entry("SYS_BEAUTY_MANAGER", List.of("美业店长")));
        given.forEach((code, names) -> names.forEach(stored -> {
            for (Locale locale : List.of(Locale.ENGLISH, ARABIC)) {
                assertThat(name(locale, code, stored)).as("%s %s %s", code, stored, locale)
                        .isNotBlank().doesNotContainPattern("\\p{IsHan}");
            }
        }));
    }

    @Test
    void permissionsAreNamedInTheRequestLanguage() {
        LocaleContextHolder.setLocale(Locale.TRADITIONAL_CHINESE);
        assertThat(role("R1", "夜班", false).permLabels()).containsExactly("看別人的班次");
        LocaleContextHolder.setLocale(Locale.ENGLISH);
        assertThat(role("R1", "夜班", false).permLabels()).containsExactly("View other staff shifts");
        LocaleContextHolder.setLocale(Locale.SIMPLIFIED_CHINESE);
        assertThat(role("R1", "夜班", false).permLabels()).containsExactly("看别人的班次");
    }

    private static String name(Locale locale, String code, String stored) {
        LocaleContextHolder.setLocale(locale);
        return role(code, stored, true).name();
    }

    private static RoleVO role(String code, String stored, boolean builtin) {
        var row = new MchRole();
        row.setEntityNo("E1");
        row.setRoleCode(code);
        row.setName(stored);
        row.setBuiltin(builtin);
        var roles = mock(MchRoleMapper.class);
        when(roles.selectList(any())).thenReturn(List.of(row));
        var grants = mock(StoreRoleGrants.class);
        when(grants.roleOwners("E1")).thenReturn(List.of("E1"));
        var points = mock(RolePointStore.class);
        when(points.ofRoles(any())).thenReturn(
                Map.of(new RolePointStore.Key("E1", code), Set.of(BizPerms.POS_SHIFT_OTHERS)));
        return new MerchantRoleServiceImpl(roles, grants, mock(MchStoreMapper.class), null, points)
                .list("E1").getFirst();
    }
}
