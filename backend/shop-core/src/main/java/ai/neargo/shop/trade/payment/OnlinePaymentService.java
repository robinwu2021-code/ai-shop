package ai.neargo.shop.trade.payment;

import ai.neargo.shop.event.AfterCommit;
import ai.neargo.shop.spi.user.MerchantQueryPort;
import ai.neargo.shop.spi.pay.PaymentPort;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * 线上收款统一入口（订单改造 C7，调用链 §3.6）：商城、餐饮先付、美业顾客自助建 near-pay 支付单、关单都走这里。
 *
 * <p>开关 {@code shop.order.online-pay.unified}：
 * <ul>
 *   <li>{@code false}（默认，旧口径）：商城 {@code MALL_ORDER}、餐饮 {@code FOOD_CHECK}；</li>
 *   <li>{@code true}：一律 {@code PAY_GROUP}（调用方单号是合并支付单号），事件发到 near-pay 的 STORE_ORDER 目的地。
 *       打开前 near-pay 要配好 {@code near-pay.results.destinations.STORE_ORDER.*}，否则投递记 BLOCKED。</li>
 * </ul>
 * 切换前建的单仍是旧业务类型：关单先按当前口径关，没有支付单再按旧口径关一次。
 */
@Service
public class OnlinePaymentService {
    private static final Logger log = LoggerFactory.getLogger(OnlinePaymentService.class);
    /** 没给支付截止时的默认（与原商城、餐饮一致） */
    static final long DEFAULT_TTL_MILLIS = 15 * 60_000L;

    private final ObjectProvider<PaymentPort> ports;
    private final ObjectProvider<MerchantQueryPort> merchants;
    private final boolean unified;

    public OnlinePaymentService(ObjectProvider<PaymentPort> ports, ObjectProvider<MerchantQueryPort> merchants,
                                @Value("${shop.order.online-pay.unified:false}") boolean unified) {
        this.ports = ports;
        this.merchants = merchants;
        this.unified = unified;
    }

    /** 线上单的业务类型 */
    public String bizType(boolean industry) {
        if (unified) return PaymentPort.PAY_GROUP;
        return industry ? PaymentPort.FOOD_CHECK : PaymentPort.MALL_ORDER;
    }

    static String legacyBizType(boolean industry) {
        return industry ? PaymentPort.FOOD_CHECK : PaymentPort.MALL_ORDER;
    }

    /**
     * 建支付单（幂等：同一调用方单号同内容重放）。支付服务没装、门店解析不出来时不建（返回 false），调用方照旧。
     *
     * @param payGroupNo 合并支付单号（= 核心订单号），作调用方单号与业务单号
     * @param storeNo    收款门店：跨店时取第一家
     * @param expireAt   支付截止（epoch 毫秒）；空 = 15 分钟后
     */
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

    /**
     * 订单关了，提交之后关掉 near-pay 的支付单（支付侧关前必查单，查到已付就不关；之后到账的按晚到付款自动退）。
     * 当前口径查不到支付单（切换前建的单）再按旧口径关一次。
     */
    public void closeAfterCommit(String payGroupNo, boolean industry, String reason) {
        PaymentPort port = ports.getIfAvailable();
        if (port == null) return;
        AfterCommit.run("关支付单 orderNo=" + payGroupNo, () -> close(port, payGroupNo, industry, reason));
    }

    void close(PaymentPort port, String payGroupNo, boolean industry, String reason) {
        String current = bizType(industry);
        PaymentPort.PaymentHandle closed = port.closePayment(current, payGroupNo, reason);
        String legacy = legacyBizType(industry);
        if (closed == null && !legacy.equals(current)) port.closePayment(legacy, payGroupNo, reason);
    }

    /**
     * 已付的线上单原路退一部分或全部（TDD-餐饮付款后退菜退款）。支付单按当前业务类型查，查不到再按切换前的旧类型，
     * 与 {@link #close} 同一口径；没装支付服务时返回 {@code null}。
     */
    public PaymentPort.RefundHandle refund(boolean industry, String payOrderNo, long amountMinor, String outRefundNo,
                                           String operatorNo, String reason) {
        PaymentPort port = ports.getIfAvailable();
        if (port == null) return null;
        String current = bizType(industry), legacy = legacyBizType(industry);
        String owner = current.equals(legacy) || port.queryPayment(current, payOrderNo) != null ? current : legacy;
        return refundLate(owner, payOrderNo, amountMinor, outRefundNo, operatorNo, reason);
    }

    /** 晚到付款原路退全额（订单改造 C7 / G4）；系统操作员发起，外部退款号由调用方按支付单号算（重发幂等） */
    public PaymentPort.RefundHandle refundLate(String bizType, String payOrderNo, long amountMinor, String outRefundNo,
                                               String operatorNo, String reason) {
        PaymentPort port = ports.getIfAvailable();
        if (port == null) return null;
        return port.requestRefund(new PaymentPort.InternalRefundCmd(bizType, payOrderNo, outRefundNo, outRefundNo,
                amountMinor, reason, operatorNo));
    }
}
