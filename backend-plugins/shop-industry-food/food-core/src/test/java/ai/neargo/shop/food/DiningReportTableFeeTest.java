package ai.neargo.shop.food;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ai.neargo.shop.food.service.DiningReportService.View;
import ai.neargo.shop.food.service.impl.DiningReportServiceImpl;
import ai.neargo.shop.spi.report.ReportContracts.Attribution;
import ai.neargo.shop.spi.report.ReportContracts.Coverage;
import ai.neargo.shop.spi.report.ReportContracts.MetricFact;
import ai.neargo.shop.spi.report.ReportContracts.MetricValue;
import ai.neargo.shop.spi.report.ReportContracts.Scope;
import ai.neargo.shop.spi.report.ReportContracts.ValueType;
import ai.neargo.shop.spi.report.ReportQueryPort;
import ai.neargo.shop.spi.report.ReportQueryPort.MeasureFilter;
import ai.neargo.shop.spi.report.ReportQueryPort.Query;
import ai.neargo.shop.spi.report.ReportQueryPort.Result;
import ai.neargo.shop.spi.report.ReportQueryPort.Row;
import ai.neargo.shop.spi.user.StoreCardQueryPort;
import ai.neargo.shop.spi.user.StoreDirectoryPort.StoreCard;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;
import org.springframework.beans.factory.ObjectProvider;

/** 经营日报的默认指标带上整桌附加费；没收过附加费的店，看到的与以前一样。 */
class DiningReportTableFeeTest {
    private static final String FEE = "ORDER_TABLE_FEE_AMOUNT";
    private static final String SALES = "ORDER_TRANSACTED_AMOUNT";
    private static final LocalDate DAY = LocalDate.of(2026, 12, 25);
    private static final Scope SCOPE = new Scope("MAIN", "E", "S");
    private static final MetricValue NOT_OBSERVED = new MetricValue(ValueType.MONEY, null, null, null, null, null,
            Coverage.UNKNOWN, "METRIC_NOT_OBSERVED", null, null, null);

    private final ReportQueryPort reports = mock(ReportQueryPort.class);
    private DiningReportServiceImpl service;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        ObjectProvider<ReportQueryPort> provider = mock(ObjectProvider.class);
        when(provider.getIfUnique()).thenReturn(reports);
        var stores = mock(StoreCardQueryPort.class);
        when(stores.cards(any())).thenReturn(Map.of("S",
                new StoreCard("S", "Store", "E", "", "ACTIVE", true, "", "", null, null, 0, 0)));
        service = new DiningReportServiceImpl(provider, stores, mock(ObjectProvider.class),
                mock(ObjectProvider.class), mock(ObjectProvider.class));
    }

    @Test
    @DisplayName("不指定指标：查的是原来三项加附加费，收过的那一行原样给出")
    void defaultsIncludeTheFee() {
        returns(true, row(SALES, MetricValue.money(270, "TWD")), row(FEE, MetricValue.money(27, "TWD")));
        var result = daily(Set.of(), null);
        var asked = ArgumentCaptor.forClass(Query.class);
        Mockito.verify(reports).query(asked.capture());
        assertThat(asked.getValue().metricCodes()).containsExactlyInAnyOrder("ORDER_CREATED_COUNT",
                "ORDER_TRANSACTED_COUNT", SALES, FEE);
        assertThat(codes(result)).containsExactly(SALES, FEE);
        assertThat(result.rows()).extracting(r -> r.fact().value().amountMinor()).containsExactly(270L, 27L);
    }

    @Test
    @DisplayName("没有附加费：指定币种时的 0、数据没到齐时的「不知道」都不多出一行，是否算全不变")
    void storesWithoutFeesSeeWhatTheySawBefore() {
        returns(true, row(SALES, MetricValue.money(270, "TWD")), row(FEE, MetricValue.money(0, "TWD")));
        var result = daily(null, new MeasureFilter("TWD", null));
        assertThat(codes(result)).containsExactly(SALES);
        assertThat(result.complete()).isTrue();

        returns(false, row(SALES, NOT_OBSERVED), row(FEE, NOT_OBSERVED));
        result = daily(null, null);
        assertThat(codes(result)).containsExactly(SALES);
        assertThat(result.complete()).isFalse();
    }

    @Test
    @DisplayName("点名要附加费：是 0 也照给")
    void askedExplicitlyKeepsTheZero() {
        returns(true, row(FEE, MetricValue.money(0, "TWD")));
        assertThat(codes(daily(Set.of(FEE), new MeasureFilter("TWD", null)))).containsExactly(FEE);
    }

    private Result daily(Set<String> codes, MeasureFilter measure) {
        return service.query("E", List.of("S"), "A", View.DAILY, DAY, DAY.plusDays(1), 1, codes, 100, measure);
    }

    private void returns(boolean complete, Row... rows) {
        when(reports.query(any())).thenReturn(new Result(1, List.of(rows), List.of(), List.of(), complete,
                List.of(SCOPE), DAY, DAY.plusDays(1), "PUBLISHED", "BUSINESS_DATE", List.of()));
    }

    private static Row row(String code, MetricValue value) {
        return new Row(SCOPE, DAY, new MetricFact(code, "OPERATING_ORDER_DAY", Attribution.ORIGINAL_ORDER,
                Map.of(), Map.of(), value));
    }

    private static List<String> codes(Result result) {
        return result.rows().stream().map(r -> r.fact().metricCode()).toList();
    }
}
