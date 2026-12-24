package ai.neargo.shop.food.foodclient;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.PageData;
import ai.neargo.shop.food.dto.UnpaidPickupVO;
import ai.neargo.shop.food.service.UnpaidPickupService;
import ai.neargo.shop.food.spi.UnpaidPickupInternalApi;
import ai.neargo.shop.svc.ServiceName;
import ai.neargo.svc.client.ServiceCallException;
import ai.neargo.svc.client.ServiceCalls;
import java.util.function.Supplier;

public class RemoteUnpaidPickupService implements UnpaidPickupService {
    private final UnpaidPickupInternalApi api;

    public RemoteUnpaidPickupService(UnpaidPickupInternalApi api) {
        this.api = api;
    }

    @Override
    public PageData<UnpaidPickupVO> list(String entity, String store, String actor, int page, int size) {
        return invoke(() -> api.list(new UnpaidPickupInternalApi.Page(entity, store, actor, page, size)));
    }

    @Override
    public UnpaidPickupVO.Cancelled cancel(String entity, String store, String actor, String batchNo, long version,
            String reason, String key) {
        return invoke(() -> api.cancel(new UnpaidPickupInternalApi.Cancel(entity, store, actor, batchNo, version,
                reason, key)));
    }

    private static <T> T invoke(Supplier<T> call) {
        try {
            return ServiceCalls.call(ServiceName.FOOD, call);
        } catch (ServiceCallException failure) {
            throw switch (failure.statusCode()) {
                case 400 -> BizException.of(ErrorCode.BAD_REQUEST);
                case 404 -> BizException.of(ErrorCode.NOT_FOUND);
                case 409 -> BizException.of(ErrorCode.CONFLICT);
                case 423 -> BizException.of(ErrorCode.FOOD_RETURN_PENDING);
                case 503 -> BizException.of(ErrorCode.PRICING_OWNER_UNSUPPORTED);
                default -> failure;
            };
        }
    }
}
