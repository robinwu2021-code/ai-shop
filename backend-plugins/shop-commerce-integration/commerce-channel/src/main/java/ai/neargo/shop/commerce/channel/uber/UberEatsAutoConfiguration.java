package ai.neargo.shop.commerce.channel.uber;

import ai.neargo.secret.api.SecretVault;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.core.env.Environment;

import tools.jackson.databind.ObjectMapper;

/** 真实适配器默认关闭。应用、保险柜、回调必须处于相同环境，禁止由商户指定请求域名。 */
@AutoConfiguration(beforeName = {
    "ai.neargo.shop.commerce.config.CommerceCoreAutoConfiguration",
    "ai.neargo.shop.commerce.channel.CommerceChannelAutoConfiguration"
})
@ConditionalOnProperty(name = {"shop.commerce.enabled", "shop.commerce.uber-eats.enabled"}, havingValue = "true")
public class UberEatsAutoConfiguration {
    private static final String PREFIX = "shop.commerce.uber-eats.";

    private boolean sandbox(Environment env) {
        String mode = env.getProperty(PREFIX + "environment", "SANDBOX");
        if (!("SANDBOX".equals(mode) || "PRODUCTION".equals(mode))
                || !mode.equals(env.getProperty("shop.secret.env"))
                || !env.getProperty("shop.commerce.callbacks.enabled", Boolean.class, false)
                || "SANDBOX".equals(mode) && env.matchesProfiles("prod", "production")
                || "PRODUCTION".equals(mode) && env.matchesProfiles("commerce-mock", "test")) {
            throw new IllegalStateException("Uber environment or callback configuration mismatch");
        }
        return "SANDBOX".equals(mode);
    }

    @Bean
    UberHttp uberHttp(Environment env, ObjectMapper json) {
        return new UberHttp(env.getRequiredProperty(PREFIX + "client-id"),
                env.getRequiredProperty(PREFIX + "client-secret"), sandbox(env), json);
    }

    @Bean
    UberEatsGateway uberEatsGateway(Environment env, UberHttp api, ObjectMapper json,
            ObjectProvider<UberOrderPaymentEvidence> evidence) {
        boolean sandbox = sandbox(env);
        var webhook = new UberWebhook(env.getRequiredProperty(PREFIX + "client-secret"), sandbox, api.managerClientId());
        return new UberEatsGateway(sandbox, env.getRequiredProperty(PREFIX + "endpoint-no"),
                webhook, api, json, evidence.getIfAvailable());
    }

    @Bean
    UberAuthorization uberAuthorization(Environment env, UberHttp http, SecretVault vault, UberEatsGateway gateway) {
        var definition = gateway.registration().definition();
        String callback = env.getRequiredProperty(PREFIX + "callback-uri");
        if (!callback.endsWith("/callback/commerce/" + definition.providerCode() + "/authorization")) {
            throw new IllegalArgumentException("Incorrect Uber authorization callback");
        }
        return new UberAuthorization(definition.profileNo(), definition.providerCode(),
                definition.identityNamespace(), callback, "B_APP", http, vault);
    }
}
