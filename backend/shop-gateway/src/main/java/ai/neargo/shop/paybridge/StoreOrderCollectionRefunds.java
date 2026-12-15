package ai.neargo.shop.paybridge;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.pay.client.PayBizInternalApi;
import ai.neargo.shop.payclient.impl.RemoteBizPaymentAppService;
import ai.neargo.shop.spi.pay.CollectionRefundPort;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** {@link CollectionRefundPort} 经 near-pay 商家收银台退款口（订单改造 C8）；同一个外部退款号重发是幂等的 */
@Component
public class StoreOrderCollectionRefunds implements CollectionRefundPort {

    private final ObjectProvider<PayBizInternalApi> pay;

    public StoreOrderCollectionRefunds(ObjectProvider<PayBizInternalApi> pay) {
        this.pay = pay;
    }

    @Override
    public Result refund(String storeNo, String operatorNo, String payOrderNo, long amountMinor, String reason,
                         String outRefundNo) {
        PayBizInternalApi api = pay.getIfAvailable();
        if (api == null) throw BizException.of(ErrorCode.RESOURCE_DEPENDENCY_UNAVAILABLE);
        var view = RemoteBizPaymentAppService.unwrap(() -> api.requestRefund(storeNo,
                new PayBizInternalApi.RefundReq(operatorNo, payOrderNo, amountMinor, reason, outRefundNo)));
        return new Result(view.payRefundNo(), status(view.status()), view.succeededAt());
    }

    static String status(String raw) {
        return switch (raw == null ? "" : raw) {
            case "SUCCEEDED" -> "SUCCEEDED";
            case "FAILED", "CLOSED", "REJECTED" -> "FAILED";
            default -> "PROCESSING";
        };
    }
}
