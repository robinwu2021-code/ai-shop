package ai.neargo.shop.food.channel.port;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.trade.IndustryStoreOrderInternalApi;
import ai.neargo.shop.spi.trade.IndustryStoreOrderPort;
import ai.neargo.shop.svc.ServiceName;
import ai.neargo.svc.client.ServiceCallException;
import ai.neargo.svc.client.ServiceCalls;
import java.util.List;
import java.util.function.Supplier;

/** 订单改造 V2：独立部署的餐饮结帐经核心内部接口建门店订单、查状态、取消；传输不重试，结帐单号就是幂等键 */
public class CoreIndustryStoreOrderPortImpl implements IndustryStoreOrderPort {
    private final Supplier<IndustryStoreOrderInternalApi> api;

    public CoreIndustryStoreOrderPortImpl(Supplier<IndustryStoreOrderInternalApi> api) { this.api = api; }

    @Override public View create(CreateCommand command) {
        var view = invoke(() -> api.get().create(command));
        if (!command.clientOrderNo().equals(view.clientOrderNo())) throw malformed();
        return view;
    }

    @Override public Quote quote(CreateCommand command) {
        var quote = call(() -> api.get().quote(command));
        if (quote == null || quote.totalMinor() < 0 || quote.goodsMinor() < quote.totalMinor()) throw malformed();
        return quote;
    }

    @Override public View get(String entityNo, String storeNo, String storeOrderNo) {
        var view = invoke(() -> api.get().get(new IndustryStoreOrderInternalApi.Reference(entityNo, storeNo, storeOrderNo)));
        if (!storeOrderNo.equals(view.storeOrderNo())) throw malformed();
        return view;
    }

    @Override public View cancel(String entityNo, String storeNo, String operatorNo, String storeOrderNo, String reason) {
        var view = invoke(() -> api.get().cancel(
                new IndustryStoreOrderInternalApi.Cancel(entityNo, storeNo, operatorNo, storeOrderNo, reason)));
        if (!storeOrderNo.equals(view.storeOrderNo())) throw malformed();
        return view;
    }

    @Override public List<Closing> closings(String entityNo, String storeNo, List<String> storeOrderNos) {
        var found = call(() -> api.get().closings(
                new IndustryStoreOrderInternalApi.Closings(entityNo, storeNo, storeOrderNos)));
        if (found == null) throw malformed();
        return found;
    }

    private static View invoke(Supplier<View> operation) {
        var value = call(operation);
        if (value == null || value.storeOrderNo() == null || value.status() == null || value.currency() == null
                || value.totalMinor() < 0 || value.paidMinor() < 0) throw malformed();
        return value;
    }

    private static <T> T call(Supplier<T> operation) {
        try {
            return ServiceCalls.call(ServiceName.PLATFORM, operation::get);
        } catch (ServiceCallException failure) {
            // 明确拒绝按错误码还原：结帐据此把桌台退回用餐中，而不是当成结果不明一直重试
            var refused = IndustryStoreOrderPort.refusal(failure.remoteErrorCode());
            if (refused.isPresent()) throw BizException.of(refused.get());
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
