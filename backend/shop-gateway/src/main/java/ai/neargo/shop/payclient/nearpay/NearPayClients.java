package ai.neargo.shop.payclient.nearpay;

import ai.neargo.shop.pay.client.PayBizInternalApi;
import ai.neargo.shop.pay.client.PayBizV2InternalApi;
import ai.neargo.shop.pay.client.PayCatalogInternalApi;
import ai.neargo.shop.pay.client.PayInternalApi;
import ai.neargo.shop.pay.client.PayOpsInternalApi;
import ai.neargo.shop.pay.client.PaySettleInternalApi;
import ai.neargo.shop.pay.client.AcquiringOrderApi;
import ai.neargo.shop.pay.client.PaymentInternalApi;
import ai.neargo.shop.payclient.PayCallerHeaders;
import ai.neargo.shop.payclient.PayEntityProfileApi;
import ai.neargo.shop.payclient.PaySourceLinkApi;
import ai.neargo.shop.payclient.PayStoreOnboardingApi;
import ai.neargo.shop.payclient.SandboxPaymentReadApi;
import ai.neargo.shop.spi.report.ReportPaymentFactsInternalApi;
import ai.neargo.shop.svc.InternalHttp;
import ai.neargo.shop.svc.InternalServiceInterceptor;
import ai.neargo.shop.svc.ServiceName;
import java.time.Duration;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

/**
 * near-pay 客户端的唯一出处（TDD-主应用对接near-pay-v2 §2.1 ①–③）。
 *
 * <p>每个 HTTP Interface 一个 bean，业务类只注入接口、不自己建客户端。地址统一由 {@link InternalHttp} 按服务名
 * {@link ServiceName#PAY} 每次调用现查（Nacos {@code shop.nacos.services.PAY}：生产 {@code near-pay}、测试
 * {@code near-pay-test}，回落 {@code shop.services.targets.PAY}）；{@code X-Internal-Token} 由 {@link InternalHttp}
 * 统一加（near-pay 内部端点会校验），调用方头由 {@link #payCallerHeaders} 挂到每个 PAY 客户端。
 */
@Configuration(proxyBeanMethods = false)
public class NearPayClients {

    private static final Logger log = LoggerFactory.getLogger(NearPayClients.class);

    /** near-pay 内部调用的读超时 */
    static final Duration READ_TIMEOUT = Duration.ofSeconds(5);
    /** 报表快照一次取得多，放宽 */
    static final Duration REPORT_READ_TIMEOUT = Duration.ofSeconds(10);

    @Bean
    public PayInternalApi payInternalApi(InternalHttp http) {
        return http.client(ServiceName.PAY, PayInternalApi.class, READ_TIMEOUT);
    }

    @Bean
    public PayBizInternalApi payBizInternalApi(InternalHttp http) {
        return http.client(ServiceName.PAY, PayBizInternalApi.class, READ_TIMEOUT);
    }

    @Bean
    public PayBizV2InternalApi payBizV2InternalApi(InternalHttp http) {
        return http.client(ServiceName.PAY, PayBizV2InternalApi.class, READ_TIMEOUT);
    }

    @Bean
    public PayCatalogInternalApi payCatalogInternalApi(InternalHttp http) {
        return http.client(ServiceName.PAY, PayCatalogInternalApi.class, READ_TIMEOUT);
    }

    @Bean
    public PayOpsInternalApi payOpsInternalApi(InternalHttp http) {
        return http.client(ServiceName.PAY, PayOpsInternalApi.class, READ_TIMEOUT);
    }

    /** 销户前查未结事实 */
    @Bean
    public PaySettleInternalApi paySettleInternalApi(InternalHttp http) {
        return http.client(ServiceName.PAY, PaySettleInternalApi.class, READ_TIMEOUT);
    }

    /** 调用方头由方法参数逐次显式给（按 MALL / FOOD 取凭据），见 {@code RemotePaymentPort} */
    @Bean
    public PaymentInternalApi paymentInternalApi(InternalHttp http) {
        return http.client(ServiceName.PAY, PaymentInternalApi.class, READ_TIMEOUT);
    }

    /** 收单库新链路的支付单（建单、发起），TDD-订单支付改走near-pay收单v2 */
    @Bean
    public AcquiringOrderApi acquiringOrderApi(InternalHttp http) {
        return http.client(ServiceName.PAY, AcquiringOrderApi.class, READ_TIMEOUT);
    }

    @Bean
    public SandboxPaymentReadApi sandboxPaymentReadApi(InternalHttp http) {
        return http.client(ServiceName.PAY, SandboxPaymentReadApi.class, READ_TIMEOUT);
    }

    @Bean
    public PaySourceLinkApi paySourceLinkApi(InternalHttp http) {
        return http.client(ServiceName.PAY, PaySourceLinkApi.class, READ_TIMEOUT);
    }

    /** 来源申请支付服务（near-pay entity-profiles），near-pay 要开 {@code near-pay.entity-profiles.enabled} */
    @Bean
    @ConditionalOnProperty(name = "shop.pay.entity-profiles.enabled", havingValue = "true")
    public PayEntityProfileApi payEntityProfileApi(InternalHttp http) {
        return http.client(ServiceName.PAY, PayEntityProfileApi.class, READ_TIMEOUT);
    }

    /** 台湾 P0 新进件：渠道目录（K1）与门店照片（K3），与主体资料同一开关 */
    @Bean
    @ConditionalOnProperty(name = "shop.pay.entity-profiles.enabled", havingValue = "true")
    public PayStoreOnboardingApi payStoreOnboardingApi(InternalHttp http) {
        return http.client(ServiceName.PAY, PayStoreOnboardingApi.class, READ_TIMEOUT);
    }

    @Bean
    public ReportPaymentFactsInternalApi reportPaymentFactsInternalApi(InternalHttp http) {
        return http.client(ServiceName.PAY, ReportPaymentFactsInternalApi.class, REPORT_READ_TIMEOUT);
    }

    /**
     * 调用方鉴权头（{@code X-Internal-Caller} / {@code X-Internal-Credential}），注册成 PAY 的按服务拦截器：
     * {@link InternalHttp} 给每一个 PAY 客户端都挂上。没配调用方码时不装，并在启动时记一条 WARN ——
     * near-pay 端点按调用方码放行，缺了只会在第一次调用时 401/403。
     */
    @Bean
    @ConditionalOnProperty(name = "shop.pay.internal-caller")
    public InternalServiceInterceptor payCallerHeaders(Environment env) {
        return new InternalServiceInterceptor(ServiceName.PAY,
                PayCallerHeaders.of(env.getProperty("shop.pay.internal-caller"), credentials(env)));
    }

    /** 启动自检：缺内部令牌或调用方码时说清楚，而不是等第一次调用失败 */
    @Bean
    Object nearPayAuthCheck(Environment env) {
        if (isBlank(env.getProperty("shop.services.internal-token"))) {
            log.warn("[near-pay] shop.services.internal-token 未配置：near-pay 内部端点会拒绝（须与 near-pay 同一把）");
        }
        if (isBlank(env.getProperty("shop.pay.internal-caller"))) {
            log.warn("[near-pay] shop.pay.internal-caller 未配置：调用不带 X-Internal-Caller，near-pay 按调用方放行的端点会拒绝");
        }
        return new Object();
    }

    /** 各调用方的凭据：{@code shop.pay.internal-caller-credentials.<调用方码>}，部署环境给，不进仓库 */
    public static Map<String, String> credentials(Environment env) {
        return Binder.get(env)
                .bind("shop.pay.internal-caller-credentials", Bindable.mapOf(String.class, String.class)).orElse(Map.of());
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }
}
