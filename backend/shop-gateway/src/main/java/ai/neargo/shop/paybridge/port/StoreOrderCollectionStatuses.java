package ai.neargo.shop.paybridge.port;

import ai.neargo.shop.pay.client.PayBizInternalApi;
import ai.neargo.shop.paybridge.StoreOrderCollectionLookup;
import ai.neargo.shop.paybridge.StoreOrderCollectionReconcileJob;
import ai.neargo.shop.payclient.impl.RemoteBizPaymentAppService;
import ai.neargo.shop.spi.pay.CollectionStatusPort;
import java.util.Optional;
import java.util.Set;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/**
 * {@link CollectionStatusPort} 经 near-pay 商家收银台口实现（扫码篇 M6a，ADR-071）：现状取自本单的收款单列表（与取消订单
 * {@link StoreOrderOpenCollections} 同一个口），已付再按支付单号回查一次金额与业务单号（{@link StoreOrderCollectionLookup}）。
 * 作废走「作废付款链接」口（收款码、付款链接都是 near-pay 的业务收款单）。没有独立支付服务时不提供。
 */
@Component
public class StoreOrderCollectionStatuses implements CollectionStatusPort {

    static final String REASON = "COLLECTION_REVOKED";
    private static final Set<String> ENDED = Set.of(VOIDED, EXPIRED);

    private final ObjectProvider<PayBizInternalApi> pay;

    public StoreOrderCollectionStatuses(ObjectProvider<PayBizInternalApi> pay) {
        this.pay = pay;
    }

    @Override
    public Optional<Status> status(String storeNo, String storeOrderNo, String payOrderNo) {
        PayBizInternalApi api = pay.getIfAvailable();
        if (api == null) return Optional.empty();
        var receipts = RemoteBizPaymentAppService.unwrap(() -> api.receipts(storeNo, StoreOrderCollectionLookup.OPERATOR,
                storeOrderNo));
        var link = receipts == null ? null : receipts.links().stream()
                .filter(l -> payOrderNo.equals(l.payOrderNo())).findFirst().orElse(null);
        if (link == null) return Optional.empty();
        if (PAID.equals(link.status()) || link.paidMinor() > 0) {
            var paid = new StoreOrderCollectionLookup(api).paidAsAnyOf(storeNo, payOrderNo,
                    StoreOrderCollectionReconcileJob.KINDS);
            return Optional.of(new Status(PAID, paid.filter(p -> storeOrderNo.equals(p.bizNo())).orElse(null)));
        }
        return Optional.of(new Status(link.status(), null));
    }

    @Override
    public boolean voidOne(String storeNo, String payOrderNo, String operatorNo) {
        PayBizInternalApi api = pay.getIfAvailable();
        if (api == null) return false;
        String operator = operatorNo == null || operatorNo.isBlank() ? StoreOrderCollectionLookup.OPERATOR : operatorNo;
        var after = RemoteBizPaymentAppService.unwrap(() -> api.voidLink(storeNo, payOrderNo,
                new PayBizInternalApi.VoidLinkReq(operator, REASON)));
        return after != null && ENDED.contains(after.status());
    }
}
