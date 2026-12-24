package ai.neargo.shop.beauty.service.impl;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ai.neargo.shop.spi.pay.MarketPort;
import ai.neargo.shop.spi.user.MerchantQueryPort;
import java.util.Optional;
import org.springframework.beans.factory.ObjectProvider;

/** 单元测试用的门店市场：主体都在台湾，时区台北。 */
public final class TaipeiMarket {
    private TaipeiMarket() { }

    public static StorePrices prices() {
        var merchants = mock(MerchantQueryPort.class);
        when(merchants.marketOf(any())).thenReturn("TW");
        var markets = mock(MarketPort.class);
        when(markets.find("TW")).thenReturn(Optional.of(
                new MarketPort.MarketBrief("TW", "台灣", "TWD", 0, "Asia/Taipei", 1, true)));
        return new StorePrices(null, null, provider(merchants), provider(markets));
    }

    @SuppressWarnings("unchecked")
    private static <T> ObjectProvider<T> provider(T value) {
        ObjectProvider<T> provider = mock(ObjectProvider.class);
        when(provider.getObject()).thenReturn(value);
        return provider;
    }
}
