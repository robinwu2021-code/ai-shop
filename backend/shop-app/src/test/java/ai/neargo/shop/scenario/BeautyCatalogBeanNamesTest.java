package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThatCode;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.context.annotation.ClassPathBeanDefinitionScanner;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;

/** Real retail/beauty controller discovery must coexist before deployment can instantiate either graph. */
class BeautyCatalogBeanNamesTest {
    @Test
    void retailAndBeautyPublicControllersHaveDistinctBeanNames() {
        assertDistinct("ai.neargo.shop.portal.mp", "ai.neargo.shop.beauty.api.mp");
    }

    /** 商家端也要扫：两边都有叫 BizStaffController 的类，没写名字时整个应用起不来。 */
    @Test
    void merchantAndBeautyControllersHaveDistinctBeanNames() {
        assertDistinct("ai.neargo.shop.portal.biz", "ai.neargo.shop.beauty.api.biz");
    }

    private static void assertDistinct(String... packages) {
        var environment = new StandardEnvironment();
        environment.setActiveProfiles("api");
        environment.getPropertySources().addFirst(new MapPropertySource("beauty-embedded", Map.of(
                "shop.beauty.enabled", "true", "shop.beauty.deployment", "embedded")));
        var scanner = new ClassPathBeanDefinitionScanner(new DefaultListableBeanFactory());
        scanner.setEnvironment(environment);
        assertThatCode(() -> scanner.scan(packages)).doesNotThrowAnyException();
    }
}
