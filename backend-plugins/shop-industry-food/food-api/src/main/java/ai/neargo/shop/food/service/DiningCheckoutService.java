package ai.neargo.shop.food.service;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.food.dto.CartAccess;
import ai.neargo.shop.food.dto.CreateDiningSettlementReq;
import ai.neargo.shop.food.dto.DiningCheckoutBenefit;
import ai.neargo.shop.food.dto.DiningCheckoutConfirm;
import ai.neargo.shop.food.dto.DiningCheckoutQuoteVO;
import ai.neargo.shop.food.dto.PayDiningSettlementReq;
import ai.neargo.shop.food.dto.DiningSettlementVersionReq;
import ai.neargo.shop.food.dto.DiningSettlementVO;
import java.time.Instant;

/** Single full-root checkout through original core payment and inventory owners. */
public interface DiningCheckoutService {
    DiningSettlementVO customerCreate(CartAccess access, String batchNo, CreateDiningSettlementReq request, String key);
    DiningSettlementVO customerGet(CartAccess access, String settlementNo);
    DiningSettlementVO customerPay(CartAccess access, String settlementNo, PayDiningSettlementReq request, String key);
    DiningSettlementVO customerQuery(CartAccess access, String settlementNo);
    DiningSettlementVO customerFinalize(CartAccess access, String settlementNo);
    DiningSettlementVO customerCancel(CartAccess access, String settlementNo, DiningSettlementVersionReq request);
    DiningSettlementVO staffGet(String entity, String store, String actor, String settlementNo);
    /**
     * 订单改造 V2：后付一桌结帐。冻结这桌已受理的后付批次（各批按核心的应收，已扣退菜），建一张门店订单
     * （{@code caller=FOOD}、{@code fulfillment=DINE_IN}），之后按 {@code storeOrderNo} 走通用收款；付清后结帐单 SETTLED、
     * 这桌 CLOSED，门店订单取消后结帐单 CANCELLED、这桌照常用餐。同一 {@code key} 重放回同一张结帐单。
     */
    default DiningSettlementVO staffCheckout(String entity, String store, String actor, String checkNo, String key) {
        return staffCheckout(entity, store, actor, checkNo, key, null, null);
    }

    /**
     * 同上，另带会员、活动、券（TDD-行业结账用活动和券 §2.3；空 = 都不用）。应收由零售算好冻结进结帐单，建门店订单时占用；
     * 用不上就整笔拒绝，这桌退回用餐中。这桌已在收款、这次选的又不一样，回 {@code CONFLICT}。
     *
     * @param confirm 店员确认过的应收与店长授权单，可空。应收算出来不一样回 {@code PRICE_CHANGED}、不落结帐单、这桌退回用餐中；
     *                已经在收款的不核对，直接回那一张
     */
    DiningSettlementVO staffCheckout(String entity, String store, String actor, String checkNo, String key,
            DiningCheckoutBenefit benefit, DiningCheckoutConfirm confirm);

    /** 结帐前试算：与结帐同一段算价，只读，不锁桌、不占活动名额和券。这桌已在结帐回 {@code CONFLICT}。 */
    DiningCheckoutQuoteVO staffQuote(String entity, String store, String actor, String checkNo,
            DiningCheckoutBenefit benefit);
    /**
     * 店员后付外带按批次结帐（TDD-餐饮店员代下外带先付后付 §2.1），返回同整桌结帐，{@code batchNo} 有值、{@code checkNo} 为空；
     * {@code confirm} 同整桌结帐。
     */
    DiningSettlementVO staffBatchCheckout(String entity, String store, String actor, String batchNo, long version,
            String key, DiningCheckoutBenefit benefit, DiningCheckoutConfirm confirm);

    /** 店员后付外带结帐前试算：与按批次结帐同一段算价，只读，不锁批次、不占券。已在收款、收清或作废回 {@code CONFLICT}。 */
    DiningCheckoutQuoteVO staffBatchQuote(String entity, String store, String actor, String batchNo, long version,
            DiningCheckoutBenefit benefit);
    /**
     * 店员取消一分钱都没收过的后付结帐（TDD-餐饮服务员取消结帐），整桌与外带都行：零售作废还开着的收款码并取消门店订单，
     * 结帐单 CANCELLED，桌台回到用餐中。收过钱（退掉的也算）、刷卡处理中、付款结果不明的拒绝，什么都不动。已取消的原样返回。
     */
    default DiningSettlementVO staffCancel(String entity, String store, String actor, String settlementNo,
            long version, String reason) {
        throw BizException.of(ErrorCode.PRICING_OWNER_UNSUPPORTED);
    }

    /** Backend replay of this persisted source and original consent; no current login or fresh financial command. */
    DiningSettlementVO recoverOriginal(String entity, String store, String number);

    /** 顾客这张零售订单最近一张没取消的结帐单；没有回空。归属由调用方核过。 */
    default String openSettlementNo(String entity, String store, String buyerNo, String paymentRootNo) {
        return null;
    }

    /** 先付单在零售的付款截止；没有绑定零售订单、或这时读不到都回空。归属由调用方核过。 */
    default Instant payDeadline(String entity, String store, String batchNo) {
        return null;
    }

    /** 零售订单没付就关了：取消这张零售订单名下还在冻结或收款中的顾客结帐单，不再被恢复反复领取；回取消张数。 */
    default int cancelClosedUnpaid(String entity, String store, String paymentRootNo) {
        return 0;
    }

    /**
     * 先付堂食、自提已在零售付清（店员当面收、或顾客扫店员出的码；第 5 步）：取消顾客还没开始付的结帐单，受理批次、关车。
     * 零售已付由调用方读过；已受理的直接返回。回 {@code false} = 这次不受理：顾客自己下的自提单是线上付的
     * （由结帐单收尾），或当面收清了但库存还没确认（下一轮再来）。
     */
    default boolean acceptPaidPrepay(String entity, String store, String batchNo, String paymentRootNo,
            String storeOrderNo) {
        return false;
    }
}
