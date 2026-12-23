package ai.neargo.shop.promotion.service;

import ai.neargo.shop.promotion.dto.GroupVOs.GroupBuyVO;
import ai.neargo.shop.promotion.dto.GroupVOs.JoinResultVO;

/** 开团与参团：买家发起、商家开团、旧版直接参团。 */
public interface GroupOpenService {

    /**
     * C 端发起团（C-GB-05）。商品必须已开放拼团 —— 团购价由商家在商品上配，
     * 用户只是把它「开出来」，不能自己定价。
     */
    GroupBuyVO createGroupBuy(CreateGroupBuyCommand cmd);

    /**
     * 商家开团。团购价与起团人数都来自**商品上已配好的拼团设置** ——
     * 商家不能在开团这一步临时定价，否则同一件货会有两个价，而 C 端已经看到过旧的那个。
     */
    GroupBuyVO createMerchantGroup(String merchantNo, String goodsNo, String activityNo, String pickupNo);

    JoinResultVO join(String groupNo);

    /**
     * @param neighborAddress 勾了「送到我家」时的完整地址；为空表示走常规自提点
     */
    record CreateGroupBuyCommand(String goodsNo, String pickupNo,
                                 String neighborAddress, String neighborTimeSlot) {
    }
}
