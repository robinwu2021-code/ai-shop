package ai.neargo.shop.beauty.service;

import ai.neargo.shop.beauty.dto.RedeemedWorkOrderVO;
import ai.neargo.shop.beauty.dto.WorkOrderPassVO;

/**
 * 服务单码：没认领的散客、帮忙付的人扫了就能看并付这一张（TDD-美业顾客自助付款与加项确认 §2.5）。
 * 不改服务单归谁。必须在事务外调用。
 */
public interface WorkOrderPassService {
    /** 店员出一张，5 分钟内有效；没用过的旧码作废。门店没开自己付、已关单的回 10409。 */
    WorkOrderPassVO issue(String entityNo, String storeNo, String actorNo, String workOrderNo);

    /** 店员收回：没用过的作废，扫过的也不能再看。 */
    void revoke(String entityNo, String storeNo, String actorNo, String workOrderNo);

    /** 顾客兑换；同一账号可以重复兑换。写错、过期、别人用过、收回、已关单都回 10404，不说是哪一种。 */
    RedeemedWorkOrderVO redeem(String userNo, String code);
}
