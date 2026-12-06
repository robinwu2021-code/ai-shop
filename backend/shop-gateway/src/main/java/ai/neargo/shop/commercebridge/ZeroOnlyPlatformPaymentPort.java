package ai.neargo.shop.commercebridge;

import ai.neargo.commerce.api.port.*;

/**
 * 只放行 0 元单的平台收款端口（台湾 P0，2026-12-06）。
 *
 * <p>主应用 2026-12-03 起不再内嵌支付域，near-pay 还没有平台收款 / 退款 / 资金交接接口。0 元单由商城履约内部结算
 * （{@code INTERNAL:ZERO}，提交即支付成功），从不调用本端口；付费线上单在下单前就被就绪检查以
 * {@code PAYMENT_ROUTE_UNAVAILABLE} 拦下。本端口只兜底：任何外部收款、查询、关单、退款一律拒绝，绝不伪造到账。
 * 线下收款需要真实端口，配了 {@code OFFLINE:*} 路由时由 {@link ShopMallConfiguration} 拒绝启动。
 */
final class ZeroOnlyPlatformPaymentPort implements PlatformPaymentPort {
    static final String UNAVAILABLE = "PLATFORM_PAYMENT_UNAVAILABLE";

    private static IllegalStateException unavailable() {
        return new IllegalStateException(UNAVAILABLE + ": near-pay 尚无平台收款接口，只支持 0 元单");
    }

    @Override
    public PaymentOutcome create(PaymentIntentCommand command) {
        throw unavailable();
    }

    @Override
    public PaymentOutcome query(PaymentQuery query) {
        throw unavailable();
    }

    @Override
    public PaymentOutcome close(PaymentQuery query) {
        throw unavailable();
    }

    @Override
    public PaymentRefundOutcome refund(PaymentRefundCommand command) {
        throw unavailable();
    }

    @Override
    public PaymentRefundOutcome queryRefund(PaymentRefundQuery query) {
        throw unavailable();
    }
}
