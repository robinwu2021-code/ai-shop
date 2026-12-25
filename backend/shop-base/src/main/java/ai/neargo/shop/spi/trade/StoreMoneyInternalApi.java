package ai.neargo.shop.spi.trade;

import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.service.annotation.PostExchange;

/** 独立部署的行业服务经内部接口查门店收款合计，见 {@link StoreMoneyPort} */
public interface StoreMoneyInternalApi {
    String SUMMARY = "/internal/trade/store-money/summary";

    @PostExchange(SUMMARY) StoreMoneyPort.Money summary(@RequestBody StoreMoneyPort.Query query);
}
