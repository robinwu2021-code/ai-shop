package ai.neargo.shop.trade.support;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ai.neargo.shop.common.time.BusinessCalendar;
import ai.neargo.shop.spi.pay.MarketPort;
import ai.neargo.shop.spi.user.MerchantQueryPort;
import java.time.ZoneId;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** 门店时区先取市场的，没有才用平台业务时区（TDD-汇总切日不随时区变 AC4） */
class StoreCalendarsTest {

    private final MerchantQueryPort merchants = mock(MerchantQueryPort.class);
    private final MarketPort markets = mock(MarketPort.class);
    private final StoreCalendars calendars = new StoreCalendars(merchants, markets);

    @Test
    void theStoresMarketDecidesTheZone() {
        when(merchants.marketOf("E1")).thenReturn("JP");
        when(markets.find("JP")).thenReturn(Optional.of(
                new MarketPort.MarketBrief("JP", "日本", "JPY", 0, "Asia/Tokyo", 1, true)));
        assertThat(calendars.of("E1").zone()).isEqualTo(ZoneId.of("Asia/Tokyo"));
    }

    /** 下发给端上的时区名：不知道就是 null，不拿平台业务时区顶替（TDD-顾客端预约按门店时区 AC7） */
    @Test
    void theZoneNameForClientsIsNullWhenUnknown() {
        when(merchants.marketOf("E1")).thenReturn("AE");
        when(markets.find("AE")).thenReturn(Optional.of(
                new MarketPort.MarketBrief("AE", "阿联酋", "AED", 2, "Asia/Dubai", 1, false)));
        when(markets.find(null)).thenReturn(Optional.empty());
        assertThat(calendars.timeZoneOf("E1")).as("市场未启用也照给，与门店资料一致").isEqualTo("Asia/Dubai");
        assertThat(calendars.timeZoneOf("NO_MARKET")).isNull();
    }

    @Test
    void withoutAMarketOrAStoreThePlatformZoneApplies() {
        when(markets.find(null)).thenReturn(Optional.empty());
        assertThat(calendars.of("NO_MARKET")).isSameAs(BusinessCalendar.current());
        assertThat(calendars.of((String) null)).isSameAs(BusinessCalendar.current());
    }
}
