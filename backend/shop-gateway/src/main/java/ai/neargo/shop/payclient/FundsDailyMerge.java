package ai.neargo.shop.payclient;

import ai.neargo.shop.pay.client.PayBizFunds.Daily;
import ai.neargo.shop.pay.client.PayBizFunds.Day;
import ai.neargo.shop.pay.client.PayBizFunds.PathDay;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * 各门店的逐日资金按日相加（TDD-商户App资金 §2.3 ②）。
 *
 * <p><b>有一家费用不知道，合计就不知道。</b>直收和代收的费用不是同一种钱，当天两种都有时合计也给 null，看 {@code byFundsPath}。
 */
public final class FundsDailyMerge {

    private FundsDailyMerge() {
    }

    /** @param stores 同一主体、同一期间，至少一家；同一主体的门店同市场同币种 */
    public static Daily entity(List<Daily> stores) {
        Map<LocalDate, List<Day>> byDate = new TreeMap<>(Comparator.reverseOrder());
        for (Daily store : stores) {
            for (Day day : store.days()) byDate.computeIfAbsent(day.date(), d -> new ArrayList<>()).add(day);
        }
        Daily first = stores.getFirst();
        return new Daily(first.currency(), first.from(), first.to(), first.month(), "ENTITY", stores.size(),
                byDate.entrySet().stream().map(e -> day(e.getKey(), e.getValue())).toList());
    }

    private static Day day(LocalDate date, List<Day> days) {
        Map<String, PathDay> paths = new TreeMap<>();
        for (Day day : days) {
            for (PathDay p : day.byFundsPath()) paths.merge(p.fundsPath(), p, FundsDailyMerge::add);
        }
        Long fee = 0L;
        for (Day day : days) fee = add(fee, day.feeMinor());
        return new Day(date, days.stream().mapToInt(Day::count).sum(), days.stream().mapToLong(Day::collectedMinor).sum(),
                days.stream().mapToInt(Day::refundCount).sum(), days.stream().mapToLong(Day::refundedMinor).sum(),
                paths.size() > 1 ? null : fee, days.stream().anyMatch(Day::feeEstimated),
                days.stream().allMatch(Day::feeKnown), List.copyOf(paths.values()));
    }

    private static PathDay add(PathDay a, PathDay b) {
        return new PathDay(a.fundsPath(), a.count() + b.count(), a.collectedMinor() + b.collectedMinor(),
                a.refundCount() + b.refundCount(), a.refundedMinor() + b.refundedMinor(), add(a.feeMinor(), b.feeMinor()),
                a.feeKnown() && b.feeKnown());
    }

    private static Long add(Long a, Long b) {
        return a == null || b == null ? null : Long.valueOf(a + b);
    }
}
