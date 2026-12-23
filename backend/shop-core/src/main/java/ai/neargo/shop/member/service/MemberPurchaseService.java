package ai.neargo.shop.member.service;

import ai.neargo.shop.common.PageData;
import ai.neargo.shop.member.dto.MemberVOs.MemberOrderVO;

/** 会员与订单对着看的两件事：一个会员买过什么；有多少买家没绑手机、因此没计进会员。 */
public interface MemberPurchaseService {

    /**
     * 一个会员的消费记录，新的在前。没注册账号的会员没有订单，返回空页。
     *
     * @param storeNo 给了就只看这家店的单，且会员必须是这家店的人；为空 = 全主体
     */
    PageData<MemberOrderVO> orders(String entityNo, String storeNo, String memberNo, long page, long size);

    /** 成交过、但没绑手机号的买家数。没有手机号就没有人档，进不了会员 */
    int unlinkedBuyers(String entityNo, String storeNo);
}
