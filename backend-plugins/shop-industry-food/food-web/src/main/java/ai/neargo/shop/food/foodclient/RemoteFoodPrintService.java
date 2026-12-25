package ai.neargo.shop.food.foodclient;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.food.dto.PrintFactVO;
import ai.neargo.shop.food.service.FoodPrintService;
import ai.neargo.shop.food.spi.FoodPrintFactsInternalApi;
import ai.neargo.shop.svc.ServiceName;
import ai.neargo.svc.client.ServiceCallException;
import ai.neargo.svc.client.ServiceCalls;

import ai.neargo.shop.spi.food.CheckChanged;
import ai.neargo.shop.spi.food.DiningServiceEvent;
import java.util.function.Supplier;
import java.math.BigDecimal;
import java.util.List;

/**
 * 独立部署时网关侧的餐饮打印（TDD-餐饮点餐事件与旁路 P2b·K2）：冻结与发就绪事件都在餐饮服务里做，这里只转过去。
 * 业务拒绝（没有正在收款的结帐单等）还原成同样的错误码；餐饮服务不通照原样抛，消费者据此交回发件箱重试。
 */
public class RemoteFoodPrintService implements FoodPrintService {
    private final FoodPrintFactsInternalApi api;

    public RemoteFoodPrintService(FoodPrintFactsInternalApi api) {
        this.api = api;
    }

    @Override
    public PrintFactVO preBill(String entityNo, String storeNo, String checkNo) {
        var result = call(() -> api.preBill(new FoodPrintFactsInternalApi.Check(entityNo, storeNo, checkNo)));
        if (result == null || result.factNo() == null) throw BizException.of(ErrorCode.CONFLICT);
        return result;
    }

    @Override
    public boolean freezeKitchen(String entityNo, String storeNo, String batchNo) {
        var result = call(() -> api.kitchen(new FoodPrintFactsInternalApi.Batch(entityNo, storeNo, batchNo)));
        return result != null && result.ready();
    }

    @Override
    public void freezeCheckout(String entityNo, String storeNo, String settlementNo) {
        call(() -> api.checkout(new FoodPrintFactsInternalApi.Settlement(entityNo, storeNo, settlementNo)));
    }

    @Override
    public void freezeTaskEvent(String entityNo, String storeNo, String eventNo, String taskNo, String action,
            BigDecimal qty, String reason) {
        call(() -> api.taskEvent(new FoodPrintFactsInternalApi.TaskEvent(entityNo, storeNo, eventNo, taskNo, action,
                qty, reason)));
    }

    @Override
    public void freezeFire(String entityNo, String storeNo, String eventNo, List<DiningServiceEvent.Fired> fired) {
        call(() -> api.fire(new FoodPrintFactsInternalApi.Fire(entityNo, storeNo, eventNo, fired)));
    }

    @Override
    public void freezeTransfer(String entityNo, String storeNo, String checkNo, String transferNo,
            List<String> fromTableNos, List<String> toTableNos) {
        call(() -> api.transfer(new FoodPrintFactsInternalApi.Transfer(entityNo, storeNo, checkNo, transferNo,
                fromTableNos, toTableNos)));
    }

    @Override
    public void freezeCombine(String entityNo, String storeNo, String checkNo, String operationNo,
            List<String> fromTableNos, List<String> toTableNos) {
        call(() -> api.combine(new FoodPrintFactsInternalApi.Transfer(entityNo, storeNo, checkNo, operationNo,
                fromTableNos, toTableNos)));
    }

    @Override
    public void freezeMoved(String entityNo, String storeNo, String action, String operationNo,
            CheckChanged.Moved moved) {
        call(() -> api.moved(new FoodPrintFactsInternalApi.Moved(entityNo, storeNo, action, operationNo, moved)));
    }

    @Override
    public void freezeBatchTransfer(String entityNo, String storeNo, List<String> batchNos, String transferNo,
            List<String> fromTableNos, List<String> toTableNos) {
        call(() -> api.transferBatches(new FoodPrintFactsInternalApi.BatchTransfer(entityNo, storeNo, batchNos,
                transferNo, fromTableNos, toTableNos)));
    }

    private static <T> T call(Supplier<T> request) {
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
}
