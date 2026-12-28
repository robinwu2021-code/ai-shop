package ai.neargo.shop.beauty.config;

import ai.neargo.shop.beauty.api.biz.BizStorePolicyController;
import ai.neargo.shop.beauty.api.mp.MpStoreController;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.context.annotation.Profile;

/** Public ingress reuses the host's authentication. */
@AutoConfiguration
@Profile({"api", "ops"})
@ComponentScan(basePackageClasses = {BizStorePolicyController.class, MpStoreController.class})
public class BeautyWebAutoConfiguration {
}
