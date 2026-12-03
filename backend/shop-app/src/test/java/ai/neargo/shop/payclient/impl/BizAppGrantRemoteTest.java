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
import ai.neargo.shop.pay.client.PayBizV2InternalApi.AppGrant;
import ai.neargo.shop.pay.client.PayBizV2InternalApi.GrantCommand;
import ai.neargo.shop.pay.client.PayBizV2InternalApi.RevokeCommand;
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
 * B 端门店应用授权改走 near-pay v2 内部口（TDD-主应用对接near-pay-v2 §1.2、S3、D4）：授权、查询、按 appNo 撤销，
 * 版本取查询回的当前值；不再打 v1 那三条固定 409 的口。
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

    private static AppGrant row(String appNo, String status, long version) {
        return new AppGrant(appNo, appNo + "名", "S1", "M1", List.of("READ"), List.of("READ"), status,
                "MCH-A", 1_700_000_000_000L, null, null, version);
    }

    private void storeHas(AppGrant... rows) {
        when(v2.appGrants("S1", "MCH-A")).thenReturn(new V2Response<>(0, "ok", List.of(rows), "rq"));
    }

    @Test
    void firstGrantGoesToTheV2InternalPortWithVersionZero() {
        storeHas();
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
    void regrantCarriesTheCurrentVersion() {
        storeHas(row("APP-9", "ACTIVE", 4L));
        when(v2.grantApp(eq("S1"), eq("APP-9"), any())).thenReturn(new V2Response<>(0, "ok",
                new Granted("APP-9", "S1", "M1", List.of("READ"), "ACTIVE", 5L), "rq"));
        remote.grant("S1", "APP-9", Set.of("READ"));
        var cmd = ArgumentCaptor.forClass(GrantCommand.class);
        verify(v2).grantApp(eq("S1"), eq("APP-9"), cmd.capture());
        assertThat(cmd.getValue().expectedVersion()).isEqualTo(4L);
    }

    @Test
    void queryListsAllGrantsIncludingRevoked() {
        storeHas(row("APP-1", "ACTIVE", 1L), row("APP-2", "REVOKED", 3L));
        assertThat(remote.grants("S1")).extracting(g -> g.appNo() + ":" + g.status() + ":" + g.appName())
                .containsExactly("APP-1:ACTIVE:APP-1名", "APP-2:REVOKED:APP-2名");
        verifyNoInteractions(v1);
    }

    @Test
    void revokeIsByAppNoWithTheCurrentVersion() {
        storeHas(row("APP-1", "ACTIVE", 7L));
        when(v2.revokeApp(eq("S1"), eq("APP-1"), any())).thenReturn(new V2Response<>(0, "ok", row("APP-1", "REVOKED", 8L), "rq"));
        remote.revokeGrant("S1", "APP-1");
        var cmd = ArgumentCaptor.forClass(RevokeCommand.class);
        verify(v2).revokeApp(eq("S1"), eq("APP-1"), cmd.capture());
        assertThat(cmd.getValue().operatorNo()).isEqualTo("MCH-A");
        assertThat(cmd.getValue().expectedVersion()).isEqualTo(7L);
        assertThat(cmd.getValue().requestNo()).isNotBlank();
        verify(audit).record("BIZ_PAY_APP_GRANT_REVOKE", "S1/APP-1", "撤销授权", true);
    }

    @Test
    void revokingAnAppThisStoreNeverGrantedIsNotFound() {
        storeHas();
        assertThatThrownBy(() -> remote.revokeGrant("S1", "APP-X")).isInstanceOfSatisfying(BizException.class,
                e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.NOT_FOUND));
    }

    @Test
    void nearPayRejectionInTheEnvelopeIsNotSwallowed() {
        when(v2.appGrants("S1", "MCH-A")).thenReturn(new V2Response<>(70082, "无权", null, "rq"));
        assertThatThrownBy(() -> remote.grants("S1"))
                .isInstanceOf(ServiceCallException.class).hasMessageContaining("70082").hasMessageContaining("无权");
    }
}
