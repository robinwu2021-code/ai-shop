package ai.neargo.commerce.starter;

import ai.neargo.commerce.starter.http.*;

import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.*;
import org.springframework.context.annotation.*;

/** Mall routes: authorized by the host, executed by the mall service. */
@AutoConfiguration
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnProperty(
        prefix = "commerce",
        name = {"enabled", "mall.enabled", "mall.http.enabled"},
        havingValue = "true")
public class CommerceMallHttpAutoConfiguration {
    /**
     * Merchant surface (/biz/stores/{storeNo}/mall/**). A host that splits public and internal
     * deployments turns it off on the internal instance with
     * {@code commerce.mall.http.buyer.enabled=false}, so those routes do not exist there.
     */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnProperty(
            prefix = "commerce.mall.http.buyer",
            name = "enabled",
            havingValue = "true",
            matchIfMissing = true)
    @Import({
        CommerceBuyerMallHttpController.class,
        CommerceStorefrontHttpController.class,
        CommerceOfflineBuyerHttpController.class
    })
    static class Buyer {}

    /**
     * Operator surface (/ops/**: catalog, orders, subscription sources, offline review). A host
     * turns it off on its public instance with {@code commerce.mall.http.operator.enabled=false}.
     */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnProperty(
            prefix = "commerce.mall.http.operator",
            name = "enabled",
            havingValue = "true",
            matchIfMissing = true)
    @Import({
        CommerceCatalogHttpController.class,
        CommerceMallProductHttpController.class,
        CommerceOpsMallHttpController.class,
        CommerceSourceHttpController.class,
        CommerceOfflineOpsHttpController.class
    })
    static class Operator {}
}
