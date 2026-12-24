package ai.neargo.shop.beauty.config;

import ai.neargo.shop.beauty.api.biz.BeautyStoreAdmission;
import ai.neargo.shop.beauty.api.biz.BizStorePolicyController;
import ai.neargo.shop.beauty.api.mp.MpStoreController;
import ai.neargo.shop.spi.user.StoreDirectoryPort;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import java.util.Locale;
import java.util.Set;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;

/** Public ingress reuses the host's authentication and requires an explicit deployment selection. */
@AutoConfiguration
@ConditionalOnBeautyWebEnabled
@Profile({"api", "ops"})
@ComponentScan(basePackageClasses = {BizStorePolicyController.class, MpStoreController.class})
public class BeautyWebAutoConfiguration {
    public BeautyWebAutoConfiguration(Environment environment) {
        String deployment = environment.getProperty("shop.beauty.deployment", "").toLowerCase(Locale.ROOT);
        if (!Set.of("embedded", "standalone").contains(deployment)) {
            throw new IllegalStateException("shop.beauty.deployment must explicitly select embedded or standalone");
        }
    }

    @Bean
    WebMvcConfigurer beautyStoreAdmissionConfigurer(ObjectProvider<StoreDirectoryPort> directories) {
        return new WebMvcConfigurer() {
            @Override
            public void addInterceptors(InterceptorRegistry registry) {
                registry.addInterceptor(new BeautyStoreAdmission(directories)).addPathPatterns(BeautyStoreAdmission.PATHS);
            }
        };
    }
}
