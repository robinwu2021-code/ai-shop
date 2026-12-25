package ai.neargo.shop.beauty.service;

import ai.neargo.shop.beauty.dto.CreateItemProposalReq;
import ai.neargo.shop.beauty.dto.ItemProposalVO;

import java.util.List;

/**
 * 中途加项先请顾客确认（TDD-美业顾客自助付款与加项确认 §2.6）：店员发起，顾客同意后才占时段、排人、加到服务单。
 * 店员代确认走 {@link WorkOrderItemService#addItem}。必须在事务外调用。
 */
public interface ItemProposalService {
    /** 店员发起，10 分钟有效；只试排，不占时段。一张服务单同时只能有一条。 */
    ItemProposalVO create(String entityNo, String storeNo, String actorNo, CreateItemProposalReq request,
            String idempotencyKey);

    /** 店员收回；已经收回的照样回那一条，已有别的结果的冲突。 */
    ItemProposalVO withdraw(String entityNo, String storeNo, String actorNo, String proposalNo);

    /** 店员看这张服务单发起过的，从新到旧。 */
    List<ItemProposalVO> list(String entityNo, String storeNo, String actorNo, String workOrderNo);

    /**
     * 顾客同意：按现在的价格和排班再算，价格变了或时间变长就不加。已经加好的（包括店员代确认的）回那一条，不会加两次。
     * 只有本人、认领了的散客、没认领的散客扫过码的账号能同意；别人的与不存在一样。
     */
    ItemProposalVO confirm(String userNo, String proposalNo);

    /** 顾客不同意：原来的服务单不变。 */
    ItemProposalVO decline(String userNo, String proposalNo);
}
