package ai.neargo.shop.printing.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Shared platform printing; the legacy PrintPort entry was removed in D4 E1. */
@Configuration(proxyBeanMethods=false)
public class PrintingConfiguration {
    @Bean PrintDataScopeRegistration printDataScopeRegistration() { return new PrintDataScopeRegistration(); }
}
