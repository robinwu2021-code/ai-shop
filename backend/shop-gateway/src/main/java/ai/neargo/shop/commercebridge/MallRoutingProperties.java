package ai.neargo.shop.commercebridge;

import ai.neargo.commerce.api.port.MallStoreWriter.Provider;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.Map;

@ConfigurationProperties("shop.commerce.mall")
public record MallRoutingProperties(Provider provider, Map<String, Provider> storeProviders) {
    public MallRoutingProperties {
        provider = provider == null ? Provider.EMBEDDED : provider;
        storeProviders = storeProviders == null ? Map.of() : Map.copyOf(storeProviders);
    }

    public Provider initial(String storeNo) {
        return storeProviders.getOrDefault(storeNo, provider);
    }
}
