package ai.neargo.shop.food.service;

import ai.neargo.shop.food.dto.CheckRegroupContracts.CheckMergeVO;
import ai.neargo.shop.food.dto.CheckRegroupContracts.LineSplitVO;
import ai.neargo.shop.food.dto.CheckRegroupContracts.MergeReq;
import ai.neargo.shop.food.dto.CheckRegroupContracts.SplitReq;

/** 后付堂食的两桌合并、按份拆给别桌（TDD-餐饮赠菜合并与按份拆）。 */
public interface CheckRegroupService {
    CheckMergeVO merge(String entity, String store, String actor, MergeReq request, String key);

    LineSplitVO split(String entity, String store, String actor, SplitReq request, String key);
}
