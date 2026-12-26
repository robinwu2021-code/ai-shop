package ai.neargo.shop.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.Messages;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.context.support.ResourceBundleMessageSource;

/** 没权限的提示里，权限名跟着请求语言走，也不会是空的（验证 D62） */
class PermLabelTest {

    @BeforeEach
    void messages() {
        var source = new ResourceBundleMessageSource();
        source.setBasename("i18n/messages");
        source.setDefaultEncoding("UTF-8");
        source.setFallbackToSystemLocale(false);
        new Messages(source);
        BizContext.set(new BizContext("E1", Set.of(), Set.of(), Set.of("S1"), "S1", false, Map.of(),
                Map.of("S1", Set.of())));
    }

    @AfterEach
    void clear() {
        LocaleContextHolder.resetLocaleContext();
        BizContext.clear();
    }

    @Test
    void thePermissionIsNamedInTheRequestLanguage() {
        assertThat(label(Locale.SIMPLIFIED_CHINESE)).isEqualTo("看别人的班次");
        assertThat(label(Locale.TRADITIONAL_CHINESE)).isEqualTo("看別人的班次");
        assertThat(label(Locale.ENGLISH)).isEqualTo("View other staff shifts");
        assertThat(BizPerms.labelOf("biz:nobody:knows")).isEqualTo("biz:nobody:knows");
    }

    @Test
    void theRefusalCarriesThatName() {
        LocaleContextHolder.setLocale(Locale.TRADITIONAL_CHINESE);
        assertThatThrownBy(() -> new PermChecker(null).canAnyBiz(BizPerms.POS_SHIFT_OTHERS))
                .isInstanceOfSatisfying(BizException.class, e -> assertThat(e.args()).containsExactly("看別人的班次"));
    }

    /** 没登记的业务端没有哪个权限能进：不说「缺权限（空白）」，交给通用的没有操作权限 */
    @Test
    void whenNoPermissionCouldHelpItIsAPlainRefusal() {
        assertThat(new PermChecker(null).canAnyBiz()).isFalse();
    }

    private static String label(Locale locale) {
        LocaleContextHolder.setLocale(locale);
        return BizPerms.labelOf(BizPerms.POS_SHIFT_OTHERS);
    }
}
