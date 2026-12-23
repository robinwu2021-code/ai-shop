package ai.neargo.shop.food.foodclient;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.PageData;
import ai.neargo.shop.food.dto.CheckGiftContracts.GiftReq;
import ai.neargo.shop.food.dto.CheckGiftContracts.GiftResultVO;
import ai.neargo.shop.food.dto.CheckGiftContracts.GiftVO;
import ai.neargo.shop.food.dto.CheckGiftContracts.ListReq;
import ai.neargo.shop.food.dto.CheckGiftContracts.RevokeReq;
import ai.neargo.shop.food.service.CheckGiftService;
import ai.neargo.shop.food.spi.CheckGiftInternalApi;
import ai.neargo.shop.svc.ServiceName;
import ai.neargo.svc.client.ServiceCallException;
import ai.neargo.svc.client.ServiceCalls;
import java.util.Arrays;
import java.util.function.Supplier;

/** 独立部署时转发赠菜；餐饮侧用响应头带回错误码名字，店员看到的与合并部署一致。 */
public class RemoteCheckGiftService implements CheckGiftService {
    private final CheckGiftInternalApi api;

    public RemoteCheckGiftService(CheckGiftInternalApi api) {
        this.api = api;
    }

    @Override
    public GiftResultVO gift(String entity, String store, String actor, GiftReq request, String requesterNo,
            String key) {
        return invoke(() -> api.gift(new CheckGiftInternalApi.Gift(entity, store, actor, requesterNo, key, request)));
    }

    @Override
    public GiftResultVO revoke(String entity, String store, String actor, RevokeReq request, String requesterNo,
            String key) {
        return invoke(() -> api.revoke(
                new CheckGiftInternalApi.Revoke(entity, store, actor, requesterNo, key, request)));
    }

    @Override
    public PageData<GiftVO> list(String entity, String store, String actor, ListReq query) {
        return invoke(() -> api.list(new CheckGiftInternalApi.Query(entity, store, actor, query)));
    }

    private static <T> T invoke(Supplier<T> call) {
        try {
            var result = ServiceCalls.call(ServiceName.FOOD, call);
            if (result == null) throw new IllegalStateException("Invalid FOOD gift receipt");
            return result;
        } catch (ServiceCallException failure) {
            throw Arrays.stream(ErrorCode.values()).filter(c -> c.name().equals(failure.remoteErrorCode())).findFirst()
                    .<RuntimeException>map(BizException::of).orElse(failure);
        }
    }
}
