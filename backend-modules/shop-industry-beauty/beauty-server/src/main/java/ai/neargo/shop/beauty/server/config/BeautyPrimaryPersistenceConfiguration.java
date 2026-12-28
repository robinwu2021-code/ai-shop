package ai.neargo.shop.beauty.server.config;

import ai.neargo.shop.beauty.config.BeautyCheckoutClientConfiguration;
import ai.neargo.shop.beauty.config.BeautyMerchantClientConfiguration;
import ai.neargo.shop.beauty.config.BeautyProductClientConfiguration;
import ai.neargo.shop.common.AuditMetaObjectHandler;
import ai.neargo.shop.common.config.ModuleDataSourceRegistrar;
import ai.neargo.shop.common.config.PrimaryPersistenceConfiguration;
import ai.neargo.shop.svc.ConfigServiceLocator;
import ai.neargo.shop.svc.InternalHttp;

import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;

/** 独立美业进程与宿主使用相同的数据源绑定，未单独配置的交易库和行业库复用主库。 */
@Configuration(proxyBeanMethods = false)
@Import({
    PrimaryPersistenceConfiguration.class,
    ModuleDataSourceRegistrar.class,
    AuditMetaObjectHandler.class,
    BeautyProductClientConfiguration.class,
    BeautyMerchantClientConfiguration.class,
    BeautyCheckoutClientConfiguration.class,
    InternalHttp.class,
    ConfigServiceLocator.class
})
public class BeautyPrimaryPersistenceConfiguration {}
