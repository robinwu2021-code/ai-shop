package ai.neargo.shop.food.spi;

import ai.neargo.shop.food.dto.CartAccess;
import ai.neargo.shop.food.dto.CreateDiningSettlementReq;
import ai.neargo.shop.food.dto.DiningCheckoutBenefit;
import ai.neargo.shop.food.dto.DiningCheckoutConfirm;
import ai.neargo.shop.food.dto.DiningCheckoutQuoteVO;
import ai.neargo.shop.food.dto.PayDiningSettlementReq;
import ai.neargo.shop.food.dto.DiningSettlementVersionReq;
import ai.neargo.shop.food.dto.DiningSettlementVO;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.service.annotation.PostExchange;

public interface DiningCheckoutInternalApi {
    String ROOT = "/internal/food/settlements";
    record Create(CartAccess access, String batchNo, CreateDiningSettlementReq request, String key) { }
    record Reference(CartAccess access, String settlementNo) { }
    record Pay(CartAccess access, String settlementNo, PayDiningSettlementReq request, String key) { }
    record Cancel(CartAccess access, String settlementNo, DiningSettlementVersionReq request) { }
    record StaffGet(String entity, String store, String actor, String settlementNo) { }
    @PostExchange(ROOT + "/create") DiningSettlementVO customerCreate(@RequestBody Create request);
    @PostExchange(ROOT + "/get") DiningSettlementVO customerGet(@RequestBody Reference request);
    @PostExchange(ROOT + "/pay") DiningSettlementVO customerPay(@RequestBody Pay request);
    @PostExchange(ROOT + "/query") DiningSettlementVO customerQuery(@RequestBody Reference request);
    @PostExchange(ROOT + "/finalize") DiningSettlementVO customerFinalize(@RequestBody Reference request);
    @PostExchange(ROOT + "/cancel") DiningSettlementVO customerCancel(@RequestBody Cancel request);
    @PostExchange(ROOT + "/staff/get") DiningSettlementVO staffGet(@RequestBody StaffGet request);
    /** 订单改造 V2：后付一桌结帐 */
    record StaffCheckout(String entity, String store, String actor, String checkNo, String key,
            DiningCheckoutBenefit benefit, DiningCheckoutConfirm confirm) { }
    @PostExchange(ROOT + "/staff/checkout") DiningSettlementVO staffCheckout(@RequestBody StaffCheckout request);
    /** 结帐前试算 */
    record StaffQuote(String entity, String store, String actor, String checkNo, DiningCheckoutBenefit benefit) { }
    @PostExchange(ROOT + "/staff/quote") DiningCheckoutQuoteVO staffQuote(@RequestBody StaffQuote request);
    /** 店员后付外带按批次结帐 */
    record StaffBatchCheckout(String entity, String store, String actor, String batchNo, long version, String key,
            DiningCheckoutBenefit benefit, DiningCheckoutConfirm confirm) { }
    @PostExchange(ROOT + "/staff/batch-checkout")
    DiningSettlementVO staffBatchCheckout(@RequestBody StaffBatchCheckout request);
    /** 店员后付外带结帐前试算 */
    record StaffBatchQuote(String entity, String store, String actor, String batchNo, long version,
            DiningCheckoutBenefit benefit) { }
    @PostExchange(ROOT + "/staff/batch-quote")
    DiningCheckoutQuoteVO staffBatchQuote(@RequestBody StaffBatchQuote request);
    /** 店员取消还没收钱的后付结帐 */
    record StaffCancel(String entity, String store, String actor, String settlementNo, long version, String reason) { }
    @PostExchange(ROOT + "/staff/cancel") DiningSettlementVO staffCancel(@RequestBody StaffCancel request);
    record Original(String entity, String store, String number) { }
    @PostExchange(ROOT + "/recover-original") DiningSettlementVO recoverOriginal(@RequestBody Original request);
}
