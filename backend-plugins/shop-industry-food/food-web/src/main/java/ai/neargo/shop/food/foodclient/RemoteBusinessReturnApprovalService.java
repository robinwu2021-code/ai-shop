package ai.neargo.shop.food.foodclient;

import ai.neargo.shop.food.service.FoodMaintenanceService.Report;

import ai.neargo.shop.food.dto.BusinessReturnApprovalContracts.ApprovalVO;
import ai.neargo.shop.food.dto.BusinessReturnApprovalContracts.ApproveReq;
import ai.neargo.shop.food.dto.BusinessReturnApprovalContracts.ReplacementReq;
import ai.neargo.shop.food.service.BusinessReturnApprovalService;
import ai.neargo.shop.food.spi.BusinessReturnApprovalInternalApi;

public class RemoteBusinessReturnApprovalService implements BusinessReturnApprovalService {
    private final BusinessReturnApprovalInternalApi api;

    public RemoteBusinessReturnApprovalService(BusinessReturnApprovalInternalApi api) {
        this.api = api;
    }

    public ApprovalVO approve(String e, String s, String a, String n, ApproveReq r, String k) {
        return RemoteBusinessReturnService.invoke(
                () -> api.approve(new BusinessReturnApprovalInternalApi.Approve(e, s, a, n, r, k)));
    }

    public ApprovalVO get(String e, String s, String a, String n) {
        return RemoteBusinessReturnService.invoke(
                () -> api.get(new BusinessReturnApprovalInternalApi.Query(e, s, a, n)));
    }

    public ApprovalVO linkReplacement(
            String e, String s, String a, String n, ReplacementReq r, String k) {
        return RemoteBusinessReturnService.invoke(
                () ->
                        api.replacement(
                                new BusinessReturnApprovalInternalApi.Replacement(
                                        e, s, a, n, r, k)));
    }

    public ApprovalVO retryRefund(String e, String s, String a, String n, String k) {
        return RemoteBusinessReturnService.invoke(
                () -> api.retryRefund(new BusinessReturnApprovalInternalApi.Retry(e, s, a, n, k)));
    }

    public Report recover(int limit) {
        throw new UnsupportedOperationException("Only original FOOD host performs recovery");
    }
}
