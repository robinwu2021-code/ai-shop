package ai.neargo.shop.food.channel.port;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.trade.IndustryOrderRefundInternalApi;
import ai.neargo.shop.spi.trade.IndustryOrderRefundInternalApi.Reference;
import ai.neargo.shop.spi.trade.IndustryOrderRefundInternalApi.StockRelease;
import ai.neargo.shop.spi.trade.IndustryOrderRefundInternalApi.Waiver;
import ai.neargo.shop.spi.trade.IndustryOrderRefundPort;
import ai.neargo.shop.svc.ServiceName;
import ai.neargo.svc.client.ServiceCallException;
import ai.neargo.svc.client.ServiceCalls;
import java.util.List;
import java.util.function.Supplier;

/** 独立部署的餐饮经核心内部接口退款；传输不重试，结果不明由补做按同一请求键再问 */
public class CoreIndustryOrderRefundPortImpl implements IndustryOrderRefundPort {
    private final Supplier<IndustryOrderRefundInternalApi> api;

    public CoreIndustryOrderRefundPortImpl(Supplier<IndustryOrderRefundInternalApi> api) { this.api = api; }

    @Override
    public List<Item> items(String entityNo, String storeNo, String storeOrderNo) {
        return invoke(() -> api.get().items(new Reference(entityNo, storeNo, storeOrderNo, null)));
    }

    @Override
    public View preview(Command command) { return invoke(() -> api.get().preview(command)); }

    @Override
    public View refund(Command command) { return invoke(() -> api.get().refund(command)); }

    @Override
    public View get(String entityNo, String storeNo, String storeOrderNo, String refundNo) {
        return invoke(() -> api.get().get(new Reference(entityNo, storeNo, storeOrderNo, refundNo)));
    }

    @Override
    public void releaseStock(String entityNo, String storeNo, String orderNo, String operationNo,
            List<Release> releases) {
        invoke(() -> {
            api.get().releaseStock(new StockRelease(entityNo, storeNo, orderNo, operationNo, releases));
            return true;
        });
    }

    @Override
    public void waive(String entityNo, String storeNo, String orderNo, String operatorNo, List<Release> waived) {
        invoke(() -> {
            api.get().waive(new Waiver(entityNo, storeNo, orderNo, operatorNo, waived));
            return true;
        });
    }

    private static <T> T invoke(Supplier<T> operation) {
        try {
            return ServiceCalls.call(ServiceName.PLATFORM, operation);
        } catch (ServiceCallException failure) {
            throw switch (failure.statusCode()) {
                case 400 -> BizException.of(ErrorCode.BAD_REQUEST);
                case 403 -> BizException.of(ErrorCode.FORBIDDEN);
                case 404 -> BizException.of(ErrorCode.NOT_FOUND);
                case 409 -> BizException.of(ErrorCode.CONFLICT);
                case 503 -> BizException.of(ErrorCode.PRICING_OWNER_UNSUPPORTED);
                default -> failure;
            };
        }
    }
}
