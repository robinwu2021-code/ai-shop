package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThatCode;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.context.annotation.ClassPathBeanDefinitionScanner;
import org.springframework.core.env.StandardEnvironment;

/** Real retail/beauty controller discovery must coexist before deployment can instantiate either graph. */
class BeautyCatalogBeanNamesTest {
    @Test
    void retailAndBeautyPublicControllersHaveDistinctBeanNames() {
        var environment = new StandardEnvironment();
        environment.setActiveProfiles("api");
        var scanner = new ClassPathBeanDefinitionScanner(new DefaultListableBeanFactory());
        scanner.setEnvironment(environment);
        assertThatCode(() -> scanner.scan("ai.neargo.shop.portal.mp", "ai.neargo.shop.beauty.api.mp"))
                .doesNotThrowAnyException();
    }
}
