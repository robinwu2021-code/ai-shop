package ai.neargo.shop.storedvalue.service;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.CashStepPolicy;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.StoreMarkets;
import ai.neargo.shop.spi.pay.MarketPort;
import org.springframework.stereotype.Component;

/** 一家店的储值按什么币种算：跟着门店市场走，不由端上传。 */
@Component
public class StoredValueCurrency {

    private final StoreMarkets markets;
    private final MarketPort currencies;

    StoredValueCurrency(StoreMarkets markets, MarketPort currencies) {
        this.markets = markets;
        this.currencies = currencies;
    }

    public Money of(String storeNo) {
        return currencies.find(markets.of(storeNo)).map(m -> new Money(m.currency(), m.currencyScale()))
                .orElseThrow(() -> BizException.of(ErrorCode.BAD_REQUEST));
    }

    public record Money(String currency, int scale) {

        /** 台币没有角分：收和付都要是整元 */
        public void requireWhole(long amount) {
            if (!CashStepPolicy.onStep(amount, currency, scale)) {
                throw BizException.of(ErrorCode.SV_WHOLE_UNIT_REQUIRED);
            }
        }
    }
}
