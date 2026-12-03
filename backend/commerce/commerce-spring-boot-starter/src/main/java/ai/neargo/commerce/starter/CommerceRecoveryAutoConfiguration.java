package ai.neargo.commerce.starter;

import ai.neargo.commerce.api.fulfillment.*;
import ai.neargo.commerce.api.mall.RefundFacade;
import ai.neargo.commerce.core.fulfillment.*;
import ai.neargo.commerce.core.spi.CommerceUnitOfWork;
import ai.neargo.commerce.persistence.JdbcRecoveryRepository;
import ai.neargo.commerce.persistence.JdbcEndActivation;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.*;
import org.springframework.context.annotation.Bean;

import javax.sql.DataSource;
import ai.neargo.commerce.api.port.MallStoreWriter.Provider;
import ai.neargo.commerce.persistence.JdbcMallStoreWriter;
import org.springframework.beans.factory.annotation.Value;

@AutoConfiguration(
        after = {CommerceFulfillmentAutoConfiguration.class, CommerceRefundAutoConfiguration.class})
@ConditionalOnProperty(
        prefix = "commerce",
        name = {"enabled", "mall.enabled", "mall.payment.enabled"},
        havingValue = "true")
public class CommerceRecoveryAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean(MallRecoveryFacade.class)
    MallRecoveryFacade commerceMallRecovery(
            DataSource ds, ObjectProvider<CommerceMallDatabaseAutoConfiguration.MallStorage> storage,
            CommerceUnitOfWork uow, JdbcMallStoreWriter writers,
            @Value("${commerce.mall.executor:EMBEDDED}") Provider executor,
            PaymentFacade payments,
            ObjectProvider<RefundFacade> refunds, ObjectProvider<JdbcEndActivation> activations) {
        var activation = activations.getIfAvailable();
        var mall = storage.getIfAvailable();
        var repository = mall == null ? new JdbcRecoveryRepository(ds) : new JdbcRecoveryRepository(mall.mall(), true, writers, executor);
        return new DefaultMallRecoveryFacade(
                repository, uow, payments, refunds.getIfAvailable(),
                activation == null ? limit -> 0 : activation::retryPendingAll);
    }
}
