package ai.neargo.shop.food.service;

import ai.neargo.shop.common.PageData;
import ai.neargo.shop.food.dto.CheckGiftContracts.GiftReq;
import ai.neargo.shop.food.dto.CheckGiftContracts.GiftResultVO;
import ai.neargo.shop.food.dto.CheckGiftContracts.GiftVO;
import ai.neargo.shop.food.dto.CheckGiftContracts.ListReq;
import ai.neargo.shop.food.dto.CheckGiftContracts.RevokeReq;

/** 后付堂食结帐前把已点的菜改成赠送、撤销（TDD-餐饮赠菜合并与按份拆）。 */
public interface CheckGiftService {
    /** @param requesterNo 要核销授权单的员工号；为空表示入口已核过操作人自己有改价权限 */
    GiftResultVO gift(String entity, String store, String actor, GiftReq request, String requesterNo, String key);

    /** @param requesterNo 同 {@link #gift} */
    GiftResultVO revoke(String entity, String store, String actor, RevokeReq request, String requesterNo, String key);

    PageData<GiftVO> list(String entity, String store, String actor, ListReq query);
}
