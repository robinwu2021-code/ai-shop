package ai.neargo.shop.food.foodclient;

import ai.neargo.shop.common.PageData;
import ai.neargo.shop.food.dto.BusinessReturnContracts.CancelReq;
import ai.neargo.shop.food.dto.BusinessReturnContracts.CreateReq;
import ai.neargo.shop.food.dto.BusinessReturnContracts.CustomerApplyReq;
import ai.neargo.shop.food.dto.BusinessReturnContracts.CustomerReturnVO;
import ai.neargo.shop.food.dto.BusinessReturnContracts.ListReq;
import ai.neargo.shop.food.dto.BusinessReturnContracts.RejectReq;
import ai.neargo.shop.food.dto.BusinessReturnContracts.ReturnSummaryVO;
import ai.neargo.shop.food.dto.BusinessReturnContracts.ReturnVO;
import ai.neargo.shop.food.dto.BusinessReturnContracts.ShortageFact;
import ai.neargo.shop.food.dto.CartAccess;
import ai.neargo.shop.food.policy.BusinessReturnFailures;
import ai.neargo.shop.food.service.BusinessReturnService;
import ai.neargo.shop.food.spi.BusinessReturnInternalApi;
import ai.neargo.shop.svc.ServiceName;
import ai.neargo.svc.client.ServiceCallException;
import ai.neargo.svc.client.ServiceCalls;
import java.util.function.Supplier;

/** Protocol adapter forwards the original business key and preserves source/quantity conflicts. */
public class RemoteBusinessReturnService implements BusinessReturnService {
    private final BusinessReturnInternalApi api;
    public RemoteBusinessReturnService(BusinessReturnInternalApi api) { this.api=api; }
    @Override public ReturnVO create(String entity,String store,String actor,String batch,CreateReq request,String key) {
        return invoke(() -> api.create(new BusinessReturnInternalApi.CreateCommand(entity,store,actor,batch,request,key)));
    }
    @Override public ReturnVO get(String entity,String store,String number) {
        return invoke(() -> api.get(new BusinessReturnInternalApi.Lookup(entity,store,number)));
    }
    @Override public ReturnVO cancel(String entity,String store,String actor,String number,CancelReq request,String key) {
        return invoke(() -> api.cancel(new BusinessReturnInternalApi.CancelCommand(entity,store,actor,number,request,key)));
    }
    @Override public PageData<ReturnSummaryVO> list(String entity,String store,ListReq request) {
        return invoke(() -> api.list(new BusinessReturnInternalApi.ListQuery(entity,store,request)));
    }
    @Override public ReturnVO reject(String entity,String store,String actor,RejectReq request,String key) {
        return invoke(() -> api.reject(new BusinessReturnInternalApi.RejectCommand(entity,store,actor,request,key)));
    }
    @Override public void shortage(ShortageFact fact) {
        invoke(() -> { api.shortage(fact);return Boolean.TRUE; });
    }
    @Override public CustomerReturnVO customerApply(CartAccess access,CustomerApplyReq request,String key) {
        return invoke(() -> api.customerApply(new BusinessReturnInternalApi.CustomerApplyCommand(access,request,key)));
    }
    @Override public CustomerReturnVO customerGet(CartAccess access,String number) {
        return invoke(() -> api.customerGet(new BusinessReturnInternalApi.CustomerReference(access,number)));
    }
    @Override public CustomerReturnVO customerCancel(CartAccess access,String number,String key) {
        return invoke(() -> api.customerCancel(
                new BusinessReturnInternalApi.CustomerCancelCommand(access,number,key)));
    }
    static <T> T invoke(Supplier<T> call) {
        try {
            T result=ServiceCalls.call(ServiceName.FOOD,call);
            if (result==null) throw new IllegalStateException("Missing FOOD business return response");return result;
        } catch (ServiceCallException failure) {
            var known=BusinessReturnFailures.error(failure.statusCode());
            if (known!=null) throw known;
            throw failure;
        }
    }
}
