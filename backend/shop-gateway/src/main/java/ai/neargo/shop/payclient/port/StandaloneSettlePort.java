package ai.neargo.shop.payclient.port;

import ai.neargo.shop.payclient.nearpay.NearPayCapability;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.settle.OrdinaryPaymentInitiationPort;
import ai.neargo.shop.spi.settle.OrdinaryPaymentPort;
import ai.neargo.shop.spi.settle.SettlePort;

import java.util.Objects;
import java.util.function.Function;

/**
 * 独立支付形态下的 {@link SettlePort}（TDD-主应用只用独立支付服务 §1.1）。
 *
 * <p>普通订单的<b>发起支付</b>与<b>确认支付</b>走 near-pay（{@link OrdinaryPaymentInitiationPort} /
 * {@link OrdinaryPaymentPort#success}，按「订单号 + 下单人」核对）。其余方法 —— 本地记账、结算单生成、分账回退、
 * 售后退款的准备/确认/派发、退款凭据 —— near-pay 还没有接口，本形态一律报 {@link ErrorCode#PAY_STANDALONE_UNAVAILABLE}，
 * 不回落本地支付库。接口自带默认实现的几项（退款派发/查询等）保持默认：它们本来就回「适配器不可用」。
 */
public class StandaloneSettlePort implements SettlePort {

    private final OrdinaryPaymentInitiationPort initiation;
    private final OrdinaryPaymentPort payments;
    private final Function<String, String> buyerOf;

    public StandaloneSettlePort(OrdinaryPaymentInitiationPort initiation, OrdinaryPaymentPort payments,
                                Function<String, String> buyerOf) {
        this.initiation = initiation;
        this.payments = payments;
        this.buyerOf = buyerOf;
    }

    @Override
    public PayInitResult initPayment(PaymentOpen cmd) {
        // 向渠道下单在 near-pay 里做，本进程不持有渠道凭据也不记本地支付账
        return initiation.initiate(cmd);
    }

    @Override
    public PaymentReceipt successPayment(String orderNo) {
        String buyer = buyerOf.apply(orderNo);
        if (buyer == null) return null;
        var found = payments.success(new OrdinaryPaymentPort.OrderReference(orderNo, buyer));
        var p = found == null || !found.found() ? null : found.payment();
        return p == null || p.amountMinor() == null ? null : new PaymentReceipt(p.paymentNo(), p.orderNo(),
                p.userNo(), p.payChannel(), p.tradeNo(), p.amountMinor(), p.currency(), p.status(),
                p.documentNo(), p.outTradeNo(), p.paymentMethod());
    }

    @Override
    public PaymentReceipt successPayment(String orderNo, String channel, String tradeNo) {
        PaymentReceipt receipt = successPayment(orderNo);
        return receipt != null && Objects.equals(channel, receipt.payChannel())
                && Objects.equals(tradeNo, receipt.tradeNo()) ? receipt : null;
    }

    @Override public String openPayment(PaymentOpen cmd) { throw NearPayCapability.LOCAL_PAYMENT.unavailable(); }
    @Override public String settlePayment(PaymentSettled cmd) { throw NearPayCapability.LOCAL_PAYMENT.unavailable("本地支付入账"); }
    @Override public int generateForOrder(String orderNo) { throw NearPayCapability.SETTLEMENT.unavailable(); }
    @Override public boolean reverseSplit(String subOrderNo) { throw NearPayCapability.SETTLEMENT.unavailable("分账回退"); }
    @Override public boolean reverseSplit(SplitReversal cmd) { throw NearPayCapability.SETTLEMENT.unavailable("分账回退"); }
    @Override public boolean reverseCashRefund(SplitReversal cmd) { throw NearPayCapability.SETTLEMENT.unavailable("现金退款分账回退"); }
    @Override public boolean reversePreparedRefund(SplitReversal cmd) { throw NearPayCapability.RETAIL_REFUND.unavailable("售后退款分账回退"); }
    @Override public boolean confirmPreparedRefund(SplitReversal cmd, String preparationNo, String inputHash) { throw NearPayCapability.RETAIL_REFUND.unavailable("售后退款确认"); }
    @Override public boolean cancelPreparedRefund(SplitReversal cmd, String preparationNo, String inputHash) { throw NearPayCapability.RETAIL_REFUND.unavailable("售后退款撤销"); }
    @Override public String refund(String subOrderNo, String afterSaleNo, long amountMinor, String reason) { throw NearPayCapability.RETAIL_REFUND.unavailable(); }
    @Override public String prepareRefund(String subOrderNo, String afterSaleNo, long amountMinor, String reason) { throw NearPayCapability.RETAIL_REFUND.unavailable("售后退款准备"); }
    @Override public void dispatchRefund(String paymentNo) { throw NearPayCapability.RETAIL_REFUND.unavailable("售后退款派发"); }
    @Override public void refreshRefund(String paymentNo) { throw NearPayCapability.RETAIL_REFUND.unavailable("售后退款刷新"); }
    @Override public String settleRefund(String outRefundNo, String providerNo, long verifiedMinor) { throw NearPayCapability.RETAIL_REFUND.unavailable("退款入账"); }
    @Override public RefundEvidence refundEvidence(String paymentNo) { throw NearPayCapability.RETAIL_REFUND.unavailable("退款凭据"); }
    @Override public String paymentCurrency(String orderNo) { throw NearPayCapability.PAYMENT_CURRENCY.unavailable(); }
    @Override public boolean hasRefundForAfterSale(String afterSaleNo) { throw NearPayCapability.RETAIL_REFUND.unavailable("售后退款查询"); }
}
