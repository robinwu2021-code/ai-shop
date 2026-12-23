package ai.neargo.shop;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ai.neargo.shop.common.CashSteps;
import ai.neargo.shop.spi.pay.MarketPort;
import java.util.List;

/** 与上线的市场配置一样：台币库里两位小数，收款只有整元；别的币种没有登记，不限步长 */
public final class CashStepsFixture {
    private CashStepsFixture() {}

    public static CashSteps taiwan() {
        var markets = mock(MarketPort.class);
        when(markets.all()).thenReturn(List.of(new MarketPort.MarketBrief("TW", "中国台湾", "TWD", 2, "Asia/Taipei", 1, true)));
        return new CashSteps(markets);
    }
}
