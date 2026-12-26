package ai.neargo.shop.food.channel.port;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.trade.StoreMoneyInternalApi;
import ai.neargo.shop.spi.trade.StoreMoneyPort;
import ai.neargo.shop.svc.ServiceName;
import ai.neargo.svc.client.ServiceCallException;
import ai.neargo.svc.client.ServiceCalls;
import java.util.function.Supplier;

/** 独立部署的餐饮经核心内部接口查门店收款合计；只读 */
public class CoreStoreMoneyPortImpl implements StoreMoneyPort {
    private final Supplier<StoreMoneyInternalApi> api;

    public CoreStoreMoneyPortImpl(Supplier<StoreMoneyInternalApi> api) { this.api = api; }

    @Override
    public Money summary(Query query) {
        try {
            var money = ServiceCalls.call(ServiceName.PLATFORM, () -> api.get().summary(query));
            // 没回内容不能当成没收过钱
            if (money == null) throw BizException.of(ErrorCode.PRICING_OWNER_UNSUPPORTED);
            return money;
        } catch (ServiceCallException failure) {
            throw switch (failure.statusCode()) {
                case 400 -> BizException.of(ErrorCode.BAD_REQUEST);
                case 404 -> BizException.of(ErrorCode.NOT_FOUND);
                default -> failure;
            };
        }
    }
}
