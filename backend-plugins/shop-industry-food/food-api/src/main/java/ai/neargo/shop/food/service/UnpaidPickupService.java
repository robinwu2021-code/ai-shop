package ai.neargo.shop.food.service;

import ai.neargo.shop.common.PageData;
import ai.neargo.shop.food.dto.UnpaidPickupVO;

/** 店员后付外带里没收到钱的（TDD-餐饮店员代下外带先付后付 §2.1）。 */
public interface UnpaidPickupService {
    /** 本店没收清的，不分营业日，新的在前；应收为 0 的不列，一页可能少于 {@code size}。 */
    PageData<UnpaidPickupVO> list(String entity, String store, String actor, int page, int size);

    /** 不收了。正在收款、收过钱、退菜没批完的拒绝；同一个 {@code key} 重送回第一次的结果。 */
    UnpaidPickupVO.Cancelled cancel(String entity, String store, String actor, String batchNo, long version,
            String reason, String key);
}
