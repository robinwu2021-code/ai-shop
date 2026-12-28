package ai.neargo.shop.beauty.config;

import ai.neargo.shop.beauty.port.BeautyStoreRelinkFactsPortImpl;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.context.annotation.Import;
import tools.jackson.databind.ObjectMapper;

/** Business wiring follows primary schema and the platform JSON codec; private-schema probes remain independent. */
@AutoConfiguration(after = BeautyPersistenceAutoConfiguration.class,
        afterName = "org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration")
@ConditionalOnBean(ObjectMapper.class)
@Import({
    BeautyStoreRelinkFactsPortImpl.class,
    BeautyWriteGuardConfiguration.class,
    BeautyPolicyConfiguration.class,
    BeautyDefinitionConfiguration.class,
    BeautyCatalogConfiguration.class,
    BeautyAppointmentConfiguration.class
})
public class BeautyAutoConfiguration {
}
