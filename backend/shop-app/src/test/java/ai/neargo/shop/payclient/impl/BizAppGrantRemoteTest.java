package ai.neargo.shop.payclient.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.pay.client.PayBizInternalApi;
import ai.neargo.shop.pay.client.PayBizV2InternalApi;
import ai.neargo.shop.pay.client.PayBizV2InternalApi.GrantCommand;
import ai.neargo.shop.pay.client.PayBizV2InternalApi.Granted;
import ai.neargo.shop.pay.client.PayBizV2InternalApi.V2Response;
import ai.neargo.shop.spi.platform.AuditLogPort;
import ai.neargo.svc.client.ServiceCallException;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

/**
 * B 端门店应用授权改走 near-pay v2（TDD-主应用对接near-pay-v2 §1.2、S3）：授权走内部口
 * {@code POST /internal/pay/v2/biz/stores/{storeNo}/app-grants/{appNo}}，查询与撤销在 near-pay 补内部口（D4）前报不可用，
 * 不再打 v1 那三条固定 409 的口。
 */
class BizAppGrantRemoteTest {

    private final PayBizInternalApi v1 = mock(PayBizInternalApi.class);
    private final PayBizV2InternalApi v2 = mock(PayBizV2InternalApi.class);
    private final AuditLogPort audit = mock(AuditLogPort.class);
    private final RemoteBizPaymentAppService remote = new RemoteBizPaymentAppService(v1, v2, audit);

    @BeforeEach
    void loginAsMerchant() {
        LoginUser m = LoginUser.merchant("MCH-A", "店主甲");
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(m, null, List.of()));
    }

    @AfterEach
    void logout() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void grantGoesToTheV2InternalPortByAppNoAsFirstGrant() {
        when(v2.grantApp(eq("S1"), eq("APP-9"), any())).thenReturn(new V2Response<>(0, "ok",
                new Granted("APP-9", "S1", "M1", List.of("COLLECT", "READ"), "ACTIVE", 1L), "rq"));

        var view = remote.grant("S1", "APP-9", Set.of("COLLECT", "READ"));

        var cmd = ArgumentCaptor.forClass(GrantCommand.class);
        verify(v2).grantApp(eq("S1"), eq("APP-9"), cmd.capture());
        assertThat(cmd.getValue().operatorNo()).isEqualTo("MCH-A");
        assertThat(cmd.getValue().actions()).containsExactlyInAnyOrder("COLLECT", "READ");
        assertThat(cmd.getValue().expectedVersion()).isZero();
        assertThat(cmd.getValue().requestNo()).isNotBlank();
        assertThat(view.appNo()).isEqualTo("APP-9");
        assertThat(view.actions()).containsExactly("COLLECT", "READ");
        assertThat(view.status()).isEqualTo("ACTIVE");
        verify(audit).record("BIZ_PAY_APP_GRANT", "S1/APP-9", String.valueOf(Set.of("COLLECT", "READ")), true);
        verifyNoInteractions(v1);
    }

    @Test
    void nearPayRejectionInTheEnvelopeIsNotSwallowed() {
        when(v2.grantApp(any(), any(), any())).thenReturn(new V2Response<>(40901, "版本冲突", null, "rq"));
        assertThatThrownBy(() -> remote.grant("S1", "APP-9", Set.of("READ")))
                .isInstanceOf(ServiceCallException.class).hasMessageContaining("40901").hasMessageContaining("版本冲突");
    }

    @Test
    void queryAndRevokeAreUnavailableUntilNearPayAddsInternalPorts() {
        assertThatThrownBy(() -> remote.grants("S1")).isInstanceOfSatisfying(BizException.class,
                e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.PAY_STANDALONE_UNAVAILABLE));
        assertThatThrownBy(() -> remote.revokeGrant("S1", 7L)).isInstanceOfSatisfying(BizException.class,
                e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.PAY_STANDALONE_UNAVAILABLE));
        verifyNoInteractions(v1, v2);
    }
}
