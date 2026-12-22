package ai.neargo.shop.payclient.port;

import ai.neargo.shop.pay.client.AcquiringOrderApi;
import ai.neargo.shop.pay.client.AcquiringOrderApi.CloseOrder;
import ai.neargo.shop.pay.client.AcquiringOrderApi.OrderQuery;
import ai.neargo.shop.pay.client.AcquiringOrderApi.OrderView;
import ai.neargo.shop.pay.client.PortResult;
import ai.neargo.shop.spi.pay.CallSource;
import ai.neargo.shop.spi.pay.CallSourceCodec;
import ai.neargo.shop.spi.pay.PaymentPort;
import ai.neargo.shop.svc.ServiceName;
import ai.neargo.svc.client.ServiceCalls;
import java.util.Map;

/**
 * 收单 v2 下的支付单入口（TDD-餐饮先付接收单v2）：near-pay 已下线 {@code /internal/pay/v1/payments} 及其查单、关单（410），
 * 查单、关单改走 v2；退款入口没下线，照旧。
 *
 * <p>建单返回空（= 不在这里建）：v2 的支付单由登记 / 发起那一步按订单号建，这里再建会多出一张。
 */
public class AcquiringPayOrderPort implements PaymentPort {

    private final AcquiringOrderApi api;
    private final PaymentPort refunds;
    private final Map<String, String> credentials;

    public AcquiringPayOrderPort(AcquiringOrderApi api, PaymentPort refunds, Map<String, String> credentials) {
        this.api = api;
        this.refunds = refunds;
        this.credentials = Map.copyOf(credentials);
    }

    @Override
    public PaymentHandle createPayment(InternalCreatePaymentCmd cmd) {
        return null;
    }

    @Override
    public PaymentHandle queryPayment(String bizType, String payOrderNo, CallSource source) {
        return handle("query", payOrderNo, bizType, source, (app, credential, from) ->
                api.query(app, credential, from, new OrderQuery(bizType, payOrderNo, null, null)));
    }

    /** near-pay 关前先补查：已付返回 SUCCEEDED、不关；结果不明回 PAY_ORDER_STATE，往上抛 */
    @Override
    public PaymentHandle closePayment(String bizType, String outOrderNo, String reason, CallSource source) {
        return handle("close", outOrderNo, bizType, source, (app, credential, from) ->
                api.close(app, credential, from, new CloseOrder(bizType, null, outOrderNo, null)));
    }

    @Override
    public RefundHandle requestRefund(InternalRefundCmd cmd) {
        return refunds.requestRefund(cmd);
    }

    private interface Call {
        PortResult<OrderView> run(String app, String credential, String source);
    }

    private PaymentHandle handle(String action, String no, String bizType, CallSource source, Call call) {
        String app = AcquiringCallers.appOf(bizType);
        // 切换前的旧类型（FOOD_CHECK）会来试一次：那个调用方没配凭据，就不可能有它建的单
        if (!AcquiringCallers.configured(credentials, app)) return null;
        String credential = AcquiringCallers.credential(credentials, app);
        PortResult<OrderView> r = ServiceCalls.call(ServiceName.PAY,
                () -> call.run(app, credential, CallSourceCodec.encode(source)));
        if ("PAY_ORDER_NOT_FOUND".equals(r.errorCode())) return null;
        if (r.errorCode() != null) throw AcquiringCallers.rejected(action, no, r.errorCode());
        return new PaymentHandle(null, r.value().payOrderNo(), r.value().status());
    }
}
