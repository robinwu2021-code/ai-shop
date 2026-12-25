package ai.neargo.shop.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Collections;
import java.util.Enumeration;
import java.util.Locale;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.mock.web.MockHttpServletRequest;

/** 台湾店看到的是繁体（X42）：请求头里的繁体标签要认得，没翻译的词条回落简体 */
class TraditionalChineseTest {

    private final I18nConfig config = new I18nConfig();

    @ParameterizedTest(name = "[{0}] → {1}")
    @CsvSource(delimiter = '|', value = {
            "zh-Hant|zh-TW", "zh-Hant-TW|zh-TW", "zh-TW|zh-TW", "zh-HK|zh-TW", "zh-MO|zh-TW", "zh-Hant-HK|zh-TW",
            "zh-TW,zh;q=0.9,en;q=0.8|zh-TW",
            "zh-CN|zh-CN", "zh-Hans|zh-CN", "zh-Hans-HK|zh-CN", "zh|zh-CN", "zh-CN,zh-TW;q=0.5|zh-CN",
            "*|zh-CN", "zh_TW;;|zh-CN", "en|en", "en-US|en", "ar-EG|ar", "fr,en;q=0.5|en", "fr|zh-CN"})
    @DisplayName("请求头 → 用哪种文案")
    void localeOfTheRequest(String header, String expected) {
        assertThat(resolve(header).toLanguageTag()).isEqualTo(expected);
    }

    @Test
    @DisplayName("没带请求头：简体")
    void noHeaderMeansSimplified() {
        assertThat(config.localeResolver().resolveLocale(new MockHttpServletRequest())).isEqualTo(Locale.SIMPLIFIED_CHINESE);
    }

    @Test
    @DisplayName("身份名用繁体；MANAGER 叫「主管」—— Pocket 把「店長」当成老板")
    void identityNames() {
        assertThat(text("auth.identity.role.owner", "zh-Hant")).isEqualTo("店主");
        assertThat(text("auth.identity.role.manager", "zh-Hant")).isEqualTo("主管");
        assertThat(text("auth.identity.role.clerk", "zh-TW")).isEqualTo("店員");
        assertThat(text("auth.identity.role.clerk", "zh-CN")).isEqualTo("店员");
    }

    @Test
    @DisplayName("还没有繁体的词条回落简体，不是显示键名")
    void untranslatedFallsBackToSimplified() {
        assertThat(text("err.auth.login_ticket_invalid", "zh-Hant"))
                .isEqualTo(text("err.auth.login_ticket_invalid", "zh-CN")).doesNotContain("err.");
    }

    private String text(String key, String header) {
        return config.messageSource().getMessage(key, null, resolve(header));
    }

    private Locale resolve(String header) {
        // Tomcat 的 getLocales() 只留语言和地区，Hant / Hans 会丢；模拟请求不丢，所以这里照 Tomcat 来
        var request = new MockHttpServletRequest() {
            @Override
            public Enumeration<Locale> getLocales() {
                return Collections.enumeration(Collections.list(super.getLocales()).stream()
                        .map(l -> Locale.of(l.getLanguage(), l.getCountry())).toList());
            }
        };
        request.addHeader("Accept-Language", header);
        return config.localeResolver().resolveLocale(request);
    }
}
