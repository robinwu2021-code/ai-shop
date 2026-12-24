package ai.neargo.shop.paybridge.port;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.merchant.paysync.StoreSnapshotReader;
import ai.neargo.shop.merchant.paysync.StoreSyncProperties;
import ai.neargo.shop.pay.biz.PayBizFacade.BizReceipts;
import ai.neargo.shop.pay.client.PayBizInternalApi;
import ai.neargo.shop.paybridge.StoreOrderCollectionLookup;
import ai.neargo.shop.payclient.PaySourceLinkApi;
import ai.neargo.shop.payclient.impl.RemoteBizPaymentAppService;
import ai.neargo.shop.spi.pay.OpenCollectionPort;
import ai.neargo.shop.svc.ServiceName;
import ai.neargo.svc.client.ServiceCalls;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/**
 * {@link OpenCollectionPort} 经 near-pay 商家收银台口实现（订单改造 C6）：按业务单号列出本单的收款单（C4 起含门店订单出码与
 * 「＋收款」带订单号的），还没付的（PENDING，以及过了时间但可能还有尝试没结案的 EXPIRED）逐张作废。near-pay 作废前先向渠道补查：
 * 补查出已付、或结果不明作废不了，回 false。没有独立支付服务时没有收款单，直接回 true。
 *
 * <p>门店没关联支付商户时 near-pay 连收款单都不让列，只回 {@code PAY_FORBIDDEN}，和别的拒绝同一个码。这时再问它这家店的历史：
 * 明确答了从没关联过、也没有任何支付单，才算没有收款单；其余照原样拒绝。
 */
@Component
public class StoreOrderOpenCollections implements OpenCollectionPort {

    private static final Logger log = LoggerFactory.getLogger(StoreOrderOpenCollections.class);
    static final String REASON = "ORDER_CANCELLED";
    private static final Set<String> MAYBE_OPEN = Set.of("PENDING", "EXPIRED");
    private static final Set<String> SETTLED = Set.of("VOIDED", "EXPIRED");

    private final ObjectProvider<PayBizInternalApi> pay;
    private final ObjectProvider<PaySourceLinkApi> sourceLinks;
    private final StoreSnapshotReader stores;
    private final StoreSyncProperties sync;

    public StoreOrderOpenCollections(ObjectProvider<PayBizInternalApi> pay, ObjectProvider<PaySourceLinkApi> sourceLinks,
            StoreSnapshotReader stores, StoreSyncProperties sync) {
        this.pay = pay;
        this.sourceLinks = sourceLinks;
        this.stores = stores;
        this.sync = sync;
    }

    @Override
    public boolean voidOpen(String storeNo, String storeOrderNo, String operatorNo) {
        PayBizInternalApi api = pay.getIfAvailable();
        if (api == null) return true;
        String operator = operatorNo == null || operatorNo.isBlank() ? StoreOrderCollectionLookup.OPERATOR : operatorNo;
        BizReceipts receipts;
        try {
            receipts = RemoteBizPaymentAppService.unwrap(() -> api.receipts(storeNo, operator, storeOrderNo));
        } catch (BizException refused) {
            if (refused.errorCode() != ErrorCode.PAY_FORBIDDEN || !neverCollected(storeNo)) throw refused;
            log.info("[store-order] 取消 {}：门店 {} 从没关联过支付商户，没有收款单", storeOrderNo, storeNo);
            return true;
        }
        boolean clear = true;
        for (var link : receipts == null ? java.util.List.<ai.neargo.shop.pay.acquiring.service
                .MerchantCollectLinkQueryService.BizLink>of() : receipts.links()) {
            if ("PAID".equals(link.status()) || link.paidMinor() > 0) {
                log.warn("[store-order] 取消 {}：收款单 {} 已收 {}，不能取消", storeOrderNo, link.payOrderNo(), link.paidMinor());
                clear = false;
                continue;
            }
            if (!MAYBE_OPEN.contains(link.status())) continue;
            var after = RemoteBizPaymentAppService.unwrap(() -> api.voidLink(storeNo, link.payOrderNo(),
                    new PayBizInternalApi.VoidLinkReq(operator, REASON)));
            if (after == null || !SETTLED.contains(after.status())) {
                log.warn("[store-order] 取消 {}：收款单 {} 作废后仍是 {}", storeOrderNo, link.payOrderNo(),
                        after == null ? null : after.status());
                clear = false;
            }
        }
        return clear;
    }

    /** near-pay 查全了，并且这家店从没关联过支付商户、没有任何支付单；它不可达时抛出，不当成没有 */
    private boolean neverCollected(String storeNo) {
        PaySourceLinkApi api = sourceLinks.getIfAvailable();
        var store = stores.read(storeNo).orElse(null);
        if (api == null || store == null) return false;
        var history = ServiceCalls.call(ServiceName.PAY, () -> api.relinkCheck(sync.sourceScope(), store.entityNo(),
                Long.toString(store.storeId()), storeNo));
        return history != null && history.complete() && !history.associationEver() && !history.paymentHistory();
    }
}
