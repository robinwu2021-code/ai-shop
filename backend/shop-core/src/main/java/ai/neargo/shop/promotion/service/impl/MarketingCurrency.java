package ai.neargo.shop.promotion.service.impl;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.StoreMarkets;
import ai.neargo.shop.promotion.entity.PmtActivity;
import ai.neargo.shop.spi.pay.MarketPort;
import org.springframework.stereotype.Component;

/**
 * 一家主体的券和活动按什么币种算，<b>只在这里换算</b>。
 *
 * <p>金额是商家按自己店里的钱填的，所以币种跟着主体的市场走，不由端上传。
 * 平台券没有主体，按部署默认市场。
 */
@Component
public class MarketingCurrency {

    private final StoreMarkets markets;
    private final MarketPort currencies;

    MarketingCurrency(StoreMarkets markets, MarketPort currencies) {
        this.markets = markets;
        this.currencies = currencies;
    }

    public String of(String entityNo) {
        String market = PmtActivity.PLATFORM_ENTITY.equals(entityNo) ? markets.platform() : markets.ofEntity(entityNo);
        return currencies.find(market).map(MarketPort.MarketBrief::currency)
                .orElseThrow(() -> BizException.of(ErrorCode.BAD_REQUEST));
    }
}
