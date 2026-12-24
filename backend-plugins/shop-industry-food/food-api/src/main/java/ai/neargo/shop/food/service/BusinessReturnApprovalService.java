package ai.neargo.shop.food.service;

import ai.neargo.shop.food.dto.BusinessReturnApprovalContracts.ApprovalVO;
import ai.neargo.shop.food.dto.BusinessReturnApprovalContracts.ApproveReq;
import ai.neargo.shop.food.dto.BusinessReturnApprovalContracts.ReplacementReq;

public interface BusinessReturnApprovalService {
    ApprovalVO approve(
            String entity,
            String store,
            String actor,
            String returnNo,
            ApproveReq request,
            String key);

    /** 只看停在哪、退款结果如何；不会接着停菜、放库存或发起退款。 */
    ApprovalVO get(String entity, String store, String actor, String returnNo);

    ApprovalVO linkReplacement(
            String entity,
            String store,
            String actor,
            String returnNo,
            ReplacementReq request,
            String key);

    /** 付过钱的退菜补退没退成的部分；已经退完或还在处理的回现状，不再发起。 */
    ApprovalVO retryRefund(String entity, String store, String actor, String returnNo, String key);

    FoodMaintenanceService.Report recover(int limit);
}
