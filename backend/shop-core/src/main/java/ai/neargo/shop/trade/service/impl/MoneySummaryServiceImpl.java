package ai.neargo.shop.trade.service.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.time.DayRange;
import ai.neargo.shop.trade.mapper.MoneySummaryMapper;
import ai.neargo.shop.trade.service.MoneySummaryService;
import ai.neargo.shop.trade.support.StoreCalendars;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.TreeMap;
import org.springframework.stereotype.Service;

@Service
public class MoneySummaryServiceImpl implements MoneySummaryService {

    private static final String STORED_VALUE = "STORED_VALUE";

    private final MoneySummaryMapper mapper;
    private final StoreCalendars calendars;

    public MoneySummaryServiceImpl(MoneySummaryMapper mapper, StoreCalendars calendars) {
        this.mapper = mapper;
        this.calendars = calendars;
    }

    @Override
    public Summary summary(String entityNo, Collection<String> storeNos, LocalDate from, LocalDate to) {
        if (storeNos != null && storeNos.isEmpty()) return new Summary(List.of(), List.of(), List.of());
        DayRange days = calendars.of(entityNo).range(from, to);
        if (days.last().isBefore(days.first())) throw BizException.of(ErrorCode.BAD_REQUEST);
        return DataScopeContext.executeWithoutScope(() -> {
            var sold = mapper.sold(entityNo, storeNos, days);
            var money = new ArrayList<>(mapper.payments(entityNo, storeNos, days));
            money.addAll(mapper.onlineRefunds(entityNo, storeNos, days));
            return new Summary(sold, List.copyOf(money), totals(sold, money));
        });
    }

    /** {卖单数, 卖, 收, 退, 退回, 退款笔数, 优惠} */
    private static List<Total> totals(List<Sold> sold, List<Money> money) {
        var sums = new TreeMap<String, long[]>();
        for (var s : sold) {
            long[] t = sums.computeIfAbsent(s.currency(), k -> new long[7]);
            t[0] += s.count();
            t[1] += s.amountMinor();
            t[6] += s.discountMinor();
        }
        for (var m : money) {
            // 储值付款的钱在充值那天已经收过，合计里再算就重了；明细行照样列出
            if (STORED_VALUE.equals(m.method())) continue;
            long[] t = sums.computeIfAbsent(m.currency(), k -> new long[7]);
            t[2] += m.collectedMinor();
            t[3] += m.refundedMinor();
            t[4] += m.returnedMinor();
            t[5] += m.refundedCount();
        }
        return sums.entrySet().stream().map(e -> {
            long[] t = e.getValue();
            return new Total(e.getKey(), t[0], t[1], t[2], t[3], t[4], t[2] - t[3] - t[4], t[5], t[6]);
        }).toList();
    }
}
