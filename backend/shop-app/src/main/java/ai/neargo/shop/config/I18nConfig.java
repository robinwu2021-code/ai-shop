package ai.neargo.shop.config;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.context.MessageSource;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.support.ReloadableResourceBundleMessageSource;
import org.springframework.http.HttpHeaders;
import org.springframework.web.servlet.LocaleResolver;
import org.springframework.web.servlet.i18n.AcceptHeaderLocaleResolver;

import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;

/**
 * 服务端文案本地化：{@code Accept-Language} → zh-CN / zh-TW / en / ar，回落链 zh-CN（[矩阵 C-17.2]）。
 *
 * <p>回落到 zh-CN 而不是系统默认 Locale：服务器 Locale 取决于容器镜像，
 * 同一份代码在不同环境会回落到不同语言 —— 这类问题只在海外环境才暴露。
 */
@Configuration
public class I18nConfig {

    @Bean
    MessageSource messageSource() {
        var source = new ReloadableResourceBundleMessageSource();
        source.setBasename("classpath:i18n/messages");
        source.setDefaultEncoding(StandardCharsets.UTF_8.name());
        source.setDefaultLocale(Locale.SIMPLIFIED_CHINESE);
        source.setFallbackToSystemLocale(false);
        return source;
    }

    @Bean
    LocaleResolver localeResolver() {
        return new AcceptHeaderLocaleResolver() {
            @Override
            public Locale resolveLocale(HttpServletRequest request) {
                /*
                 * 自己读请求头，不用 request.getLocales()：Tomcat 那边只留语言和地区，Hant / Hans 会丢，
                 * 而 Pocket 发的就是不带地区的 zh-Hant —— 台湾店看到的后端文字会全是简体。
                 */
                String header = String.join(",", Collections.list(request.getHeaders(HttpHeaders.ACCEPT_LANGUAGE)));
                try {
                    return Locale.LanguageRange.parse(header).stream()
                            .map(range -> supported(Locale.forLanguageTag(range.getRange())))
                            .filter(Objects::nonNull).findFirst().orElse(Locale.SIMPLIFIED_CHINESE);
                } catch (IllegalArgumentException malformedOrAbsent) {
                    return Locale.SIMPLIFIED_CHINESE;
                }
            }
        };
    }

    /**
     * 归到有词条的那几种。繁体有好几种写法（{@code zh-Hant}、{@code zh-TW}、{@code zh-HK}、{@code zh-MO}），
     * 框架自带的匹配只认语言加地区，会把它们都当成简体。
     *
     * @return 没有词条的语言为 null
     */
    private static Locale supported(Locale asked) {
        return switch (asked.getLanguage()) {
            case "zh" -> "Hant".equals(asked.getScript())
                    || asked.getScript().isEmpty() && Set.of("TW", "HK", "MO").contains(asked.getCountry())
                            ? Locale.TRADITIONAL_CHINESE : Locale.SIMPLIFIED_CHINESE;
            case "en" -> Locale.ENGLISH;
            case "ar" -> Locale.forLanguageTag("ar");
            default -> null;
        };
    }
}
