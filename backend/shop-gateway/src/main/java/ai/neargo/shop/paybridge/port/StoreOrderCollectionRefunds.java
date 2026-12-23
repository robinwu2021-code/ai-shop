package ai.neargo.shop.paybridge.port;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.pay.client.PayBizInternalApi;
import ai.neargo.shop.pay.client.RemoteRefundOutcome;
import ai.neargo.shop.payclient.impl.RemoteBizPaymentAppService;
import ai.neargo.shop.spi.pay.CollectionRefundPort;
import ai.neargo.shop.spi.pay.PaymentPort;
import ai.neargo.shop.trade.payment.OnlinePaymentService;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** {@link CollectionRefundPort} 经 near-pay 商家收银台退款口（订单改造 C8）；同一个外部退款号重发是幂等的 */
@Component
public class StoreOrderCollectionRefunds implements CollectionRefundPort {

    private final ObjectProvider<PayBizInternalApi> pay;
    private final ObjectProvider<OnlinePaymentService> online;

    public StoreOrderCollectionRefunds(ObjectProvider<PayBizInternalApi> pay,
                                       ObjectProvider<OnlinePaymentService> online) {
        this.pay = pay;
        this.online = online;
    }

    @Override
    public Result refund(String storeNo, String operatorNo, String payOrderNo, long amountMinor, String reason,
                         String outRefundNo) {
        PayBizInternalApi api = pay.getIfAvailable();
        if (api == null) throw BizException.of(ErrorCode.RESOURCE_DEPENDENCY_UNAVAILABLE);
        var view = RemoteBizPaymentAppService.unwrap(() -> api.requestRefund(storeNo,
                new PayBizInternalApi.RefundReq(operatorNo, payOrderNo, amountMinor, reason, outRefundNo)));
        return new Result(view.payRefundNo(), status(view.status()), view.succeededAt(),
                view.failCode(), view.pendingReason());
    }

    @Override
    public Result refundOnline(boolean industry, String payOrderNo, long amountMinor, String outRefundNo,
                               String operatorNo, String reason) {
        return result(online.getObject().refund(industry, payOrderNo, amountMinor, outRefundNo, operatorNo, reason));
    }

    @Override
    public Result refundLateOnline(String bizType, String payOrderNo, long amountMinor, String outRefundNo,
                                   String operatorNo, String reason) {
        return result(online.getObject().refundLate(bizType, payOrderNo, amountMinor, outRefundNo, operatorNo, reason));
    }

    /** 没装支付服务时没有回执：什么都没发出去，报依赖不可用，不能当成退款失败 */
    public static Result result(PaymentPort.RefundHandle handle) {
        if (handle == null) throw BizException.of(ErrorCode.RESOURCE_DEPENDENCY_UNAVAILABLE);
        return new Result(handle.payRefundNo(), status(handle.status()), null, handle.errorCode(), null);
    }

    static String status(String raw) {
        return RemoteRefundOutcome.of(raw).name();
    }
}
