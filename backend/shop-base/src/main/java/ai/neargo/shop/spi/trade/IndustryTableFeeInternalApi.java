package ai.neargo.shop.spi.trade;

import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.service.annotation.PostExchange;

/** 独立部署的行业服务经内部接口算整桌附加费，见 {@link IndustryTableFeePort} */
public interface IndustryTableFeeInternalApi {
    String QUOTE = "/internal/trade/table-fee/quote";

    @PostExchange(QUOTE) IndustryTableFeePort.Quote quote(@RequestBody IndustryTableFeePort.Query query);
}
