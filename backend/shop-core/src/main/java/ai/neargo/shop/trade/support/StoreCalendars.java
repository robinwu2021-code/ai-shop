package ai.neargo.shop.trade.support;

import ai.neargo.shop.common.time.BusinessCalendar;
import ai.neargo.shop.spi.pay.MarketPort;
import ai.neargo.shop.spi.pay.MarketPort.MarketBrief;
import ai.neargo.shop.spi.user.MerchantQueryPort;
import java.time.ZoneId;
import org.springframework.stereotype.Component;

/**
 * 门店的日历：「门店的今天」「门店的某一天从几点到几点」都从这里拿（TDD-汇总切日不随时区变 §2.1）。
 * 时区取门店所属主体的市场，与门店资料里回给端上的 {@code timeZone} 同一个来源；主体没有市场时用平台的业务时区
 * {@code shop.business-zone}。以后零售要配切日时间，也只改这里和 {@link BusinessCalendar}。
 */
@Component
public class StoreCalendars {

    private final MerchantQueryPort merchants;
    private final MarketPort markets;

    public StoreCalendars(MerchantQueryPort merchants, MarketPort markets) {
        this.merchants = merchants;
        this.markets = markets;
    }

    /** @param entityNo 空 = 不限主体（运营端），用平台的业务时区 */
    public BusinessCalendar of(String entityNo) {
        if (entityNo == null) return BusinessCalendar.current();
        return markets.find(merchants.marketOf(entityNo)).map(StoreCalendars::of).orElseGet(BusinessCalendar::current);
    }

    /**
     * 下发给端上的门店时区名，与门店资料里的 {@code timeZone} 同义：主体没有市场或市场查不到时为 null，
     * 不用平台业务时区顶替 —— 端上要能分清「知道」与「不知道」。
     */
    public String timeZoneOf(String entityNo) {
        return markets.find(merchants.marketOf(entityNo)).map(MarketBrief::timeZone).orElse(null);
    }

    /** 已经查到市场的调用方（班次、日结、线下记账要用它的币种）直接换算，不再查一遍 */
    public static BusinessCalendar of(MarketBrief market) {
        return BusinessCalendar.current().in(ZoneId.of(market.timeZone()));
    }
}
