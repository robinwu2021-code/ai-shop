package ai.neargo.shop.food.foodclient;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.food.dto.CartAccess;
import ai.neargo.shop.food.dto.TableBillVO;
import ai.neargo.shop.food.dto.TableContracts.TableAccessVO;
import ai.neargo.shop.food.dto.TableContracts.TableViewVO;
import ai.neargo.shop.food.service.FoodTableViewService;
import ai.neargo.shop.food.spi.FoodTableViewInternalApi;
import ai.neargo.shop.svc.ServiceName;
import ai.neargo.svc.client.ServiceCallException;
import ai.neargo.svc.client.ServiceCalls;

import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;

/** 独立部署时网关侧调餐饮核心的桌面同步接口；认出来的会话必须就是请求的那一条。 */
public class RemoteFoodTableViewService implements FoodTableViewService {
    private final FoodTableViewInternalApi api;

    public RemoteFoodTableViewService(FoodTableViewInternalApi api) {
        this.api = api;
    }

    @Override
    public TableAccessVO customerAccess(CartAccess access) {
        var result = call(() -> api.access(access));
        if (result == null || result.entityNo() == null || result.storeNo() == null
                || !Objects.equals(access.sessionNo(), result.sessionNo())) bad();
        return result;
    }

    @Override
    public TableViewVO customerView(CartAccess access) {
        var result = call(() -> api.view(access));
        if (result == null) bad();
        return result;
    }

    @Override
    public TableBillVO customerBill(CartAccess access) {
        var result = call(() -> api.bill(access));
        if (result == null || result.status() == null) bad();
        return result;
    }

    @Override
    public String checkOfBatch(String entity, String batchNo) {
        var result = call(() -> api.checkOfBatch(new FoodTableViewInternalApi.Batch(entity, batchNo)));
        if (result == null) bad();
        return result.checkNo();
    }

    @Override
    public String tableOfBatch(String entity, String batchNo) {
        var result = call(() -> api.tableOfBatch(new FoodTableViewInternalApi.Batch(entity, batchNo)));
        if (result == null) bad();
        return result.tableNo();
    }

    @Override
    public String fulfillmentOfBatch(String entity, String batchNo) {
        var result = call(() -> api.fulfillmentOfBatch(new FoodTableViewInternalApi.Batch(entity, batchNo)));
        if (result == null) bad();
        return result.fulfillment();
    }

    @Override
    public Set<String> prepayDiningTables(String entity, String store) {
        var result = call(() -> api.prepayDiningTables(new FoodTableViewInternalApi.Store(entity, store)));
        if (result == null) bad();
        return result;
    }

    private <T> T call(Supplier<T> request) {
        try {
            return ServiceCalls.call(ServiceName.FOOD, request);
        } catch (ServiceCallException failure) {
            ErrorCode code =
                    switch (failure.statusCode()) {
                        case 400 -> ErrorCode.BAD_REQUEST;
                        case 403 -> ErrorCode.FORBIDDEN;
                        case 404 -> ErrorCode.NOT_FOUND;
                        case 409 -> ErrorCode.CONFLICT;
                        default -> null;
                    };
            if (code != null) throw BizException.of(code);
            throw failure;
        }
    }

    private static void bad() {
        throw BizException.of(ErrorCode.CONFLICT);
    }
}
