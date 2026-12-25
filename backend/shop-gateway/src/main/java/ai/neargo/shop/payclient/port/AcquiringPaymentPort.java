package ai.neargo.shop.payclient.port;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.pay.client.AcquiringOrderApi;
import ai.neargo.shop.pay.client.AcquiringOrderApi.AttemptView;
import ai.neargo.shop.pay.client.AcquiringOrderApi.OrderQuery;
import ai.neargo.shop.pay.client.AcquiringOrderApi.OrderView;
import ai.neargo.shop.pay.client.PortResult;
import ai.neargo.shop.payclient.nearpay.NearPayClients;
import ai.neargo.shop.spi.pay.CallSourceCodec;
import ai.neargo.shop.spi.pay.CallSources;
import ai.neargo.shop.spi.settle.OrdinaryPaymentPort;
import ai.neargo.shop.spi.settle.SettlePort;
import ai.neargo.shop.svc.ServiceName;
import ai.neargo.shop.trade.payment.OnlinePaymentService;
import ai.neargo.svc.client.ServiceCalls;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/**
 * 查单走 near-pay 收单库新链路：按业务订单号（outOrderNo，near-pay G6）查支付单（TDD-订单支付改走near-pay收单v2）。
 *
 * <p>端口里的「我方支付单号」{@code outTradeNo} 是 near-pay 的 {@code payOrderNo}（D2）；渠道取支付单回带的产品码
 * {@code platformProduct}（G7），与 ai-shop 发起时请求的渠道码一致。查单还不带渠道交易号（G2），成功那笔尝试的
 * {@code outTradeNo} 暂作交易号。买家核对由订单侧做，这里原样回带调用方给的 userNo。
 */
@Component
@ConditionalOnProperty(name = "shop.pay.acquiring.mode", havingValue = "v2")
public class AcquiringPaymentPort implements OrdinaryPaymentPort {

    private static final Set<String> PAID = Set.of("SUCCEEDED", "PARTIALLY_REFUNDED", "REFUNDED");

    private final AcquiringOrderApi api;
    private final AcquiringPaymentInitiationPort initiation;
    private final Map<String, String> credentials;
    private final List<String> lookupTypes;

    @Autowired
    public AcquiringPaymentPort(AcquiringOrderApi api, AcquiringPaymentInitiationPort initiation, Environment env,
                                OnlinePaymentService online) {
        this(api, initiation, NearPayClients.credentials(env), online.bizType(true));
    }

    AcquiringPaymentPort(AcquiringOrderApi api, AcquiringPaymentInitiationPort initiation,
                         Map<String, String> credentials, String industryBizType) {
        this.api = api;
        this.initiation = initiation;
        this.credentials = Map.copyOf(credentials);
        this.lookupTypes = AcquiringCallers.lookupTypes(this.credentials, industryBizType);
    }

    /**
     * 行业单先登记：建支付单、不发起，按订单号幂等，超时重放拿回同一张（TDD-餐饮先付接收单v2）。商城单不走这里。
     * 刚建的单还没有渠道码，主体 near-pay 也不回，这两项用请求里的。
     */
    @Override
    public Attempt open(SettlePort.PaymentOpen request) {
        PortResult<OrderView> r = initiation.openIndustry(request);
        if (r.errorCode() != null) throw AcquiringCallers.rejected("open", request.orderNo(), r.errorCode());
        OrderView v = r.value();
        if (v == null || !request.orderNo().equals(v.outOrderNo())) {
            throw new IllegalStateException("PAY_REMOTE_REFERENCE_CONFLICT");
        }
        Attempt a = attempt(v, request.userNo());
        return new Attempt(a.paymentNo(), a.outTradeNo(), a.orderNo(), a.userNo(), request.entityNo(),
                Objects.requireNonNullElse(a.payChannel(), request.payChannel()), a.tradeNo(), a.amountMinor(),
                a.currency(), a.status(), a.documentNo(), a.paymentMethod());
    }

    @Override
    public Lookup query(Reference reference) {
        return lookup(reference.orderNo(), reference.userNo(), reference.outTradeNo());
    }

    /** near-pay 自己以「回调 + 补查」为准，新链路没有单独的补查接口（G3），与 query 相同 */
    @Override
    public Lookup refresh(Reference reference) {
        return query(reference);
    }

    @Override
    public Lookup success(OrderReference reference) {
        Lookup found = lookup(reference.orderNo(), reference.userNo(), null);
        return found.found() && "SUCCESS".equals(found.payment().status()) ? found : new Lookup(false, null);
    }

    @Override
    public ChannelEvidence queryChannel(Reference reference) {
        Lookup found = query(reference);
        if (!found.found()) return new ChannelEvidence(reference.outTradeNo(), ChannelStatus.NOT_FOUND, null, null, null);
        Attempt p = found.payment();
        boolean paid = "SUCCESS".equals(p.status());
        return new ChannelEvidence(p.outTradeNo(), paid ? ChannelStatus.PAID : ChannelStatus.UNKNOWN,
                paid ? p.amountMinor() : null, p.currency(), paid ? p.tradeNo() : null);
    }

    private Lookup lookup(String orderNo, String userNo, String expectedPayOrderNo) {
        PortResult<OrderView> r = null;
        for (String bizType : lookupTypes) {
            r = query(bizType, orderNo);
            if (!"PAY_ORDER_NOT_FOUND".equals(r.errorCode())) break;
        }
        if ("PAY_ORDER_NOT_FOUND".equals(r.errorCode())) return new Lookup(false, null);
        if (r.errorCode() != null) throw BizException.of(ErrorCode.valueOf(r.errorCode()));
        OrderView v = r.value();
        if (v == null || !orderNo.equals(v.outOrderNo())
                || expectedPayOrderNo != null && !expectedPayOrderNo.equals(v.payOrderNo())) {
            throw new IllegalStateException("PAY_REMOTE_REFERENCE_CONFLICT");
        }
        return new Lookup(true, attempt(v, userNo));
    }

    private PortResult<OrderView> query(String bizType, String orderNo) {
        String app = AcquiringCallers.appOf(bizType);
        String credential = AcquiringCallers.credential(credentials, app);
        String source = CallSourceCodec.encode(CallSources.current());
        return ServiceCalls.call(ServiceName.PAY,
                () -> api.query(app, credential, source, new OrderQuery(bizType, null, orderNo, null)));
    }

    private static Attempt attempt(OrderView v, String userNo) {
        boolean paid = PAID.contains(v.status());
        AttemptView won = v.attempts() == null ? null : v.attempts().stream()
                .filter(a -> "SUCCEEDED".equals(a.status())).reduce((a, b) -> b).orElse(null);
        String status = paid ? "SUCCESS" : "CLOSED".equals(v.status()) ? "CLOSED" : "PENDING";
        return new Attempt(won != null ? won.paymentNo() : v.payOrderNo(), v.payOrderNo(), v.outOrderNo(), userNo,
                null, v.platformProduct(), paid && won != null ? won.outTradeNo() : null,
                paid ? v.paidMinor() : v.amountMinor(), v.currency(), status, null,
                paid ? v.paymentMethod() : null);
    }
}
