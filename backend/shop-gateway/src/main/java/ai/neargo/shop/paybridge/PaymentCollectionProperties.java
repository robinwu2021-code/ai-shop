package ai.neargo.shop.paybridge;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import lombok.Getter;
import lombok.Setter;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

@Getter
@Setter
@Validated
@ConfigurationProperties("shop.payment-collections")
public class PaymentCollectionProperties {
    private static final String CANONICAL_SOURCE = "(SANDBOX|PRODUCTION):[A-Za-z0-9_-]{1,64}:[1-9][0-9]{0,18}";

    private boolean enabled;

    /** Legacy single environment; {@link #secret} is its key. Superseded by {@link #environments}. */
    @Pattern(regexp = "SANDBOX|PRODUCTION")
    private String environment = "SANDBOX";

    /** Legacy key of {@link #environment}. */
    @Size(min = 32)
    private String secret;

    /** Payment environments this deployment accepts; empty means just {@link #environment}. */
    private Set<String> environments = new LinkedHashSet<>();

    /** Per-environment signing keys, so a SANDBOX key can never sign a PRODUCTION result. */
    private Map<String, String> secrets = new LinkedHashMap<>();

    @NotBlank
    @Size(min = 32)
    private String cursorSecret;

    /** Allowlisted environment:tenantNo:payAppId combinations for canonical checkout IDs. */
    private Set<@Pattern(regexp = CANONICAL_SOURCE) String> canonicalCheckoutSources = new LinkedHashSet<>();

    /** Separately allowlisted environment:tenantNo:payAppId combinations for dynamic payment links. */
    private Set<@Pattern(regexp = CANONICAL_SOURCE) String> canonicalBizCollectSources = new LinkedHashSet<>();

    /** Explicit tenant:appId:store grants for the approved test-only H5 publisher. */
    private Set<@Pattern(regexp = "[A-Za-z0-9_-]{1,64}:[1-9][0-9]{0,18}:[A-Za-z0-9_-]{1,64}") String>
            sandboxH5Sources = new LinkedHashSet<>();

    @Min(100)
    private long pollMs = 1000;

    @Min(1000)
    private long heartbeatMs = 15000;

    @Min(1000)
    private long retentionMs = 604800000;

    @Min(2)
    @Max(1024)
    private int sendQueueCapacity = 64;

    @Min(100)
    private long writeTimeoutMs = 5000;

    /** 经 RabbitMQ 接收同一份结果（连接见 {@code shop.inbound.rabbitmq.*}）。 */
    private Mq mq = new Mq();

    @Getter
    @Setter
    public static class Mq {
        private boolean enabled;
        @NotBlank private String exchange = "nearpay.results";
        @NotBlank private String queue = "shop.payment-results";
        /**
         * 收单 v2 下另有门店刷卡的关单 / 退款事件（TDD-门店销售单指定终端收款 S-8）：near-pay 以 mandatory 发送，漏订会被退回、反复重推。
         * 部署覆盖时只写了 {@code MALL.*} 的一部分也不怕：{@link ai.neargo.shop.paybridge.PaymentResultMqConsumer} 在 v2 下补齐。
         */
        private java.util.List<@NotBlank String> routingKeys = new java.util.ArrayList<>(java.util.List.of(
                "MALL.PAYMENT_SUCCEEDED", "MALL.PAYMENT_CLOSED", "MALL.REFUND_SUCCEEDED",
                "MALL.PAYMENT_EXCEPTION", "MALL.PAYMENT_EXCEPTION_CLOSED",
                "STORE_ORDER.PAYMENT_SUCCEEDED", "STORE_ORDER.PAYMENT_CLOSED", "STORE_ORDER.REFUND_SUCCEEDED",
                "STORE_ORDER.PAYMENT_EXCEPTION", "STORE_ORDER.PAYMENT_EXCEPTION_CLOSED",
                "MERCHANT_COLLECTION.PAYMENT_SUCCEEDED"));
        @Min(1) private int deliveryLimit = 5;
    }

    /** 收款播报文案：随 {@code payment.succeeded} 帧推给 App（TDD-收款播报与站内信拆分 2026-12-05 增量）。 */
    @jakarta.validation.Valid private Speech speech = new Speech();

    @Getter
    @Setter
    public static class Speech {
        /** 按回执的市场 + 币种匹配；默认只有台湾繁体中文一项。部署配置里覆盖时整组替换。 */
        private java.util.List<@jakarta.validation.Valid SpeechEntry> entries =
                new java.util.ArrayList<>(java.util.List.of(new SpeechEntry()));
    }

    @Getter
    @Setter
    public static class SpeechEntry {
        @NotBlank private String market = "TW";
        @NotBlank private String currency = "TWD";
        @Min(0) @Max(4) private int currencyScale = 2;
        @NotBlank private String locale = "zh-TW";
        @NotBlank private String voice = "zh-TW-HsiaoChenNeural";
        @NotBlank @Pattern(regexp = ".*\\{amount}.*") private String template = "收到新台幣{amount}元。";
        @jakarta.validation.constraints.NotNull private AmountStyle amountStyle = AmountStyle.ZH_HANT_WORDS;
    }

    /** ZH_HANT_WORDS：繁体中文数字（120 → 一百二十，12.5 → 十二點五，大数用「萬」「億」）。 */
    public enum AmountStyle { ZH_HANT_WORDS }

    public Set<String> acceptedEnvironments() {
        return environments == null || environments.isEmpty() ? Set.of(environment) : Set.copyOf(environments);
    }

    /** The signing key of one accepted environment, or null when the environment is not accepted. */
    public String secretFor(String env) {
        if (env == null || !acceptedEnvironments().contains(env)) return null;
        String key = secrets == null ? null : secrets.get(env);
        return key != null ? key : env.equals(environment) ? secret : null;
    }

    @AssertTrue(message = "every accepted payment environment needs a signing key of at least 32 characters")
    public boolean isKeyedPerEnvironment() {
        if (!enabled) return true;
        for (String env : acceptedEnvironments()) {
            String key = secretFor(env);
            if (!"SANDBOX".equals(env) && !"PRODUCTION".equals(env) || key == null || key.length() < 32) return false;
        }
        return true;
    }
}
