package ai.neargo.shop.spi.trade;

import ai.neargo.shop.spi.trade.IndustryStoreOrderPort.CreateCommand;
import ai.neargo.shop.spi.trade.IndustryStoreOrderPort.View;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.service.annotation.PostExchange;

/** 订单改造 V2：独立部署的行业服务经内部接口建门店订单、查状态（单号放请求体） */
public interface IndustryStoreOrderInternalApi {
    String ROOT = "/internal/trade/store-orders";

    record Reference(String entityNo, String storeNo, String storeOrderNo) { }

    @PostExchange(ROOT) View create(@RequestBody CreateCommand command);

    @PostExchange(ROOT + "/get") View get(@RequestBody Reference request);
}
