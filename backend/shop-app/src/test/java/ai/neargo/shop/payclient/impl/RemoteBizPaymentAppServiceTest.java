package ai.neargo.shop.payclient.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.pay.client.PayBizInternalApi;
import ai.neargo.shop.pay.client.PayBizInternalApi.RefundReq;
import ai.neargo.shop.pay.client.PortResult;
import ai.neargo.shop.spi.platform.AuditLogPort;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

/** 独立形态的商家端支付客户端（开发计划 M5a.5）：操作人取当前登录的商家账号，门店照传，支付的业务拒绝还原成同一个错误码 */
class RemoteBizPaymentAppServiceTest {

    private final PayBizInternalApi api = mock(PayBizInternalApi.class);
    private final ai.neargo.shop.pay.client.PayBizV2InternalApi apiV2 = mock(ai.neargo.shop.pay.client.PayBizV2InternalApi.class);
    private final AuditLogPort audit = mock(AuditLogPort.class);
    private final RemoteBizPaymentAppService remote = new RemoteBizPaymentAppService(api, apiV2, audit);

    @Test
    void terminalProfileRefusesForeignStoreAndSignsOnlyMatchingSn() {
        remote.configureTerminal("https://example.test", "0123456789abcdef0123456789abcdef");
        var terminal = new PayBizInternalApi.TerminalBinding("SN-1", "T-POS-1", "PM-1", "ST-POS-1", "AE", "pocket-native-v1");
        when(api.terminalProfile(any(), any())).thenReturn(PortResult.ok(terminal));
        assertThatThrownBy(() -> remote.terminalProfile("OTHER", "SN-1")).isInstanceOf(BizException.class);
        assertThatThrownBy(() -> remote.terminalProfile("ST-POS-1", "SN-2")).isInstanceOf(BizException.class);
        var profile = remote.terminalProfile("ST-POS-1", "SN-1");
        assertThat(profile.activationProof()).isNotBlank();
        assertThat(profile.terminalNo()).isEqualTo("T-POS-1");
    }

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
    @DisplayName("★★★ 每个调用带上当前商家账号与当前门店；做成了才留痕")
    void operatorAndStoreAreCarried() {
        when(api.disableQrCode("S-1", "QR-1", "MCH-A", false)).thenReturn(PortResult.ok(null));
        when(api.refunds("S-1", "MCH-A")).thenReturn(PortResult.ok(List.of()));

        remote.disableQrCode("S-1", "QR-1", false);
        remote.refunds("S-1");

        verify(api).disableQrCode("S-1", "QR-1", "MCH-A", false);
        verify(api).refunds("S-1", "MCH-A");
        verify(audit).record("BIZ_PAY_QR_DISABLE", "S-1/QR-1", "停用收款码");
    }

    @Test
    @DisplayName("订单改造 C4：门店订单收款带 STORE_ORDER、门店订单号与收款单号；「＋收款」请求体不变")
    void storeOrderCollectionCarriesBizTypeAndOutOrderNo() throws Exception {
        var view = new ai.neargo.shop.pay.biz.PayBizFacade.CollectView("PO1", "tok", 1L, "https://x/c/tok", 10000L, "TWD",
                "S", "S");
        when(api.collect(org.mockito.ArgumentMatchers.eq("S-1"), org.mockito.ArgumentMatchers.any()))
                .thenReturn(PortResult.ok(view));

        remote.collectStoreOrder("S-1", 10000, "OS1", "QR", 15, "SOC0123456789", null);
        remote.collect("S-1", 500L, "Tea", null, null, null);

        var req = org.mockito.ArgumentCaptor.forClass(PayBizInternalApi.CollectReq.class);
        verify(api, org.mockito.Mockito.times(2)).collect(org.mockito.ArgumentMatchers.eq("S-1"), req.capture());
        assertThat(req.getAllValues().get(0)).isEqualTo(new PayBizInternalApi.CollectReq("MCH-A", 10000L, null, 15, "OS1",
                "QR", "STORE_ORDER", "SOC0123456789"));
        var json = new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(req.getAllValues().get(1));
        assertThat(json).doesNotContain("bizType").doesNotContain("outOrderNo");
    }

    @Test
    @DisplayName("订单改造 C9：「＋收款」带幂等键时收款单号由门店与键算出，同键同号")
    void plainCollectionWithRequestKeyCarriesAStableOutOrderNo() {
        var view = new ai.neargo.shop.pay.biz.PayBizFacade.CollectView("PO1", "tok", 1L, "https://x/c/tok", 500L, "TWD",
                "S", "S");
        when(api.collect(org.mockito.ArgumentMatchers.eq("S-1"), org.mockito.ArgumentMatchers.any()))
                .thenReturn(PortResult.ok(view));
        remote.collect("S-1", 500L, "Tea", null, null, "QR", "KEY-00000001");
        remote.collect("S-1", 500L, "Tea", null, null, "QR", "KEY-00000001");
        var req = org.mockito.ArgumentCaptor.forClass(PayBizInternalApi.CollectReq.class);
        verify(api, org.mockito.Mockito.times(2)).collect(org.mockito.ArgumentMatchers.eq("S-1"), req.capture());
        String out = RemoteBizPaymentAppService.collectNo("S-1", "KEY-00000001");
        assertThat(req.getAllValues()).extracting(PayBizInternalApi.CollectReq::outOrderNo).containsOnly(out);
        assertThat(req.getAllValues().get(0).bizType()).as("「＋收款」不带业务类型").isNull();
        assertThat(out).startsWith("BZK").hasSize(32)
                .isNotEqualTo(RemoteBizPaymentAppService.collectNo("S-2", "KEY-00000001"));
    }

    @Test
    @DisplayName("主体渠道账户按主体号与门店同步的来源范围转发，读取留痕（TDD-门店代码与商户渠道展示 C1）")
    void entityChannelAccountsCarryEntityAndSourceScope() {
        var accounts = new PayBizInternalApi.EntityChannelAccounts("MUME1", "PM1", List.of());
        when(api.entityChannelAccounts("MUME1", "MAIN")).thenReturn(PortResult.ok(accounts));

        assertThat(remote.entityChannelAccounts("MUME1")).isEqualTo(accounts);
        verify(audit).record("BIZ_PAY_VIEW", "MUME1", "主体渠道账户");
    }

    @Test
    @DisplayName("★★★ 支付的业务拒绝还原成同一个错误码（b-app 看到的与内嵌形态一致）；没做成的不留痕")
    void rejectionBecomesBizException() {
        when(api.requestRefund(eq("S-1"), any())).thenReturn(PortResult.rejected("PAY_FORBIDDEN", List.of()));

        assertThatThrownBy(() -> remote.requestRefund("S-1", "PYO-1", 100L, null, null))
                .isInstanceOfSatisfying(BizException.class, e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.PAY_FORBIDDEN));
        verify(api).requestRefund("S-1", new RefundReq("MCH-A", "PYO-1", 100L, null, null));
        org.mockito.Mockito.verifyNoInteractions(audit);
    }

    @Test
    @DisplayName("★★★ 门店付款方式读写带当前商家账号与当前门店；保存成功才留痕，版本冲突还原成同一个错误码（TDD-门店付款方式-App设置）")
    void storeMethodsCarryOperatorAndStore() {
        var view = new PayBizInternalApi.StoreMethods("S-1", "OVERRIDE", 3, List.of(
                new PayBizInternalApi.StoreMethodItem("LINEPAY_ONLINE", "LINE Pay 线上", "LINEPAY", "LINE Pay", "LINE_PAY", "ONLINE", false, true, true, null, true)));
        when(api.storeMethods("S-1", "MCH-A")).thenReturn(PortResult.ok(view));
        var req = new PayBizInternalApi.StoreMethodsReq("MCH-A", "R1", 3L, List.of("LINEPAY_ONLINE"));
        when(api.saveStoreMethods("S-1", req)).thenReturn(PortResult.ok(view));

        assertThat(remote.storeMethods("S-1")).isEqualTo(view);
        assertThat(remote.saveStoreMethods("S-1", "R1", 3L, List.of("LINEPAY_ONLINE"))).isEqualTo(view);
        verify(api).saveStoreMethods("S-1", req);
        verify(audit).record("BIZ_PAY_STORE_METHOD", "S-1", "门店付款方式：LINEPAY_ONLINE", true);

        when(api.saveStoreMethods(eq("S-2"), any())).thenReturn(PortResult.rejected("CONFLICT", List.of()));
        assertThatThrownBy(() -> remote.saveStoreMethods("S-2", "R2", 1L, List.of("LINEPAY_ONLINE")))
                .isInstanceOfSatisfying(BizException.class, e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.CONFLICT));
    }

    @Test
    void methodPreferencesRelayBoundOperatorAndBothVersions() {
        var view = new PayBizInternalApi.MethodPreferences("S-1", "OVERRIDE", 4, "upstream", List.of());
        var choices = List.of(new PayBizInternalApi.MethodChoice("LINE_PAY", false));
        var command = new PayBizInternalApi.MethodPreferencesReq("MCH-A", "R3", 3, "upstream", "OVERRIDE", choices);
        when(api.methodPreferences("S-1", "MCH-A")).thenReturn(PortResult.ok(view));
        when(api.saveMethodPreferences("S-1", command)).thenReturn(PortResult.ok(view));

        assertThat(remote.methodPreferences("S-1")).isEqualTo(view);
        assertThat(remote.saveMethodPreferences("S-1", "R3", 3, "upstream", "OVERRIDE", choices)).isEqualTo(view);
        verify(api).saveMethodPreferences("S-1", command);
    }
}
