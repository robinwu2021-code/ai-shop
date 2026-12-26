package ai.neargo.shop.reportbridge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ai.neargo.shop.common.StoreMarkets;
import ai.neargo.shop.common.time.BusinessCalendar;
import ai.neargo.shop.report.dao.ReportDailyGoodsDao;
import ai.neargo.shop.report.dao.ReportDailyStoreDao;
import ai.neargo.shop.report.dao.ReportWatermarkDao;
import ai.neargo.shop.report.dto.DailyStoreRow;
import ai.neargo.shop.reportbridge.DailyReportService.DailyRow;
import ai.neargo.shop.spi.pay.MarketPort;
import ai.neargo.shop.trade.service.MoneySummaryService;
import ai.neargo.shop.trade.service.MoneySummaryService.Money;
import ai.neargo.shop.trade.service.MoneySummaryService.Sold;
import ai.neargo.shop.trade.service.MoneySummaryService.Summary;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** 营业日报的今天与门店首页读同一份汇总（TDD-B端报表库与日结 §19，缺陷 D46） */
class DailyReportServiceTest {

    private static final String ENTITY = "E1";
    private static final List<String> STORES = List.of("S1", "S2");

    private final ReportDailyStoreDao rolled = mock(ReportDailyStoreDao.class);
    private final ReportWatermarkDao watermark = mock(ReportWatermarkDao.class);
    private final MoneySummaryService money = mock(MoneySummaryService.class);
    private final StoreMarkets markets = mock(StoreMarkets.class);
    private final MarketPort currencies = mock(MarketPort.class);
    private final DailyReportService reports =
            new DailyReportService(rolled, mock(ReportDailyGoodsDao.class), watermark, money,
                    new ReportCurrency(markets, currencies));
    private final LocalDate today = BusinessCalendar.current().today();

    @BeforeEach
    void market() {
        market("TW");
    }

    /** 主数据只有台湾：问哪个市场都给台湾那条 */
    private void market(String code) {
        when(markets.ofEntity(ENTITY)).thenReturn(code);
        when(currencies.find(any())).thenReturn(Optional.of(
                new MarketPort.MarketBrief("TW", "中国台湾", "TWD", 2, "Asia/Taipei", 4.4, true)));
    }

    /** 门店单与线上单都算；退款、优惠不再是 0；储值充值不算营业额 */
    @Test
    void todayCarriesRefundsAndDiscountsOfEveryChannel() {
        when(watermark.find(any())).thenReturn(Optional.empty());
        when(money.summary(ENTITY, STORES, today, today)).thenReturn(new Summary(
                List.of(new Sold("STORE", "SALE", "TWD", 3, 900, 100), new Sold("ONLINE", "SALE", "TWD", 2, 600, 50)),
                List.of(new Money("STORE", "SALE", "CASH", "TWD", 3, 900, 200, 30, 2),
                        new Money("ONLINE", "SALE", "ONLINE", "TWD", 2, 600, 80, 0, 1),
                        new Money(null, null, MoneySummaryService.RECHARGE, "TWD", 1, 5000, 700, 0, 1)),
                List.of()));

        var report = reports.recent(ENTITY, STORES, 7);

        assertThat(report.rows().getFirst())
                .isEqualTo(new DailyRow(today.toString(), 5, 1500, 3, 280, 150L, 1190L, true));
        assertThat(report.totalGmvMinor()).isEqualTo(1500);
    }

    /** 几家店合成一天；有一家是加列之前算的，这一天就是不知道，不拿 0 顶替 */
    @Test
    void aDayRolledBeforeTheNewColumnsIsUnknown() {
        LocalDate d1 = today.minusDays(1);
        LocalDate d2 = today.minusDays(2);
        when(watermark.find(any())).thenReturn(Optional.empty());
        when(money.summary(ENTITY, STORES, today, today)).thenReturn(new Summary(List.of(), List.of(), List.of()));
        when(rolled.findRange(ENTITY, STORES, today.minusDays(6), d1)).thenReturn(List.of(
                row(d1, "S1", 10L, 90L), row(d1, "S2", 20L, 80L), row(d2, "S1", 10L, 90L), row(d2, "S2", null, null)));

        var rows = reports.recent(ENTITY, STORES, 7).rows();

        assertThat(rows.get(1)).extracting(DailyRow::discountMinor, DailyRow::receivedMinor).containsExactly(30L, 170L);
        assertThat(rows.get(2)).extracting(DailyRow::discountMinor, DailyRow::receivedMinor).containsOnlyNulls();
    }

    /** 日报、月报、商品榜的币种都跟主体市场走 */
    @Test
    void everyReportUsesTheCurrencyOfTheEntity() {
        when(watermark.find(any())).thenReturn(Optional.empty());
        when(money.summary(ENTITY, STORES, today, today)).thenReturn(new Summary(List.of(), List.of(), List.of()));

        assertThat(currenciesOfAllReports()).containsOnly("TWD");
        market("CN");
        assertThat(currenciesOfAllReports()).as("大陆主体照旧").containsOnly("CNY");
    }

    private List<String> currenciesOfAllReports() {
        return List.of(reports.recent(ENTITY, STORES, 7).currency(), reports.monthly(ENTITY, STORES, 3).currency(),
                reports.goodsRank(ENTITY, STORES, 7, "qty", 10).currency());
    }

    private static DailyStoreRow row(LocalDate day, String store, Long discount, Long received) {
        return new DailyStoreRow(day, ENTITY, store, 1, 100, 0, 0, 1, 0, 0, 0, 0, 0, 0, 0, 100, "TWD", discount,
                received);
    }
}
