package ai.neargo.shop.paybridge;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.pay.client.PayBizInternalApi.StandeeRef;
import ai.neargo.shop.payclient.BizPaymentAppService;
import ai.neargo.shop.spi.user.PaymentCollectionFactsPort;
import ai.neargo.shop.trade.service.CollectionEntry;
import org.springframework.stereotype.Service;

/**
 * 立牌付款（订单领域第 4 期）：顾客扫门店固定码、输金额，先建一张快捷支付单再收款。没有登录；门店只认码对应的那家，
 * 不信请求里给的。同一 {@code requestNo} 重送是同一张单、同一笔收款。没付的单由 {@link QuickPayAutoCancelJob} 取消。
 */
@Service
public class StandeeOrderService {

    /** 记在订单操作员上：不是员工收的 */
    static final String OPERATOR = CollectionEntry.BY_STANDEE;

    public record Issued(String payOrderNo, String token, long expireAt) {
    }

    private final StoreOrderCollectionService collections;
    private final PaymentCollectionFactsPort stores;
    private final BizPaymentAppService pay;

    public StandeeOrderService(StoreOrderCollectionService collections, PaymentCollectionFactsPort stores,
                               BizPaymentAppService pay) {
        this.collections = collections;
        this.stores = stores;
        this.pay = pay;
    }

    /** @param host 顾客打开付款页的域名；付款会话只认这个域名 */
    public Issued order(String code, String host, long amountMinor, String requestNo, String note) {
        var ref = new StandeeRef(code, host);
        var standee = pay.standeeStore(ref);
        // 超限、非整数元在建单前拒掉，不留没用的单
        if (amountMinor <= 0 || amountMinor > standee.singleLimitMinor()) throw BizException.of(ErrorCode.BAD_REQUEST);
        String storeNo = standee.storeNo();
        return DataScopeContext.executeWithoutScope(() -> {
            String entityNo = stores.storeByNo(storeNo).orElseThrow(() -> BizException.of(ErrorCode.NOT_FOUND)).entityNo();
            String key = code + "|" + requestNo;
            var order = collections.quickOrder(entityNo, storeNo, OPERATOR, amountMinor, note, key);
            String orderNo = order.storeOrderNo();
            if ("CANCELLED".equals(order.status())) throw BizException.of(ErrorCode.PAY_CHECKOUT_EXPIRED);
            StoreOrderCollectionService.PayCall call =
                    (due, outOrderNo) -> pay.collectStandee(storeNo, due, orderNo, ref, outOrderNo, note);
            if ("PAID".equals(order.status())) {
                // 付过了又点一次：near-pay 按收款单号回原单，页面带顾客去看结果
                var paid = call.collect(order.totalMinor(), StoreOrderCollectionService.outOrderNo(storeNo, orderNo, key));
                return new Issued(paid.payOrderNo(), paid.token(), paid.expireAt());
            }
            var c = collections.attempt(entityNo, storeNo, OPERATOR,
                    new StoreOrderCollectionService.Create(orderNo, CollectionEntry.STANDEE, key, amountMinor, null), call);
            return new Issued(c.payOrderNo(), c.token(), c.expireAt());
        });
    }
}
