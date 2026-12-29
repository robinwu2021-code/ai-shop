package ai.neargo.shop.commerce.channel.uber;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import ai.neargo.secret.api.SecretVault;
import ai.neargo.shop.commerce.channel.CommerceChannelAutoConfiguration;
import ai.neargo.shop.commerce.channel.CommerceGatewayRegistry;
import ai.neargo.shop.commerce.channel.mock.CommerceMockAutoConfiguration;
import ai.neargo.shop.spi.commerce.ChannelAuthorizationGateway;
import ai.neargo.shop.spi.commerce.ChannelAvailabilityGateway;
import ai.neargo.shop.spi.commerce.ChannelAvailabilitySourcePort.Kind;
import ai.neargo.shop.spi.commerce.ChannelAvailabilitySourcePort.StoreMode;
import ai.neargo.shop.spi.commerce.ChannelInboundGateway;
import ai.neargo.shop.spi.commerce.ChannelProductProfilePort;
import ai.neargo.shop.spi.commerce.CommerceGateway.Capability;

import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import tools.jackson.databind.ObjectMapper;

class UberEatsWiringTest {
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(CommerceChannelAutoConfiguration.class,
                    CommerceMockAutoConfiguration.class, UberEatsAutoConfiguration.class))
            .withBean(ObjectMapper.class, () -> new ObjectMapper());

    private ApplicationContextRunner enabled() {
        return runner.withPropertyValues("shop.commerce.enabled=true").withBean(SecretVault.class, () -> mock(SecretVault.class))
                .withPropertyValues("shop.commerce.uber-eats.enabled=true",
                        "shop.commerce.uber-eats.client-id=test",
                        "shop.commerce.uber-eats.client-secret=test-only",
                        "shop.commerce.uber-eats.callback-uri=https://example.org/callback/commerce/UBER/authorization",
                        "shop.commerce.uber-eats.endpoint-no=TEST_APP",
                        "shop.commerce.callbacks.enabled=true", "shop.secret.env=SANDBOX");
    }

    @Test
    void optInOnlyAndNoFallbackOnMisconfiguration() {
        runner.run(c -> assertThat(c).doesNotHaveBean(UberEatsGateway.class));
        runner.withPropertyValues("shop.commerce.uber-eats.enabled=true")
                .run(c -> assertThat(c).doesNotHaveBean(UberEatsGateway.class));
        runner.withPropertyValues("shop.commerce.enabled=true", "shop.commerce.uber-eats.enabled=true")
                .run(c -> assertThat(c).hasFailed());
        enabled().withPropertyValues("shop.secret.env=PRODUCTION").run(c -> assertThat(c).hasFailed());
        enabled().withPropertyValues("shop.commerce.callbacks.enabled=false").run(c -> assertThat(c).hasFailed());
    }

    @Test
    void distinctChannelsShareRegistryWithSeparateRoutesAndCredentials() {
        enabled().withPropertyValues("spring.profiles.active=commerce-mock", "shop.commerce.mock.enabled=true",
                "shop.commerce.mock.token=" + "x".repeat(32), "shop.commerce.mock.base-url=http://localhost:9090")
                .run(c -> {
                    assertThat(c).hasNotFailed();
                    var registry = c.getBean(CommerceGatewayRegistry.class);
                    var uber = c.getBean(UberEatsGateway.class);
                    assertThat(registry.find("UBER_EATS_TW_SANDBOX")).contains(uber);
                    assertThat(registry.find("MOCK_PROFILE").orElseThrow()).isNotSameAs(uber);
                    assertThat(registry.find("UNCONFIGURED")).isEmpty();
                    assertThat(c.getBeansOfType(ChannelAuthorizationGateway.class)).hasSize(2);
                    assertThat(c.getBeansOfType(ChannelAvailabilityGateway.class)).hasSize(2);
                    assertThat(uber.applicationEndpoint())
                            .isEqualTo(new ChannelInboundGateway.ApplicationEndpoint("UBER", "TEST_APP"));
                    assertThat(uber.supportsStoreMode(StoreMode.ACCEPTING_ORDERS)).isTrue();
                    assertThat(uber.supportsStoreMode(StoreMode.PHYSICAL_OPEN)).isFalse();
                    assertThat(uber.supportsAvailability(Kind.STOCK)).isFalse();
                    assertThat(uber.capabilities()).doesNotContain(Capability.STATEMENT, Capability.ORDER);
                    var profile = uber.registration().definition();
                    assertThat(profile.mock()).isFalse();
                    assertThat(uber.verifyDefinition(profile).status()).isEqualTo(ChannelProductProfilePort.Status.VERIFIED);
                    assertThat(uber.verifyDefinition(null).status()).isEqualTo(ChannelProductProfilePort.Status.UNSUPPORTED);
                });
    }

    @Test
    void orderRequiresTrustedEvidenceAndProfileIsEnvironmentBound() {
        enabled().withBean(UberOrderPaymentEvidence.class, () -> (query, hash) -> null)
                .run(c -> {
                    var gateway = c.getBean(UberEatsGateway.class);
                    assertThat(gateway.capabilities()).contains(Capability.ORDER);
                    assertThat(gateway.supportsAutomaticAcceptance()).isFalse();
                    assertThat(gateway.registration().definition().identityNamespace()).isEqualTo("UBER:TW:SANDBOX");
                });
    }
}
