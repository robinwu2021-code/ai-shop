package ai.neargo.shop.payclient.port;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ai.neargo.shop.pay.client.AcquiringOrderApi;
import ai.neargo.shop.pay.client.PaymentInternalApi;
import ai.neargo.shop.pay.client.PortResult;
import ai.neargo.shop.pay.client.port.RemotePaymentPort;
import ai.neargo.shop.payclient.PayCallerHeaders;
import ai.neargo.shop.payclient.nearpay.NearPayClients;
import ai.neargo.shop.spi.pay.PaymentPort;
import ai.neargo.shop.spi.pay.PaymentPort.InternalRefundCmd;
import ai.neargo.shop.spi.pay.PaymentPort.RefundHandle;
import ai.neargo.shop.svc.ServiceName;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.context.properties.source.ConfigurationPropertySources;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;
import org.springframework.test.util.ReflectionTestUtils;

/** 凭据表只有一种取法：收款取得到，退款就取得到（{@link RemotePaymentPort} 曾只认大写键，收得进退不出）。 */
@ExtendWith(OutputCaptureExtension.class)
class InternalCallerCredentialsTest {
    private static final String KEY = "shop.pay.internal-caller-credentials.";
    private static final String ENV_KEY = "SHOP_PAY_INTERNAL_CALLER_CREDENTIALS_";

    private final PaymentInternalApi api = mock(PaymentInternalApi.class);

    @ParameterizedTest
    @ValueSource(strings = {"MALL", "mall", "Mall"})
    @DisplayName("★★★ 键写成大写小写都退得了款，带的是同一把凭据")
    void refundFindsTheCredentialWhateverTheCase(String key) {
        assertRefundUses("cred-mall", Map.of(key, "cred-mall"));
    }

    @Test
    @DisplayName("★★ 没配凭据：不发请求，点名缺哪个调用方")
    void refundWithoutCredentialSendsNothing() {
        var none = Map.of("FOOD", "cred-food", "MALL", " ");
        assertThatThrownBy(() -> refund(none)).hasMessage("PAY_INTERNAL_CALLER_NOT_CONFIGURED: MALL");
        verifyNoInteractions(api);
    }

    @Test
    @DisplayName("★★ 大小写两把都有：收款、退款、调用方头都取写法一致的那把，不看 Map 的次序")
    void theExactKeyWinsEverywhere() {
        for (var keys : List.of(List.of("mall", "MALL"), List.of("MALL", "mall"))) {
            var both = new LinkedHashMap<String, String>();
            keys.forEach(k -> both.put(k, "MALL".equals(k) ? "right" : "wrong"));
            assertThat(AcquiringCallers.credential(both, "MALL")).isEqualTo("right");
            assertThat(PayCallerHeaders.of("MALL", both)).extracting("credential").isEqualTo("right");
        }
        assertRefundUses("right", Map.of("mall", "wrong", "MALL", "right"));
    }

    @ParameterizedTest
    @ValueSource(strings = {ENV_KEY + "MALL", "SHOP_PAY_INTERNALCALLERCREDENTIALS_MALL"})
    @DisplayName("★★★ 凭据只写在环境变量里：也退得了款（2026-12-11 .81 上绑不进凭据表）")
    void environmentVariableIsEnough(String name) {
        assertRefundUses("cred-env", NearPayClients.credentials(env(Map.of(), Map.of(name, "cred-env"))));
    }

    @Test
    @DisplayName("★★ 环境变量给通用调用方 AI_SHOP_UME：调用方头也取得到")
    void environmentVariableFeedsTheGeneralCaller() {
        var env = env(Map.of("shop.pay.internal-caller", "AI_SHOP_UME"), Map.of(ENV_KEY + "AI_SHOP_UME", "cred-ume"));
        assertThat(new NearPayClients().payCallerHeaders(env).interceptor())
                .extracting("credential").isEqualTo("cred-ume");
    }

    @Test
    @DisplayName("★★ 配置文件和环境变量都有：和以前一样用环境变量那把（.81 两处都有值，换包不能换凭据）")
    void theEnvironmentVariableStillWins() {
        var env = env(Map.of(KEY + "MALL", "cred-file"), Map.of(ENV_KEY + "MALL", "cred-env"));
        assertRefundUses("cred-env", NearPayClients.credentials(env));
    }

    @Test
    @DisplayName("★★ 启动时就说缺商城凭据，不等第一笔收款或退款；配了就不说，也不打印凭据")
    void startupWarnsWhenTheMallCredentialIsMissing(CapturedOutput output) {
        check(env(Map.of(KEY + "mall", "cred-secret"), Map.of()));
        assertThat(output).doesNotContain(KEY + "MALL").doesNotContain("cred-secret");
        check(env(Map.of(), Map.of()));
        assertThat(output).contains(KEY + "MALL").doesNotContain(KEY + "FOOD");
    }

    @Test
    @DisplayName("★★ 餐饮单还用自己的调用方码时，缺它的凭据也在启动时说；开了统一业务类型就不用")
    void startupWarnsAboutTheFoodCredentialOnlyWhenItIsUsed(CapturedOutput output) {
        String unified = "shop.order.online-pay.unified";
        check(env(Map.of("shop.food.enabled", "true", unified, "true", KEY + "MALL", "cred-mall"), Map.of()));
        assertThat(output).doesNotContain(KEY + "FOOD");
        check(env(Map.of("shop.food.enabled", "true", KEY + "MALL", "cred-mall"), Map.of()));
        assertThat(output).contains(KEY + "FOOD").doesNotContain(KEY + "MALL");
    }

    private static void check(StandardEnvironment env) {
        ReflectionTestUtils.invokeMethod(new NearPayClients(), "nearPayAuthCheck", env);
    }

    private void assertRefundUses(String credential, Map<String, String> credentials) {
        when(api.requestRefund(any(), any(), any(), any()))
                .thenReturn(PortResult.ok(new RefundHandle("PR1", "SUCCEEDED", null)));
        assertThat(refund(credentials).payRefundNo()).isEqualTo("PR1");
        verify(api).requestRefund(eq("MALL"), eq(credential), any(), any());
        assertThat(AcquiringCallers.credential(credentials, "MALL")).as("收款取到的是同一把").isEqualTo(credential);
    }

    /** 与线上同一套接法：收单 v2 的支付单端口，退款交给 RemotePaymentPort */
    private RefundHandle refund(Map<String, String> credentials) {
        var port = new AcquiringPayOrderPort(mock(AcquiringOrderApi.class),
                new RemotePaymentPort(api, credentials, ServiceName.PAY), credentials);
        return port.requestRefund(
                new InternalRefundCmd(PaymentPort.MALL_ORDER, "PO1", "RX1", "RX1", 500, "test", "OP1"));
    }

    /** 和应用启动后的环境一样：环境变量源加配置文件，并接上 Boot 的宽松绑定 */
    private static StandardEnvironment env(Map<String, Object> file, Map<String, Object> variables) {
        var env = new StandardEnvironment();
        var sources = env.getPropertySources();
        sources.remove(StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME);
        String name = StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME;
        sources.replace(name, new SystemEnvironmentPropertySource(name, variables));
        sources.addLast(new MapPropertySource("file", file));
        ConfigurationPropertySources.attach(env);
        return env;
    }
}
