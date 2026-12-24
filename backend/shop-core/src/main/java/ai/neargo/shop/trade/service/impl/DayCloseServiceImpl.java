package ai.neargo.shop.trade.service.impl;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.common.time.BusinessCalendar;
import ai.neargo.shop.spi.pay.MarketPort;
import ai.neargo.shop.spi.pay.MarketPort.MarketBrief;
import ai.neargo.shop.spi.user.MerchantQueryPort;
import ai.neargo.shop.trade.mapper.CashShiftMapper;
import ai.neargo.shop.trade.mapper.CashShiftMapper.CloseRow;
import ai.neargo.shop.trade.mapper.CashShiftMapper.DayRow;
import ai.neargo.shop.trade.mapper.CashShiftMapper.Ledger;
import ai.neargo.shop.trade.mapper.CashShiftMapper.ShiftRow;
import ai.neargo.shop.trade.service.CashShiftCodes.DayStatus;
import ai.neargo.shop.trade.service.CashShiftCodes.ShiftStatus;
import ai.neargo.shop.trade.service.CashShiftService;
import ai.neargo.shop.trade.service.CashShiftService.Counter;
import ai.neargo.shop.trade.service.CashShiftService.ShiftView;
import ai.neargo.shop.trade.service.DayCloseService;
import ai.neargo.shop.trade.support.StoreCalendars;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.function.ToLongFunction;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

@Service
@Transactional(transactionManager = ModuleDataSources.TRADE_TX_MANAGER)
public class DayCloseServiceImpl implements DayCloseService {
    private final CashShiftMapper mapper;
    private final CashShiftService shifts;
    private final MerchantQueryPort merchants;
    private final MarketPort markets;
    private final ObjectMapper json;

    public DayCloseServiceImpl(CashShiftMapper mapper, CashShiftService shifts, MerchantQueryPort merchants,
                               MarketPort markets, ObjectMapper json) {
        this.mapper = mapper;
        this.shifts = shifts;
        this.merchants = merchants;
        this.markets = markets;
        this.json = json;
    }

    @Override
    public DayView close(Counter c, LocalDate businessDate) {
        MarketBrief market = market(c);
        BusinessCalendar calendar = StoreCalendars.of(market);
        ZoneId zone = calendar.zone();
        if (businessDate.isAfter(calendar.today())) throw BizException.of(ErrorCode.BAD_REQUEST);
        // 日结看的是全店的班，与操作人自己有没有「看别人的班次」无关：能日结就能看到合计
        Counter store = new Counter(c.entity(), c.store(), c.actor(), true);
        DayRow day = BusinessDays.lock(mapper, store, businessDate, calendar);
        CloseRow done = mapper.findClose(store, day.dayNo());
        if (done != null) return closed(store, day, done, zone);
        // 营业日已日结却没有零售的日结单：是别的业态（餐饮）结的，这里不再结一遍
        if (DayStatus.CLOSED.equals(day.status())) throw BizException.of(ErrorCode.CONFLICT);
        List<ShiftRow> rows = mapper.shiftsOfDay(store, day.dayNo());
        if (rows.stream().anyMatch(s -> ShiftStatus.OPEN.equals(s.status()))) {
            throw BizException.of(ErrorCode.DAY_CLOSE_SHIFT_OPEN);
        }
        // 交班之后才补进来的现金：再归一次，写上班次号；班次上定格的数字不动，差额就是「交班后补入」
        rows.forEach(s -> mapper.stamp(store, s, s.currency(), s.closedAt()));
        DayView now = preview(store, day, market.currency(), zone);
        CloseRow row = new CloseRow(BizKey.next(BizKey.DAY_CLOSE), day.dayNo(), day.businessDate(),
                market.currency(), now.shiftCount(), now.openingMinor(), now.cashSaleMinor(), now.cashRefundMinor(),
                now.payInMinor(), now.payOutMinor(), now.expectedMinor(), now.countedMinor(), now.varianceMinor(),
                now.lateCashMinor(), now.unassignedCashMinor(), c.actor(),
                LocalDateTime.ofInstant(Instant.now(), ZoneOffset.UTC));
        mapper.insertClose(store, row);
        if (mapper.closeDay(store, day.dayNo(), json.writeValueAsString(Map.of(market.currency(), row.closeNo())))
                != 1) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
        return closed(store, day, row, zone);
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.TRADE_TX_MANAGER, readOnly = true)
    public DayView get(Counter c, LocalDate businessDate) {
        MarketBrief market = market(c);
        BusinessCalendar calendar = StoreCalendars.of(market);
        ZoneId zone = calendar.zone();
        LocalDate date = businessDate == null ? calendar.today() : businessDate;
        Counter store = new Counter(c.entity(), c.store(), c.actor(), true);
        DayRow day = mapper.findDay(store, date);
        // 这一天没人开过班、也没日结过：一张全零的预览，不为了看一眼去建营业日行
        if (day == null) {
            return new DayView(date.toString(), DayStatus.OPEN, null, market.currency(), 0, 0, 0, 0, 0, 0, 0, 0, 0,
                    0, 0, 0, 0, null, null, List.of());
        }
        CloseRow done = mapper.findClose(store, day.dayNo());
        return done == null ? preview(store, day, market.currency(), zone) : closed(store, day, done, zone);
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.TRADE_TX_MANAGER, readOnly = true)
    public List<DayView> list(Counter c, LocalDate from, LocalDate to) {
        BusinessCalendar calendar = StoreCalendars.of(market(c));
        LocalDate end = to == null ? calendar.today() : to;
        LocalDate start = from == null ? end.minusDays(30) : from;
        if (start.isAfter(end) || start.isBefore(end.minusDays(366))) throw BizException.of(ErrorCode.BAD_REQUEST);
        return mapper.closes(c, start, end).stream().map(d -> view(d, 0, 0, List.of(), calendar.zone())).toList();
    }

    /** 现在的合计：已交的班取定格的数字，没交的班只计数、列出来。 */
    private DayView preview(Counter store, DayRow day, String currency, ZoneId zone) {
        List<ShiftView> views = shifts.list(store, day.businessDate());
        List<ShiftView> handed = views.stream().filter(v -> ShiftStatus.CLOSED.equals(v.status())).toList();
        Ledger counts = mapper.closeCountsOfDay(store, day.dayNo());
        long unassigned = mapper.unassigned(store, currency, day.startsAt(), day.endsAt()).net();
        return new DayView(day.businessDate().toString(), day.status(), null, currency, views.size(),
                views.size() - handed.size(), sum(views, ShiftView::openingMinor),
                sum(handed, ShiftView::cashSaleMinor), sum(handed, ShiftView::cashRefundMinor),
                sum(views, ShiftView::payInMinor), sum(views, ShiftView::payOutMinor), counts.opening(),
                counts.payIn(), counts.payOut(), sum(handed, ShiftView::lateCashMinor), unassigned, 0, null, null,
                views);
    }

    /** 日结单上定格的数字，加上日结之后又补进来的（现算）。 */
    private DayView closed(Counter store, DayRow day, CloseRow d, ZoneId zone) {
        List<ShiftView> views = shifts.list(store, day.businessDate());
        return view(d, sum(views, ShiftView::lateCashMinor) - d.lateCashAmount(), 0, views, zone);
    }

    private static DayView view(CloseRow d, long lateAfterClose, int open, List<ShiftView> views, ZoneId zone) {
        return new DayView(d.businessDate().toString(), DayStatus.CLOSED, d.closeNo(), d.currency(), d.shiftCount(),
                open, d.openingAmount(), d.cashSaleAmount(), d.cashRefundAmount(), d.payInAmount(), d.payOutAmount(),
                d.expectedAmount(), d.countedAmount(), d.varianceAmount(), d.lateCashAmount(),
                d.unassignedCashAmount(), lateAfterClose, d.closedBy(), CashShiftServiceImpl.iso(d.closedAt(), zone),
                views);
    }

    private static long sum(List<ShiftView> views, ToLongFunction<ShiftView> field) {
        return views.stream().mapToLong(field).sum();
    }

    private MarketBrief market(Counter c) {
        return markets.find(merchants.marketOf(c.entity())).orElseThrow(() -> BizException.of(ErrorCode.BAD_REQUEST));
    }
}
