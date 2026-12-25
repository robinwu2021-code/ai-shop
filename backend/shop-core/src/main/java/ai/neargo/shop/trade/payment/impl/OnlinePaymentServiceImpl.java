package ai.neargo.shop.trade.payment.impl;

import ai.neargo.shop.event.AfterCommit;
import ai.neargo.shop.spi.user.MerchantQueryPort;
import ai.neargo.shop.spi.pay.PaymentPort;
import ai.neargo.shop.trade.payment.OnlinePaymentService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/** {@link OnlinePaymentService} 经支付端口 {@link PaymentPort} 实现 */
@Service
public class OnlinePaymentServiceImpl implements OnlinePaymentService {
    private static final Logger log = LoggerFactory.getLogger(OnlinePaymentServiceImpl.class);
    /** 没给支付截止时的默认（与原商城、餐饮一致） */
    static final long DEFAULT_TTL_MILLIS = 15 * 60_000L;

    private final ObjectProvider<PaymentPort> ports;
    private final ObjectProvider<MerchantQueryPort> merchants;
    private final boolean unified;

    public OnlinePaymentServiceImpl(ObjectProvider<PaymentPort> ports, ObjectProvider<MerchantQueryPort> merchants,
                                    @Value("${shop.order.online-pay.unified:false}") boolean unified) {
        this.ports = ports;
        this.merchants = merchants;
        this.unified = unified;
    }

    @Override
    public String bizType(boolean industry) {
        return unified ? PaymentPort.PAY_GROUP : PaymentPort.legacyBizType(industry);
    }

    @Override
    public boolean open(String payGroupNo, String storeNo, boolean industry, long amountMinor, String currency,
                        String subject, Long expireAt) {
        PaymentPort port = ports.getIfAvailable();
        MerchantQueryPort merchant = merchants.getIfAvailable();
        if (port == null || merchant == null || storeNo == null) return false;
        var store = merchant.payStoreOf(storeNo);
        if (store.isEmpty()) {
            log.warn("[online-pay] 订单 {} 解析不出门店 {}，不建支付单", payGroupNo, storeNo);
            return false;
        }
        var s = store.get();
        long expire = expireAt != null ? expireAt : System.currentTimeMillis() + DEFAULT_TTL_MILLIS;
        port.createPayment(new PaymentPort.InternalCreatePaymentCmd(bizType(industry), payGroupNo, payGroupNo,
                s.storeId(), s.storeName(), s.entityName(), s.market(), amountMinor, currency, subject, expire,
                s.fundsPath()));
        return true;
    }

    @Override
    public void closeAfterCommit(String payGroupNo, boolean industry, String reason) {
        PaymentPort port = ports.getIfAvailable();
        if (port == null) return;
        AfterCommit.run("关支付单 orderNo=" + payGroupNo, () -> close(port, payGroupNo, industry, reason));
    }

    @Override
    public boolean closeNow(String payGroupNo, boolean industry, String reason) {
        PaymentPort port = ports.getIfAvailable();
        if (port == null) return false;
        try {
            PaymentPort.PaymentHandle closed = close(port, payGroupNo, industry, reason);
            return closed == null || "CLOSED".equals(closed.status());
        } catch (RuntimeException refused) {
            log.warn("[online-pay] {} 的支付单现在关不掉：{}", payGroupNo, refused.toString());
            return false;
        }
    }

    PaymentPort.PaymentHandle close(PaymentPort port, String payGroupNo, boolean industry, String reason) {
        String current = bizType(industry);
        PaymentPort.PaymentHandle closed = port.closePayment(current, payGroupNo, reason);
        String legacy = PaymentPort.legacyBizType(industry);
        return closed == null && !legacy.equals(current) ? port.closePayment(legacy, payGroupNo, reason) : closed;
    }

    @Override
    public PaymentPort.RefundHandle refund(boolean industry, String payOrderNo, long amountMinor, String outRefundNo,
                                           String operatorNo, String reason) {
        PaymentPort port = ports.getIfAvailable();
        if (port == null) return null;
        String current = bizType(industry), legacy = PaymentPort.legacyBizType(industry);
        String owner = current.equals(legacy) || port.queryPayment(current, payOrderNo) != null ? current : legacy;
        return refundLate(owner, payOrderNo, amountMinor, outRefundNo, operatorNo, reason);
    }

    @Override
    public PaymentPort.RefundHandle refundLate(String bizType, String payOrderNo, long amountMinor, String outRefundNo,
                                               String operatorNo, String reason) {
        if (bizType == null) return refund(true, payOrderNo, amountMinor, outRefundNo, operatorNo, reason);
        PaymentPort port = ports.getIfAvailable();
        if (port == null) return null;
        return port.requestRefund(new PaymentPort.InternalRefundCmd(bizType, payOrderNo, outRefundNo, outRefundNo,
                amountMinor, reason, operatorNo));
    }
}
