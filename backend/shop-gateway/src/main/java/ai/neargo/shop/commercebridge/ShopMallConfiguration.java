package ai.neargo.shop.commercebridge;

import ai.neargo.commerce.api.port.OfflineCollectionPort;
import ai.neargo.commerce.api.port.PrivateEvidencePort;
import ai.neargo.commerce.api.port.PaidStoreActivationPort;
import ai.neargo.shop.merchant.service.StoreOperationalReviewService;
import ai.neargo.shop.auth.*;
import ai.neargo.shop.config.MallOperatorSessions;
import ai.neargo.shop.inventory.service.CoordinatedInventoryService;
import ai.neargo.shop.media.MediaStore;
import ai.neargo.shop.media.MediaUploadService;
import ai.neargo.shop.media.SysMediaAssetMapper;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.*;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.*;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import java.time.Clock;
import java.util.*;

@Configuration(proxyBeanMethods = false)
// api serves the merchant mall routes, ops the operator routes (see commerce.mall.http.* in
// application.yml per profile). Both need the same trusted host ports.
@Profile({"api", "ops"})
@ConditionalOnProperty(
        prefix = "commerce",
        name = {"enabled", "mall.http.enabled"},
        havingValue = "true")
@EnableConfigurationProperties(ShopMallProperties.class)
class ShopMallConfiguration {
    /** Called by platstore once the order is paid, in the host's own transaction. */
    @Bean
    PaidStoreActivationPort mallPaidStoreActivation(
            StoreOperationalReviewService reviews,
            @Qualifier("platformTxManager") PlatformTransactionManager platform) {
        var tx = new TransactionTemplate(platform);
        return (store, entity, order, purchasedAt, at) -> tx.executeWithoutResult(status ->
                reviews.activatePaid(store.tenantNo(), entity, store.storeNo(), "STORE", order, purchasedAt, at));
    }

    @Bean
    @ConditionalOnMissingBean(ai.neargo.commerce.api.port.MoneyPolicyPort.class)
    ai.neargo.commerce.api.port.MoneyPolicyPort mallMoneyPolicy() {
        return (tenant, currency) -> {
            if (!"MAIN".equals(tenant)) return Optional.empty();
            return switch (currency) {
                case "TWD" -> Optional.of(new ai.neargo.commerce.api.common.MoneyPolicy("twd-whole-v1", "TWD", 2, 100, 100));
                case "CNY" -> Optional.of(ai.neargo.commerce.api.common.MoneyPolicy.legacy("CNY"));
                default -> Optional.empty();
            };
        };
    }

    @Bean
    @ConditionalOnMissingBean(ShopMallPayerBindings.class)
    ShopMallPayerBindings mallPayerBindings() {
        return ShopMallPayerBindings.UNAVAILABLE;
    }

    @Bean
    ShopMallAuthority mallAuthority(
            AccountSessionVerifier buyers,
            MallOperatorSessions operators,
            BizIdentityResolver resolver,
            ShopCommerceStoreAdapter stores,
            ShopMallPayerBindings bindings) {
        return new ShopMallAuthority(
                buyers, operators.verifier(), resolver, stores, Clock.systemUTC(), bindings);
    }

    /** Merchant plan cards only (/biz); the ops instance has no merchant foundation reads. */
    @Bean
    @Profile("api")
    @ConditionalOnProperty(prefix = "commerce.mall", name = "enabled", havingValue = "true")
    ai.neargo.commerce.api.foundation.FoundationPurchaseAvailabilityPort mallFoundationAvailability(
            ai.neargo.commerce.api.foundation.FoundationAuthorityPort foundation,
            ShopMallAuthority authority,
            MallForwarder mall) {
        return new ShopMallFoundationAvailability(foundation, authority, mall::storefront);
    }

    @Bean
    ShopMallEnvelope mallEnvelope() {
        return new ShopMallEnvelope();
    }

    @Bean
    ShopMallDeploymentRegistry mallDeployments(ShopMallProperties settings) {
        return new ShopMallDeploymentRegistry(
                settings.acceptedDeployments(), settings.requiredEnds());
    }

    @Bean
    ShopMallHardwareInventoryAdapter mallInventory(
            ObjectProvider<CoordinatedInventoryService> inventory, ShopMallProperties settings) {
        if (settings.hardwareStock() == ShopMallProperties.HardwareStock.UNTRACKED)
            return ShopMallHardwareInventoryAdapter.untracked();
        return new ShopMallHardwareInventoryAdapter(
                inventory.getIfAvailable(), settings.inventoryMappings());
    }

    /**
     * 商城收款（线上、线下、补偿）原先直接调本地支付域的平台收款 / 退款 / 资金交接服务。
     * 2026-12-03 起主应用不再内嵌支付域，near-pay 还没有这组接口。台湾 P0（2026-12-06）只开 0 元方案：
     * 0 元单由履约内部结算，不经本端口；付费线上单被就绪检查拦下；端口本身拒绝一切外部收款（见
     * {@link ZeroOnlyPlatformPaymentPort}）。线下收款离不开真实端口，配了 OFFLINE 路由仍拒绝启动，不悄悄降级。
     */
    @Bean
    @ConditionalOnProperty(prefix = "commerce.mall.payment", name = "enabled", havingValue = "true")
    ai.neargo.commerce.api.port.PlatformPaymentPort mallPayments(
            @Value("${commerce.mall.payment.mode:ZERO_ONLY}") String mode,
            @Value("${commerce.mall.payment.routes:}") String routes) {
        if (!"ZERO_ONLY".equals(mode.trim()))
            throw new IllegalStateException("commerce.mall.payment.mode=" + mode.trim()
                    + "：目前只支持 ZERO_ONLY（只开 0 元方案）。付费线上 / 线下收款要等 near-pay 平台收款接口");
        for (String route : routes.split(","))
            if (route.trim().startsWith("OFFLINE:"))
                throw new IllegalStateException("commerce.mall.payment.routes 含线下路由 " + route.trim()
                        + "：线下收款需要平台收款能力，near-pay 还没有平台收款 / 退款 / 资金交接接口。补上之前请去掉线下路由");
        org.slf4j.LoggerFactory.getLogger(ShopMallConfiguration.class).info(
                "商城收款模式 ZERO_ONLY：只受理 0 元单（INTERNAL:ZERO），付费线上单由就绪检查拦下，线下收款关闭");
        return new ZeroOnlyPlatformPaymentPort();
    }

    /**
     * 线下收款端口原先也由本地支付域提供。没有平台收款能力时线下不可用：用接口缺省实现——
     * {@code terms} 为空（方案不显示线下付款、下单前就绪检查拦下），确认到账、对账、退款打款一律拒绝。
     */
    @Bean
    @ConditionalOnMissingBean(OfflineCollectionPort.class)
    @ConditionalOnProperty(
            prefix = "commerce.mall",
            name = {"payment.enabled", "offline.enabled"},
            havingValue = "true")
    OfflineCollectionPort mallOfflineCollectionUnavailable() {
        return new OfflineCollectionPort() {};
    }

    @Bean
    @ConditionalOnProperty(
            prefix = "commerce.mall",
            name = {"payment.enabled", "offline.enabled"},
            havingValue = "true")
    PrivateEvidencePort mallOfflineEvidence(
            MediaStore media,
            MediaUploadService uploads,
            SysMediaAssetMapper assets) {
        return new ShopMallPrivateEvidenceAdapter(media, uploads, assets, Clock.systemUTC());
    }
}
