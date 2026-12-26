package ai.neargo.shop.reportbridge;

import ai.neargo.shop.common.StoreMarkets;
import ai.neargo.shop.spi.pay.MarketPort;
import org.springframework.stereotype.Component;

/** 工作台、跨店与日报的金额是什么币种：跟主体的市场走，主体没填市场按部署默认。门店没有自己的市场，同一主体的店都一样。 */
@Component
public class ReportCurrency {

    private final StoreMarkets markets;
    private final MarketPort currencies;

    public ReportCurrency(StoreMarkets markets, MarketPort currencies) {
        this.markets = markets;
        this.currencies = currencies;
    }

    public String of(String entityNo) {
        String market = markets.ofEntity(entityNo);
        // 只有台湾主数据的部署，问哪个市场都给台湾那条，所以核对市场码
        return currencies.find(market).filter(m -> market.equalsIgnoreCase(m.market()))
                .map(MarketPort.MarketBrief::currency).orElse("CNY");
    }
}
