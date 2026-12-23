package ai.neargo.shop.promotion.service;

import ai.neargo.shop.promotion.dto.GroupVOs.GroupBuyVO;
import ai.neargo.shop.promotion.dto.GroupVOs.GroupPickupOrderVO;

import java.util.List;

/** 发起人的履约动作（E16）：看本团待取订单、签收整批、逐单核销。只有发起人能做。 */
public interface GroupPickupService {

    /** 本团待取订单。<b>作用域限本团</b>，且只有发起人能看 */
    List<GroupPickupOrderVO> groupPickupOrders(String groupNo);

    /** 批次签收：发起人确认整车货已到（必须在逐单核销之前） */
    GroupBuyVO confirmGroupBatch(String groupNo);

    /** 发起人核销本团某一单。核销码必须属于本团 */
    GroupPickupOrderVO verifyGroupPickup(String groupNo, String verifyCode);
}
