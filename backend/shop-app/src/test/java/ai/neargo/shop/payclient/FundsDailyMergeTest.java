package ai.neargo.shop.payclient;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.pay.client.PayBizFunds.Daily;
import ai.neargo.shop.pay.client.PayBizFunds.Day;
import ai.neargo.shop.pay.client.PayBizFunds.PathDay;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("资金逐日 · 各门店相加")
class FundsDailyMergeTest {

    private static final LocalDate D1 = LocalDate.of(2026, 12, 1);
    private static final LocalDate D2 = LocalDate.of(2026, 12, 2);

    private static Day day(LocalDate date, String path, int count, long collected, Long fee) {
        return new Day(date, count, collected, 1, 10, fee, false, fee != null,
                List.of(new PathDay(path, count, collected, 1, 10, fee, fee != null)));
    }

    private static Daily store(Day... days) {
        return new Daily("TWD", D1, D2, "2026-12", "STORE", 1, List.of(days));
    }

    @Test
    @DisplayName("同一天相加、日期倒序；有一家费用不知道，那天合计就是 null")
    void addsByDayAndKeepsUnknownFee() {
        Daily all = FundsDailyMerge.entity(List.of(
                store(day(D2, "DIRECT", 2, 200, 6L), day(D1, "DIRECT", 1, 100, 3L)),
                store(day(D2, "DIRECT", 1, 50, null)), store(day(D1, "DIRECT", 4, 400, 0L)), store()));
        assertThat(all.scope()).isEqualTo("ENTITY");
        assertThat(all.storeCount()).isEqualTo(4);
        assertThat(all.days()).containsExactly(
                new Day(D2, 3, 250, 2, 20, null, false, false, List.of(new PathDay("DIRECT", 3, 250, 2, 20, null, false))),
                new Day(D1, 5, 500, 2, 20, 3L, false, true, List.of(new PathDay("DIRECT", 5, 500, 2, 20, 3L, true))));
    }

    @Test
    @DisplayName("同一天既有直收又有代收：费用不合计，分开看")
    void directAndAggregatedFeesAreNotAdded() {
        Day d = FundsDailyMerge.entity(List.of(store(day(D1, "DIRECT", 1, 100, 3L)),
                store(day(D1, "AGGREGATED", 1, 100, 5L)))).days().getFirst();
        assertThat(d.feeMinor()).isNull();
        assertThat(d.feeKnown()).isTrue();
        assertThat(d.byFundsPath()).extracting(PathDay::feeMinor).containsExactly(5L, 3L);
    }
}
