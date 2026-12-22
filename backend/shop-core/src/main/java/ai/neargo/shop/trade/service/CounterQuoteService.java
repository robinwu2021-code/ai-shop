package ai.neargo.shop.trade.service;

import ai.neargo.shop.trade.service.StoreOrderService.BuyerCmd;
import ai.neargo.shop.trade.service.StoreOrderService.Scope;
import ai.neargo.shop.trade.service.StoreOrderService.StoreSaleView;
import java.util.List;

/**
 * 零售柜台的服务端算价（TDD-零售柜台服务端算价）：先试算出一张报价，再带报价号建单。
 *
 * <p>优惠由服务端算：门店现价（或有权限的改价）→ 活动 → 券 → 整单人工优惠。试算只读，不占券、不扣活动额度、
 * 不锁库存；这些都在建单那一个事务里做。报价存在 {@code ord_price_quote}（{@link #SOURCE_TYPE}），
 * 端上只拿到报价号与确认摘要，建单时金额一律取库里那张报价。
 */
public interface CounterQuoteService {
    /** {@code ord_price_quote.source_type}：柜台试算；{@code source_no} 是端上单号 */
    String SOURCE_TYPE = "COUNTER";
    String SOURCE_SYSTEM = "SELF";
    String CHANNEL = "POS";
    String PHASE = "CHECKOUT";
    String ENGINE = "COUNTER_QUOTE_V1";

    /** 活动怎么选：自动带出本店进行中的、只用端上点的、不用活动 */
    String ACTIVITY_AUTO = "AUTO", ACTIVITY_EXPLICIT = "EXPLICIT", ACTIVITY_NONE = "NONE";
    /** 优惠种类 */
    String DISCOUNT_ACTIVITY = "ACTIVITY", DISCOUNT_COUPON = "COUPON", DISCOUNT_MANUAL = "MANUAL";
    /** 整单人工优惠：减固定金额、按实付比例 */
    String MANUAL_AMOUNT = "AMOUNT", MANUAL_PERCENT = "PERCENT";
    /** 点了但这一单用不上的原因：不适用（不在期、不满门槛、不是本人的、额度不够），或与已生效的优惠不同用 */
    String REASON_NOT_APPLICABLE = "NOT_APPLICABLE", REASON_EXCLUSIVE = "EXCLUSIVE";

    /** 试算并存一张报价；同一端上单号再试算，上一张作废。 */
    QuoteView create(Scope scope, QuoteCmd cmd);

    /** 本店的一张报价；不是本店的回 {@code NOT_FOUND}。 */
    QuoteView get(Scope scope, String quoteNo);

    /**
     * 带报价号建单：金额、优惠取库里的报价，端上只送行用来核对。
     * 报价不是本店的回 {@code NOT_FOUND}，端上单号对不上回 {@code CONFLICT}，过期 / 已作废 / 摘要或行对不上回
     * {@code CHECKOUT_QUOTE_STALE}，门店现价变了回 {@code PRICE_CHANGED}；活动、券、库存在建单事务里各自再判。
     * 同一张报价已经建过单，返回那一单。
     */
    StoreSaleView createOrder(Scope scope, OrderCmd cmd);

    /**
     * @param activityMode 空 = {@link #ACTIVITY_AUTO}
     * @param couponNo     顾客持有的那张券的号，须同时给会员号；一单至多一张
     */
    record QuoteCmd(String clientOrderNo, String currency, List<LineCmd> lines, String memberNo,
            String activityMode, List<String> activityNos, String couponNo, ManualCmd manual) {}

    /** @param unitPriceMinor SKU 行不填 = 门店现价；填了且不同 = 改价，要 {@code biz:order:reprice}。自订行必填 */
    record LineCmd(String kind, String skuNo, int quantity, Long unitPriceMinor, String name, String taxType,
            String storeItemNo) {}

    /**
     * 整单人工优惠，要 {@code biz:order:reprice}。
     *
     * @param payableRateBp 实付比例（万分比）：九折 = 9000
     */
    record ManualCmd(String kind, Long amountMinor, Integer payableRateBp, String reason) {}

    record OrderCmd(String idempotencyKey, String quoteNo, String confirmationDigest, String clientOrderNo,
            List<OrderLine> lines, BuyerCmd buyer, String invoiceTiming, String replacesStoreOrderNo, String remark) {}

    /** 建单时端上认为的这一行，只用来和报价核对 */
    record OrderLine(String kind, String skuNo, int quantity, long unitPriceMinor) {}

    /**
     * @param status             {@code READY} 可用 / {@code EXPIRED} 过期 / {@code SUPERSEDED} 被同一单的新报价取代 /
     *                           {@code CONSUMED} 已建单
     * @param expiresAt          UTC 时刻（ISO-8601）
     * @param confirmationDigest 建单时原样带回
     * @param storeOrderNo       已建单时是那一单的号
     */
    record QuoteView(String quoteNo, String status, String expiresAt, String confirmationDigest, String currency,
            String clientOrderNo, String memberNo, List<LineView> lines, List<DiscountView> discounts,
            List<UnavailableView> unavailable, Totals totals, String storeOrderNo) {}

    /**
     * @param listPriceMinor 门店现价（自订行为空）
     * @param unitPriceMinor 成交单价；与现价不同就是改过价
     * @param discountMinor  这一行分到的优惠合计；{@code payableMinor = amountMinor - discountMinor}
     */
    record LineView(int lineNo, String kind, String skuNo, String name, int quantity, Long listPriceMinor,
            long unitPriceMinor, long amountMinor, long discountMinor, long payableMinor, String taxType,
            String storeItemNo) {}

    /** @param refNo 活动号 / 券号；人工优惠为空 */
    record DiscountView(String kind, String refNo, String name, long amountMinor) {}

    record UnavailableView(String kind, String refNo, String reason) {}

    record Totals(long goodsMinor, long discountMinor, long receivableMinor) {}
}
