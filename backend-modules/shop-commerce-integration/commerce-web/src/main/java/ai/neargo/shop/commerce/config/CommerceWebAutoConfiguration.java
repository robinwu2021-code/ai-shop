package ai.neargo.shop.commerce.config;

import ai.neargo.shop.commerce.api.CommerceRequestScope;
import ai.neargo.shop.commerce.api.biz.BizAccountOperationController;
import ai.neargo.shop.commerce.api.biz.BizCatalogPreviewController;
import ai.neargo.shop.commerce.api.biz.BizCatalogScopeController;
import ai.neargo.shop.commerce.api.biz.BizChannelAccountController;
import ai.neargo.shop.commerce.api.biz.BizChannelAfterSaleController;
import ai.neargo.shop.commerce.api.biz.BizChannelAuthorizationController;
import ai.neargo.shop.commerce.api.biz.BizChannelAvailabilityController;
import ai.neargo.shop.commerce.api.biz.BizChannelConnectionController;
import ai.neargo.shop.commerce.api.biz.BizChannelFulfillmentController;
import ai.neargo.shop.commerce.api.biz.BizChannelOperationController;
import ai.neargo.shop.commerce.api.biz.BizChannelOrderController;
import ai.neargo.shop.commerce.api.biz.BizChannelProviderController;
import ai.neargo.shop.commerce.api.biz.BizChannelRedemptionController;
import ai.neargo.shop.commerce.api.biz.BizChannelStatementController;
import ai.neargo.shop.commerce.api.biz.BizChannelStatisticsController;
import ai.neargo.shop.commerce.api.biz.BizInboundEventController;
import ai.neargo.shop.commerce.api.biz.BizResourceMappingController;
import ai.neargo.shop.commerce.api.biz.BizStoreOperationController;
import ai.neargo.shop.commerce.api.biz.BizSyncPolicyController;
import ai.neargo.shop.commerce.api.biz.BizSyncRunController;
import ai.neargo.shop.commerce.api.callback.ChannelAuthorizationCallbackController;
import ai.neargo.shop.commerce.job.CommerceRecoveryJob;
import ai.neargo.shop.spi.user.StoreDirectoryPort;

import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingClass;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Profile;

/** 公开入口只由带渠道核心的宿主提供。独立服务保留内部合同及专项回调。 */
@AutoConfiguration(afterName = "ai.neargo.shop.commerce.config.CommerceCoreAutoConfiguration")
@Profile("api")
@ConditionalOnClass(name = "ai.neargo.shop.commerce.config.CommerceCoreAutoConfiguration")
@ConditionalOnMissingClass("ai.neargo.shop.commerce.server.CommerceApplication")
@Import({
    BizChannelAccountController.class,
    BizChannelAvailabilityController.class,
    BizChannelAfterSaleController.class,
    BizChannelStatementController.class,
    BizChannelRedemptionController.class,
    BizChannelConnectionController.class,
    BizChannelProviderController.class,
    BizChannelAuthorizationController.class,
    BizChannelOperationController.class,
    BizStoreOperationController.class,
    BizInboundEventController.class,
    BizChannelOrderController.class,
    BizChannelFulfillmentController.class,
    BizAccountOperationController.class,
    BizChannelStatisticsController.class,
    BizCatalogScopeController.class,
    BizCatalogPreviewController.class,
    BizSyncPolicyController.class,
    BizSyncRunController.class,
    BizResourceMappingController.class,
    CommerceRecoveryJob.class,
    ChannelAuthorizationCallbackController.class
})
public class CommerceWebAutoConfiguration {
    @Bean
    CommerceRequestScope commerceRequestScope(StoreDirectoryPort stores) {
        return new CommerceRequestScope(stores);
    }
}
