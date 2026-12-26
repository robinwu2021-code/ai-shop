package ai.neargo.shop.merchant.service.impl;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.common.Messages;
import java.util.Locale;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.context.support.StaticMessageSource;

/** 内置岗位名按语言给；平台脚本起过的旧名也算平台的，运营改过的名不动（验证 D63） */
class PlatformRoleNamesTest {

    @BeforeEach
    void messages() {
        var source = new StaticMessageSource();
        source.addMessage("role.platform.picker", Locale.SIMPLIFIED_CHINESE, "理货员");
        source.addMessage("role.platform.picker", Locale.TRADITIONAL_CHINESE, "理貨員");
        new Messages(source);
        LocaleContextHolder.setLocale(Locale.TRADITIONAL_CHINESE);
    }

    @AfterEach
    void clear() {
        LocaleContextHolder.resetLocaleContext();
        new Messages(null);
    }

    @Test
    void bothNamesThePlatformGaveAreTranslated() {
        assertThat(PlatformRoleNames.shown("PICKER", "仓管")).isEqualTo("理貨員");
        assertThat(PlatformRoleNames.shown("SYS_PICKER", "理货员")).isEqualTo("理貨員");
    }

    @Test
    void aNameSomeoneChoseIsKept() {
        assertThat(PlatformRoleNames.shown("PICKER", "夜班仓管")).isEqualTo("夜班仓管");
        assertThat(PlatformRoleNames.shown("R_OWN", "仓管")).isEqualTo("仓管");
        assertThat(PlatformRoleNames.shown("PICKER", null)).isNull();
    }
}
