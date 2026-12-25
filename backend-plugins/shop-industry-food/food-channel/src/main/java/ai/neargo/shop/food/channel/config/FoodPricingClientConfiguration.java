package ai.neargo.shop.food.channel.config;

import ai.neargo.shop.food.channel.port.CoreIndustryChannelOrderPortImpl;
import ai.neargo.shop.food.channel.port.CoreIndustryCheckoutPortImpl;
import ai.neargo.shop.food.channel.port.CoreIndustryFulfillmentPortImpl;
import ai.neargo.shop.food.channel.port.CoreIndustryOrderAmendmentPortImpl;
import ai.neargo.shop.food.channel.port.CoreIndustryOrderPortImpl;
import ai.neargo.shop.food.channel.port.CoreIndustryOrderRefundPortImpl;
import ai.neargo.shop.food.channel.port.CoreIndustryStoreOrderPortImpl;
import ai.neargo.shop.food.channel.port.CoreIndustryTableFeePortImpl;
import ai.neargo.shop.food.channel.port.CoreStoreMoneyPortImpl;
import ai.neargo.shop.food.channel.port.CorePricingCheckoutPortImpl;
import ai.neargo.shop.spi.trade.IndustryChannelOrderInternalApi;
import ai.neargo.shop.spi.trade.IndustryChannelOrderPort;
import ai.neargo.shop.spi.trade.IndustryCheckoutInternalApi;
import ai.neargo.shop.spi.trade.IndustryCheckoutPort;
import ai.neargo.shop.spi.trade.IndustryFulfillmentInternalApi;
import ai.neargo.shop.spi.trade.IndustryFulfillmentPort;
import ai.neargo.shop.spi.trade.IndustryOrderAmendmentInternalApi;
import ai.neargo.shop.spi.trade.IndustryOrderAmendmentPort;
import ai.neargo.shop.spi.trade.IndustryOrderInternalApi;
import ai.neargo.shop.spi.trade.IndustryOrderPort;
import ai.neargo.shop.spi.trade.IndustryOrderRefundInternalApi;
import ai.neargo.shop.spi.trade.IndustryOrderRefundPort;
import ai.neargo.shop.spi.trade.IndustryStoreOrderInternalApi;
import ai.neargo.shop.spi.trade.IndustryStoreOrderPort;
import ai.neargo.shop.spi.trade.IndustryTableFeeInternalApi;
import ai.neargo.shop.spi.trade.IndustryTableFeePort;
import ai.neargo.shop.spi.trade.StoreMoneyInternalApi;
import ai.neargo.shop.spi.trade.StoreMoneyPort;
import ai.neargo.shop.spi.trade.PricingCheckoutInternalApi;
import ai.neargo.shop.spi.trade.PricingCheckoutPort;
import ai.neargo.shop.svc.InternalHttp;
import ai.neargo.shop.svc.ServiceName;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Lazy;

import java.time.Duration;

/** Explicit food-server import; embedded deployments retain the local core port. */
@Configuration(proxyBeanMethods = false)
public class FoodPricingClientConfiguration {
    @Bean
    @Lazy
    @ConditionalOnMissingBean(IndustryChannelOrderInternalApi.class)
    IndustryChannelOrderInternalApi industryChannelOrderInternalApi(InternalHttp http) {
        return http.client(
                ServiceName.PLATFORM, IndustryChannelOrderInternalApi.class, Duration.ofSeconds(5));
    }

    @Bean
    @ConditionalOnMissingBean(IndustryChannelOrderPort.class)
    IndustryChannelOrderPort coreIndustryChannelOrderPort(
            ObjectProvider<IndustryChannelOrderInternalApi> api) {
        return new CoreIndustryChannelOrderPortImpl(api::getObject);
    }

    @Bean
    @Lazy
    IndustryOrderAmendmentInternalApi industryOrderAmendmentInternalApi(InternalHttp http) {
        return http.client(
                ServiceName.PLATFORM,
                IndustryOrderAmendmentInternalApi.class,
                Duration.ofSeconds(5));
    }

    @Bean
    @ConditionalOnMissingBean(IndustryOrderAmendmentPort.class)
    IndustryOrderAmendmentPort coreIndustryOrderAmendmentPort(
            ObjectProvider<IndustryOrderAmendmentInternalApi> api) {
        return new CoreIndustryOrderAmendmentPortImpl(api::getObject);
    }

    @Bean
    @Lazy
    IndustryFulfillmentInternalApi industryFulfillmentInternalApi(InternalHttp http) {
        return http.client(
                ServiceName.PLATFORM, IndustryFulfillmentInternalApi.class, Duration.ofSeconds(5));
    }

    @Bean
    @ConditionalOnMissingBean(IndustryFulfillmentPort.class)
    IndustryFulfillmentPort coreIndustryFulfillmentPort(
            ObjectProvider<IndustryFulfillmentInternalApi> api) {
        return new CoreIndustryFulfillmentPortImpl(api::getObject);
    }

    @Bean
    @Lazy
    IndustryCheckoutInternalApi industryCheckoutInternalApi(InternalHttp http) {
        return http.client(
                ServiceName.PLATFORM, IndustryCheckoutInternalApi.class, Duration.ofSeconds(5));
    }

    @Bean
    @ConditionalOnMissingBean(IndustryCheckoutPort.class)
    IndustryCheckoutPort coreIndustryCheckoutPort(ObjectProvider<IndustryCheckoutInternalApi> api) {
        return new CoreIndustryCheckoutPortImpl(api::getObject);
    }

    /** 订单改造 V2：后付结帐建门店订单 */
    @Bean
    @Lazy
    IndustryStoreOrderInternalApi industryStoreOrderInternalApi(InternalHttp http) {
        return http.client(
                ServiceName.PLATFORM, IndustryStoreOrderInternalApi.class, Duration.ofSeconds(5));
    }

    @Bean
    @ConditionalOnMissingBean(IndustryStoreOrderPort.class)
    IndustryStoreOrderPort coreIndustryStoreOrderPort(ObjectProvider<IndustryStoreOrderInternalApi> api) {
        return new CoreIndustryStoreOrderPortImpl(api::getObject);
    }

    /** 整桌附加费 */
    @Bean
    @Lazy
    IndustryTableFeeInternalApi industryTableFeeInternalApi(InternalHttp http) {
        return http.client(ServiceName.PLATFORM, IndustryTableFeeInternalApi.class, Duration.ofSeconds(5));
    }

    @Bean
    @ConditionalOnMissingBean(IndustryTableFeePort.class)
    IndustryTableFeePort coreIndustryTableFeePort(ObjectProvider<IndustryTableFeeInternalApi> api) {
        return new CoreIndustryTableFeePortImpl(api::getObject);
    }

    /** 日结的收银另收 */
    @Bean
    @Lazy
    StoreMoneyInternalApi storeMoneyInternalApi(InternalHttp http) {
        return http.client(ServiceName.PLATFORM, StoreMoneyInternalApi.class, Duration.ofSeconds(5));
    }

    @Bean
    @ConditionalOnMissingBean(StoreMoneyPort.class)
    StoreMoneyPort coreStoreMoneyPort(ObjectProvider<StoreMoneyInternalApi> api) {
        return new CoreStoreMoneyPortImpl(api::getObject);
    }

    /** 付款后退菜的退款与库存放回 */
    @Bean
    @Lazy
    IndustryOrderRefundInternalApi industryOrderRefundInternalApi(InternalHttp http) {
        return http.client(
                ServiceName.PLATFORM, IndustryOrderRefundInternalApi.class, Duration.ofSeconds(15));
    }

    @Bean
    @ConditionalOnMissingBean(IndustryOrderRefundPort.class)
    IndustryOrderRefundPort coreIndustryOrderRefundPort(ObjectProvider<IndustryOrderRefundInternalApi> api) {
        return new CoreIndustryOrderRefundPortImpl(api::getObject);
    }

    @Bean
    @Lazy
    IndustryOrderInternalApi industryOrderInternalApi(InternalHttp http) {
        return http.client(
                ServiceName.PLATFORM, IndustryOrderInternalApi.class, Duration.ofSeconds(5));
    }

    @Bean
    @ConditionalOnMissingBean(IndustryOrderPort.class)
    IndustryOrderPort coreIndustryOrderPort(ObjectProvider<IndustryOrderInternalApi> api) {
        return new CoreIndustryOrderPortImpl(api::getObject);
    }

    @Bean
    @Lazy
    PricingCheckoutInternalApi pricingCheckoutInternalApi(InternalHttp http) {
        return http.client(
                ServiceName.PLATFORM, PricingCheckoutInternalApi.class, Duration.ofSeconds(5));
    }

    @Bean
    @ConditionalOnMissingBean(PricingCheckoutPort.class)
    PricingCheckoutPort corePricingCheckoutPort(ObjectProvider<PricingCheckoutInternalApi> api) {
        return new CorePricingCheckoutPortImpl(api::getObject);
    }
}
