package ai.neargo.shop.food.service;

import ai.neargo.shop.food.dto.CheckRegroupContracts.CheckMergeVO;
import ai.neargo.shop.food.dto.CheckRegroupContracts.MergeReq;

/** 后付堂食的两桌合并（TDD-餐饮赠菜合并与按份拆）。 */
public interface CheckRegroupService {
    CheckMergeVO merge(String entity, String store, String actor, MergeReq request, String key);
}
