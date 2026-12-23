package ai.neargo.shop.food.foodclient;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.event.outbox.OutboxEnvelope;
import ai.neargo.shop.food.dto.CartAccess;
import ai.neargo.shop.food.dto.NoticeContracts.AckReq;
import ai.neargo.shop.food.dto.NoticeContracts.NoticeVO;
import ai.neargo.shop.food.dto.NoticeContracts.RuleReq;
import ai.neargo.shop.food.dto.NoticeContracts.RuleVO;
import ai.neargo.shop.food.dto.ServiceCallContracts.CallReq;
import ai.neargo.shop.food.dto.ServiceCallContracts.CallVO;
import ai.neargo.shop.food.service.FoodNoticeService;
import ai.neargo.shop.food.service.FoodServiceCallService;
import ai.neargo.shop.food.spi.FoodNoticeInternalApi;
import ai.neargo.shop.svc.ServiceName;
import ai.neargo.svc.client.ServiceCallException;
import ai.neargo.svc.client.ServiceCalls;

import java.util.List;
import java.util.function.Supplier;

/**
 * 独立部署时网关侧的门店通知与顾客叫人，都转给餐饮服务。业务拒绝还原成同样的错误码；
 * 餐饮服务不通照原样抛：消费者据此交回发件箱重试，事件不丢。
 */
public class RemoteFoodNoticeService implements FoodNoticeService, FoodServiceCallService {
    private final FoodNoticeInternalApi api;

    public RemoteFoodNoticeService(FoodNoticeInternalApi api) {
        this.api = api;
    }

    @Override
    public List<RuleVO> rules(String entityNo, String storeNo) {
        return call(() -> api.rules(new FoodNoticeInternalApi.Store(entityNo, storeNo)));
    }

    @Override
    public RuleVO saveRule(String entityNo, String storeNo, String actor, RuleReq req) {
        return call(() -> api.saveRule(new FoodNoticeInternalApi.RuleSave(entityNo, storeNo, actor, req)));
    }

    @Override
    public List<NoticeVO> claim(String entityNo, String storeNo, String actor, String deviceNo) {
        return call(() -> api.claim(new FoodNoticeInternalApi.Claim(entityNo, storeNo, actor, deviceNo)));
    }

    @Override
    public NoticeVO acknowledge(String entityNo, String storeNo, String actor, AckReq req) {
        return call(() -> api.acknowledge(new FoodNoticeInternalApi.Acknowledge(entityNo, storeNo, actor, req)));
    }

    @Override
    public int ingest(OutboxEnvelope event) {
        return call(() -> api.ingest(event)).count();
    }

    @Override
    public int expire(int limit) {
        return call(() -> api.expire(new FoodNoticeInternalApi.Limit(limit))).count();
    }

    @Override
    public CallVO call(CartAccess access, CallReq request) {
        return call(() -> api.call(new FoodNoticeInternalApi.Call(access, request)));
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
