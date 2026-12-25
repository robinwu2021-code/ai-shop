package ai.neargo.shop.food.channel.port;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.trade.IndustryTableFeeInternalApi;
import ai.neargo.shop.spi.trade.IndustryTableFeePort;
import ai.neargo.shop.svc.ServiceName;
import ai.neargo.svc.client.ServiceCallException;
import ai.neargo.svc.client.ServiceCalls;
import java.util.function.Supplier;

/** 独立部署的餐饮经核心内部接口算整桌附加费；只读 */
public class CoreIndustryTableFeePortImpl implements IndustryTableFeePort {
    private final Supplier<IndustryTableFeeInternalApi> api;

    public CoreIndustryTableFeePortImpl(Supplier<IndustryTableFeeInternalApi> api) { this.api = api; }

    @Override
    public Quote quote(Query query) {
        try {
            var quote = ServiceCalls.call(ServiceName.PLATFORM, () -> api.get().quote(query));
            // 少一项也不能当成不收
            if (quote == null || quote.fees() == null || quote.fees().size() != query.fees().size()
                    || quote.fees().stream().anyMatch(fee -> fee.amountMinor() < 0))
                throw BizException.of(ErrorCode.PRICING_OWNER_UNSUPPORTED);
            return quote;
        } catch (ServiceCallException failure) {
            ErrorCode code = switch (failure.statusCode()) {
                case 400 -> ErrorCode.BAD_REQUEST;
                case 404 -> ErrorCode.NOT_FOUND;
                case 409 -> ErrorCode.CONFLICT;
                case 503 -> ErrorCode.PRICING_OWNER_UNSUPPORTED;
                default -> null;
            };
            if (code != null) throw BizException.of(code);
            throw failure;
        }
    }
}
