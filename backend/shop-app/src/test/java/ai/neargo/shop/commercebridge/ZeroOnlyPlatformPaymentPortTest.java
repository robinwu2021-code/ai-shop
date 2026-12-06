package ai.neargo.shop.commercebridge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 台湾 P0：商城收款只放行 0 元单，外部收款一律拒绝，线下路由仍拒绝启动。 */
@DisplayName("商城收款 · 只放行 0 元单")
class ZeroOnlyPlatformPaymentPortTest {

    @Test
    @DisplayName("★★ 端口拒绝一切外部收款、查询、关单、退款，绝不伪造到账")
    void rejectsEveryExternalMoneyCall() {
        var port = new ZeroOnlyPlatformPaymentPort();
        assertThatThrownBy(() -> port.create(null)).hasMessageStartingWith(ZeroOnlyPlatformPaymentPort.UNAVAILABLE);
        assertThatThrownBy(() -> port.query(null)).hasMessageStartingWith(ZeroOnlyPlatformPaymentPort.UNAVAILABLE);
        assertThatThrownBy(() -> port.close(null)).hasMessageStartingWith(ZeroOnlyPlatformPaymentPort.UNAVAILABLE);
        assertThatThrownBy(() -> port.refund(null)).hasMessageStartingWith(ZeroOnlyPlatformPaymentPort.UNAVAILABLE);
        assertThatThrownBy(() -> port.queryRefund(null)).hasMessageStartingWith(ZeroOnlyPlatformPaymentPort.UNAVAILABLE);
    }

    @Test
    @DisplayName("★★ 没有线下路由时装配端口；配了 OFFLINE 路由拒绝启动")
    void offlineRoutesStillRefuseToStart() {
        var config = new ShopMallConfiguration();
        assertThat(config.mallPayments("ZERO_ONLY", "")).isInstanceOf(ZeroOnlyPlatformPaymentPort.class);
        assertThat(config.mallPayments("ZERO_ONLY", "WECHAT:JSAPI")).isInstanceOf(ZeroOnlyPlatformPaymentPort.class);
        assertThatThrownBy(() -> config.mallPayments("ZERO_ONLY", "WECHAT:JSAPI, OFFLINE:BANK_TRANSFER"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("OFFLINE:BANK_TRANSFER");
        assertThatThrownBy(() -> config.mallPayments("FULL", "INTERNAL:ZERO"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("ZERO_ONLY");
    }

    @Test
    @DisplayName("★★ 线下收款不可用：没有收款条款，确认到账、对账、打款都拒绝")
    void offlineCollectionIsUnavailable() {
        var offline = new ShopMallConfiguration().mallOfflineCollectionUnavailable();
        assertThat(offline.terms("MAIN", "P", "TWD")).isEmpty();
        assertThat(offline.collectors(null)).isEmpty();
        assertThatThrownBy(() -> offline.confirm(null)).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> offline.reconcile(null)).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> offline.payout(null)).isInstanceOf(UnsupportedOperationException.class);
    }
}
