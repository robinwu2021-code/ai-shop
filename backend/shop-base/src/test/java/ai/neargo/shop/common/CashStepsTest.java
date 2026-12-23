package ai.neargo.shop.common;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ai.neargo.shop.spi.pay.MarketPort;
import java.util.List;
import org.junit.jupiter.api.Test;

class CashStepsTest {
    @Test
    void theStepComesFromTheMarketsMinorUnit() {
        assertThat(steps(2).of("TWD")).isEqualTo(100);
        assertThat(steps(0).of("TWD")).as("库里就存整元").isEqualTo(1);
        assertThat(steps(2).of("CNY")).as("没有登记的币种收到最小单位").isEqualTo(1);
    }

    @Test
    void floorNeverRoundsUp() {
        assertThat(CashStepPolicy.floor(199, 100)).isEqualTo(100);
        assertThat(CashStepPolicy.floor(200, 100)).isEqualTo(200);
        assertThat(CashStepPolicy.floor(99, 100)).isZero();
        assertThat(CashStepPolicy.floor(199, 1)).isEqualTo(199);
    }

    private static CashSteps steps(int scale) {
        var markets = mock(MarketPort.class);
        when(markets.all()).thenReturn(List.of(new MarketPort.MarketBrief("TW", "台灣", "TWD", scale, "Asia/Taipei", 1, true)));
        return new CashSteps(markets);
    }
}
