package ai.neargo.shop.spi.trade;

import ai.neargo.shop.spi.trade.IndustryStoreOrderPort.CreateCommand;
import ai.neargo.shop.spi.trade.IndustryStoreOrderPort.Quote;
import ai.neargo.shop.spi.trade.IndustryStoreOrderPort.View;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.service.annotation.PostExchange;

/** 订单改造 V2：独立部署的行业服务经内部接口建门店订单、查状态、取消未付的单（单号放请求体） */
public interface IndustryStoreOrderInternalApi {
    String ROOT = "/internal/trade/store-orders";

    record Reference(String entityNo, String storeNo, String storeOrderNo) { }

    record Cancel(String entityNo, String storeNo, String operatorNo, String storeOrderNo, String reason) { }

    @PostExchange(ROOT) View create(@RequestBody CreateCommand command);

    /** 只读试算，见 {@link IndustryStoreOrderPort#quote} */
    @PostExchange(ROOT + "/quote") Quote quote(@RequestBody CreateCommand command);

    @PostExchange(ROOT + "/get") View get(@RequestBody Reference request);

    @PostExchange(ROOT + "/cancel") View cancel(@RequestBody Cancel request);
}
