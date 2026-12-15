package ai.neargo.shop.food.foodclient;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.food.dto.CheckTenderVO;
import ai.neargo.shop.food.service.DiningTenderService;
import ai.neargo.shop.food.spi.DiningTenderInternalApi;
import ai.neargo.shop.svc.ServiceName;
import ai.neargo.svc.client.ServiceCallException;
import ai.neargo.svc.client.ServiceCalls;
import java.util.function.Supplier;

/** Read-only check bill; transport never retries or invents a result. */
public class RemoteDiningTenderService implements DiningTenderService {
    private final DiningTenderInternalApi api;

    public RemoteDiningTenderService(DiningTenderInternalApi api) { this.api = api; }

    @Override public CheckTenderVO staffTender(String entity, String store, String actor, String checkNo) {
        var result = invoke(() -> api.staffTender(new DiningTenderInternalApi.View(entity, store, actor, checkNo)));
        if (result == null || !checkNo.equals(result.checkNo()) || result.orders() == null) throw malformed();
        return result;
    }

    private static <T> T invoke(Supplier<T> operation) {
        try {
            return ServiceCalls.call(ServiceName.FOOD, operation::get);
        } catch (ServiceCallException failure) {
            ErrorCode code = switch (failure.statusCode()) {
                case 400 -> ErrorCode.BAD_REQUEST; case 403 -> ErrorCode.FORBIDDEN; case 404 -> ErrorCode.NOT_FOUND;
                case 409 -> ErrorCode.CONFLICT; case 503 -> ErrorCode.PRICING_OWNER_UNSUPPORTED; default -> null;
            };
            if (code != null) throw BizException.of(code);
            throw failure;
        }
    }

    private static BizException malformed() { return BizException.of(ErrorCode.PRICING_OWNER_UNSUPPORTED); }
}
