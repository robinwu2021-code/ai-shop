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
    String DISCOUNT_ACTIVITY = "ACTIVITY", DISCOUNT_MEMBER_PRICE = "MEMBER_PRICE", DISCOUNT_COUPON = "COUPON", DISCOUNT_MANUAL = "MANUAL";
    /** 整单人工优惠：减固定金额、按实付比例 */
    String MANUAL_AMOUNT = "AMOUNT", MANUAL_PERCENT = "PERCENT";
    /** 自动带出的活动里能用但这一单没用上的原因：与已生效的活动不同用（同一行只用一个、整单类只取减得最多的） */
    String REASON_EXCLUSIVE = "EXCLUSIVE";
    /** 店员点名的券、活动没用上的原因：这位会员还没有顾客账号。其余优惠照算，报价照出 */
    String REASON_MEMBER_ACCOUNT_REQUIRED = "MEMBER_ACCOUNT_REQUIRED";

    /**
     * 试算并存一张报价；同一端上单号再试算，上一张作废。店员点名的活动（{@link #ACTIVITY_EXPLICIT}）或券用不上，
     * 整笔回 {@code ACTIVITY_CHOICE_UNAVAILABLE} / {@code COUPON_NOT_APPLICABLE}，不出一张没有它的报价。
     */
    QuoteView create(Scope scope, QuoteCmd cmd);

    /** 本店的一张报价；不是本店的回 {@code NOT_FOUND}。 */
    QuoteView get(Scope scope, String quoteNo);

    /**
     * 带报价号建单：金额、优惠取库里的报价，端上只送行用来核对。
     * 报价不是本店的回 {@code NOT_FOUND}，端上单号对不上回 {@code CONFLICT}，过期 / 已作废 / 摘要或行对不上回
     * {@code CHECKOUT_QUOTE_STALE}，门店现价变了回 {@code PRICE_CHANGED}；活动、券、库存在建单事务里各自再判。
     * 同一张报价已经建过单，返回那一单。来自挂单的报价另核那次认领还在（见 {@link PosHoldService#order}），
     * 并在同一事务里把挂单标成已建单。
     */
    StoreSaleView createOrder(Scope scope, OrderCmd cmd);

    /**
     * @param lines        给了 {@code hold} 就为空：行从挂单取，按门店现价
     * @param activityMode 空 = {@link #ACTIVITY_AUTO}
     * @param couponNo     顾客持有的那张券的号，须同时给会员号；一单至多一张
     * @param hold         认领到的挂单（TDD-挂单认领按报价建单）；普通柜台单为空
     */
    record QuoteCmd(String clientOrderNo, String currency, List<LineCmd> lines, String memberNo,
            String activityMode, List<String> activityNos, String couponNo, ManualCmd manual, HoldCmd hold) {
        public QuoteCmd(String clientOrderNo, String currency, List<LineCmd> lines, String memberNo,
                String activityMode, List<String> activityNos, String couponNo, ManualCmd manual) {
            this(clientOrderNo, currency, lines, memberNo, activityMode, activityNos, couponNo, manual, null);
        }
    }

    /** @param token 认领时收银机给的令牌 */
    record HoldCmd(String holdNo, String token) {}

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
     * @param holdNo             来自哪张挂单；普通柜台单为空
     */
    record QuoteView(String quoteNo, String status, String expiresAt, String confirmationDigest, String currency,
            String clientOrderNo, String memberNo, List<LineView> lines, List<DiscountView> discounts,
            List<UnavailableView> unavailable, Totals totals, String storeOrderNo, String holdNo) {}

    /**
     * @param listPriceMinor 门店现价（自订行为空）
     * @param unitPriceMinor 成交单价；与现价不同就是改过价
     * @param discountMinor  这一行分到的优惠合计；{@code payableMinor = amountMinor - discountMinor}
     * @param heldUnitPriceMinor 挂单时的单价，与 {@code listPriceMinor} 不同就是之后门店改过价；不是挂单来的为空
     */
    record LineView(int lineNo, String kind, String skuNo, String name, int quantity, Long listPriceMinor,
            long unitPriceMinor, long amountMinor, long discountMinor, long payableMinor, String taxType,
            String storeItemNo, Long heldUnitPriceMinor) {
        public LineView(int lineNo, String kind, String skuNo, String name, int quantity, Long listPriceMinor,
                long unitPriceMinor, long amountMinor, long discountMinor, long payableMinor, String taxType,
                String storeItemNo) {
            this(lineNo, kind, skuNo, name, quantity, listPriceMinor, unitPriceMinor, amountMinor, discountMinor,
                    payableMinor, taxType, storeItemNo, null);
        }
    }

    /** @param refNo 活动号 / 等级编码 / 券号；人工优惠为空 */
    record DiscountView(String kind, String refNo, String name, long amountMinor) {}

    /**
     * 没用上的活动、券，给收银员看。自动带出时没用上的是 {@link #REASON_EXCLUSIVE}；
     * 会员没有顾客账号、点名的用不了是 {@link #REASON_MEMBER_ACCOUNT_REQUIRED}
     */
    record UnavailableView(String kind, String refNo, String reason) {}

    record Totals(long goodsMinor, long discountMinor, long receivableMinor) {}
}
