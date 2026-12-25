package ai.neargo.shop.paybridge;

import ai.neargo.shop.auth.BizIdentityResolver;
import ai.neargo.shop.auth.TokenStore;
import ai.neargo.shop.event.OutboxEventBus;
import ai.neargo.shop.event.broker.InboundQueues;
import ai.neargo.shop.event.outbox.runtime.OutboxProperties;
import ai.neargo.shop.message.MessageService;
import ai.neargo.shop.message.notify.MerchantNotifyPrefs;
import ai.neargo.shop.message.notify.PushSender;
import ai.neargo.shop.paybridge.impl.PaymentCollectionServiceImpl;
import ai.neargo.shop.spi.pay.MarketPort;
import ai.neargo.shop.spi.user.PaymentCollectionFactsPort;
import ai.neargo.shop.trade.service.StoreOrderSettlementService;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.PlatformTransactionManager;

import tools.jackson.databind.ObjectMapper;

import java.time.Clock;

import javax.sql.DataSource;

import jakarta.validation.Validator;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "shop.payment-collections.enabled", havingValue = "true")
@EnableConfigurationProperties(PaymentCollectionProperties.class)
/** Sandbox collection delivery requires the platform's recoverable unified worker. */
public class PaymentCollectionConfiguration {
    public PaymentCollectionConfiguration(OutboxProperties outbox) {
        if (!outbox.unified("PLATFORM")) {
            throw new IllegalStateException(
                    "Payment collections require shop.outbox.sources.platform.mode=unified");
        }
    }

    @Bean
    PaymentCollectionSecurity paymentCollectionSecurity(PaymentCollectionProperties p) {
        return new PaymentCollectionSecurity(p, Clock.systemUTC());
    }

    @Bean
    PaymentCollectionService paymentCollectionService(
            DataSource ds, PlatformTransactionManager tx, OutboxEventBus events,
            PaymentCollectionProperties properties, StoreOrderSettlementService settlements,
            PaymentCollectionFactsPort facts) {
        return new PaymentCollectionServiceImpl(ds, tx, events, properties, settlements, facts);
    }

    @Bean
    ai.neargo.shop.trade.service.StoreCollectionReceipts storeCollectionReceipts(
            DataSource ds, PlatformTransactionManager tx, OutboxEventBus events, PaymentCollectionFactsPort facts,
            ObjectMapper json, PaymentCollectionProperties properties) {
        return new ai.neargo.shop.paybridge.impl.StoreCollectionReceiptsImpl(ds, tx, events, facts, json, properties);
    }

    @Bean
    PaymentResultIntake paymentResultIntake(
            PaymentCollectionService service, ObjectMapper json, Validator validator) {
        return new PaymentResultIntake(service, json, validator);
    }

    /** MQ 入口：{@code shop.payment-collections.mq.enabled=true} 时必须有 {@link InboundQueues}（{@code shop.inbound.rabbitmq.enabled=true}）。 */
    @Bean
    @ConditionalOnProperty(name = "shop.payment-collections.mq.enabled", havingValue = "true")
    PaymentResultMqConsumer paymentResultMqConsumer(
            ObjectProvider<InboundQueues> queues, PaymentCollectionProperties properties,
            PaymentCollectionSecurity security, PaymentResultIntake intake,
            ObjectProvider<OrderPaymentResultService> orders) {
        var inbound = queues.getIfAvailable();
        if (inbound == null) {
            throw new IllegalStateException(
                    "shop.payment-collections.mq.enabled=true requires shop.inbound.rabbitmq.enabled=true");
        }
        return new PaymentResultMqConsumer(inbound, properties.getMq(), security, intake, orders.getIfAvailable());
    }

    @Bean
    PaymentCollectionProjection paymentCollectionProjection(
            DataSource ds,
            PlatformTransactionManager tx,
            ObjectMapper json,
            MessageService messages,
            BizIdentityResolver identities,
            MarketPort markets,
            PaymentCollectionFactsPort facts) {
        return new PaymentCollectionProjection(
                ds, tx, json, messages, identities, markets, Clock.systemUTC(), facts);
    }

    @Bean
    PaymentCollectionPush paymentCollectionPush(
            PaymentCollectionProjection projection, MerchantNotifyPrefs prefs, PushSender push, ObjectMapper json) {
        return new PaymentCollectionPush(projection, prefs, push, json);
    }

    @Bean(destroyMethod = "close")
    PaymentCollectionStream paymentCollectionStream(
            DataSource ds,
            PaymentCollectionProperties p,
            PaymentCollectionSecurity security,
            BizIdentityResolver identities,
            TokenStore tokens,
            PaymentCollectionProjection projection) {
        return new PaymentCollectionStream(
                ds, p, security, identities, tokens, projection, Clock.systemUTC());
    }
}
