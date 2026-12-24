package ai.neargo.shop.food.service;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.food.dto.CartAccess;
import ai.neargo.shop.spi.trade.IndustryOrderPort.Command;
import ai.neargo.shop.spi.trade.PricingSourceFactsPort.Snapshot;
import ai.neargo.shop.food.dto.CancelDiningOrderReq;
import ai.neargo.shop.food.dto.CreateDiningOrderReq;
import ai.neargo.shop.food.dto.CreateStaffDiningOrderReq;
import ai.neargo.shop.food.dto.DiningOrderBatchVO;
import ai.neargo.shop.food.dto.DiningPlaceAuthority;

/** Original-key restaurant placement and source binding; core remains the order and payment owner. */
public interface DiningOrderService {
    /** Current-store staff placement does not authorize any debit or invent an anonymous customer. */
    default DiningOrderBatchVO staffPlace(String entity, String store, String actor,
            CreateStaffDiningOrderReq request, String key) {
        return staffPlace(entity, store, actor, request, key, DiningPlaceAuthority.NONE);
    }
    /** 报价带人工折扣时按 {@code authority} 放行；没有权限也没有授权单回 {@code BIZ_ROLE_FORBIDDEN}，后付单一律不收 */
    default DiningOrderBatchVO staffPlace(String entity, String store, String actor,
            CreateStaffDiningOrderReq request, String key, DiningPlaceAuthority authority) {
        throw BizException.of(ErrorCode.PRICING_OWNER_UNSUPPORTED);
    }
    /** Persists an original cancellation intention; absence or timeout is never proof of cancellation. */
    default DiningOrderBatchVO staffCancel(String entity, String store, String actor, String batchNo,
            CancelDiningOrderReq request, String key) {
        throw BizException.of(ErrorCode.PRICING_OWNER_UNSUPPORTED);
    }
    /** Frozen cancellation source only; never rechecks current menu, quota, stock, rules or taxes. */
    default Snapshot authorizeCancellation(Command command, String key, String fulfillment) {
        throw BizException.of(ErrorCode.PRICING_OWNER_UNSUPPORTED);
    }
    DiningOrderBatchVO customerPlace(String store, CartAccess access, CreateDiningOrderReq request, String key);
    DiningOrderBatchVO customerGet(CartAccess access, String batchNo);
    DiningOrderBatchVO staffGet(String entity, String store, String actor, String batchNo);
    /** Backend replay of this persisted source and original consent; no current login or fresh financial command. */
    DiningOrderBatchVO recoverOriginal(String entity, String store, String number);

    /**
     * 零售从来没有这张单：标成 {@code FAILED}，放限量、解锁购物车。零售有、还有请求在途、或批次已有结果时什么都不做。
     * 回批次是不是已经以没成单收场。
     */
    default boolean settleRejected(String entity, String store, String batchNo) {
        throw BizException.of(ErrorCode.RESOURCE_DEPENDENCY_UNAVAILABLE);
    }

    /** 马上补查这张预点单上结果不明的送单，不等恢复任务。还有请求在途的不碰；补查不出结果也不报错。 */
    default void recheckPlacement(String entity, String store, String checkNo) { }

    /** 待付的先付堂食批次在零售的状态（TDD-餐饮先付堂食 第 3a、5 步）。{@code retailStatus} 是零售订单状态原值。 */
    record UnpaidPrepay(String retailStatus, String paymentRootNo, String storeOrderNo) {
        /** 没付就关了：到期自动关单或被取消。 */
        public boolean closed() {
            return "CANCELLED".equals(retailStatus) || "CLOSED".equals(retailStatus);
        }

        /** 已付：顾客线上付、店员当面收都算（零售两条路最后都把订单置已付）。 */
        public boolean paid() {
            return "PAID".equals(retailStatus);
        }
    }

    /** 先付批次（堂食、自提）还是待付（BOUND、不挂预点单）就按原身份读一次零售，否则回 null；顾客自提已付的也回 null（由结帐单收尾）。只读，不写。 */
    default UnpaidPrepay unpaidPrepay(String entity, String store, String batchNo) {
        return null;
    }

    /**
     * 零售已关的先付堂食批次作废：BOUND → CANCELLED 并发 {@code DINING_ORDER_PLACED}（{@code action} 为
     * {@code EXPIRED} 或 {@code CANCELLED}），之后放限量、解锁车；回这次是否作废。
     */
    default boolean expirePrepaid(String entity, String store, String batchNo, String action) {
        return false;
    }

    /** 顾客撤掉自己没付的先付堂食单（第 3b 步）：先让零售取消，再取消结帐单、作废批次、放限量、解锁车。 */
    default DiningOrderBatchVO customerCancel(CartAccess access, String batchNo) {
        throw BizException.of(ErrorCode.PRICING_OWNER_UNSUPPORTED);
    }
}
