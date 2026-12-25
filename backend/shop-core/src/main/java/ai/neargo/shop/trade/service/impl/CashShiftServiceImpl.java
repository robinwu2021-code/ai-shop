package ai.neargo.shop.trade.service.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.auth.BizPerms;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.common.time.BusinessCalendar;
import ai.neargo.shop.spi.pay.MarketPort;
import ai.neargo.shop.spi.pay.MarketPort.MarketBrief;
import ai.neargo.shop.spi.pay.PaymentMethods;
import ai.neargo.shop.spi.user.MerchantQueryPort;
import ai.neargo.shop.trade.mapper.CashShiftMapper;
import ai.neargo.shop.trade.mapper.CashShiftMapper.Cash;
import ai.neargo.shop.trade.mapper.CashShiftMapper.CountRow;
import ai.neargo.shop.trade.mapper.CashShiftMapper.DayRow;
import ai.neargo.shop.trade.mapper.CashShiftMapper.EntryRow;
import ai.neargo.shop.trade.mapper.CashShiftMapper.Ledger;
import ai.neargo.shop.trade.mapper.CashShiftMapper.Sales;
import ai.neargo.shop.trade.mapper.CashShiftMapper.ShiftRow;
import ai.neargo.shop.trade.payment.OfflineReceiptCodes;
import ai.neargo.shop.trade.service.CashShiftCodes;
import ai.neargo.shop.trade.service.CashShiftCodes.CountPurpose;
import ai.neargo.shop.trade.service.CashShiftCodes.DayStatus;
import ai.neargo.shop.trade.service.CashShiftCodes.EntryKind;
import ai.neargo.shop.trade.service.CashShiftCodes.Reason;
import ai.neargo.shop.trade.service.CashShiftCodes.ShiftStatus;
import ai.neargo.shop.trade.service.CashShiftService;
import ai.neargo.shop.trade.support.StoreCalendars;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

@Service
@Transactional(transactionManager = ModuleDataSources.TRADE_TX_MANAGER)
public class CashShiftServiceImpl implements CashShiftService {
    /** 当班中的班没有交班时间，按规则归现金时用它当上界。 */
    static final LocalDateTime OPEN_END = LocalDateTime.of(9999, 12, 31, 0, 0);
    private static final MethodMoney NO_EXTERNAL_CARD = new MethodMoney(PaymentMethods.CARD, 0, 0, 0, 0, 0);
    /** 收银机给的发生时间最多早这么久（与离线补单的下单时间同一个界）。 */
    private static final Duration BACKDATE = Duration.ofDays(30);
    /** 收银机时钟比服务器快的容忍量。 */
    private static final Duration SKEW = Duration.ofMinutes(5);
    private static final Set<String> IN_REASONS = Set.of(Reason.CHANGE_FUND, Reason.OWNER_DEPOSIT, Reason.OTHER);
    private static final Set<String> OUT_REASONS =
            Set.of(Reason.BANK_DEPOSIT, Reason.EXPENSE, Reason.WITHDRAW, Reason.OTHER);

    private final CashShiftMapper shifts;
    private final MerchantQueryPort merchants;
    private final MarketPort markets;
    private final ObjectMapper json;

    public CashShiftServiceImpl(CashShiftMapper shifts, MerchantQueryPort merchants, MarketPort markets,
                                ObjectMapper json) {
        this.shifts = shifts;
        this.merchants = merchants;
        this.markets = markets;
        this.json = json;
    }

    @Override
    public ShiftView open(Counter c, OpenCmd cmd) {
        MarketBrief market = market(c);
        BusinessCalendar calendar = StoreCalendars.of(market);
        ZoneId zone = calendar.zone();
        LocalDateTime openedAt = at(cmd.openedAt());
        ShiftRow prior = shifts.findByDeviceShift(c, cmd.deviceNo(), cmd.deviceShiftId());
        if (prior != null) return replayed(c, prior, zone);
        DayRow day = BusinessDays.lock(shifts, c, calendar.dateOfUtc(openedAt), calendar);
        if (DayStatus.CLOSED.equals(day.status())) throw BizException.of(ErrorCode.SHIFT_DAY_CLOSED);
        String no = BizKey.next(BizKey.CASH_SHIFT);
        try {
            shifts.insertShift(c, no, day, cmd.deviceNo(), cmd.deviceShiftId(), market.currency(), openedAt);
        } catch (DuplicateKeyException taken) {
            // 唯一键挡下的三种情况：同一个本机班次号的并发重发（返回那一班）、本人还有没交的班、这台机上有没交的班
            ShiftRow raced = shifts.findByDeviceShift(c, cmd.deviceNo(), cmd.deviceShiftId());
            if (raced != null) return replayed(c, raced, zone);
            throw BizException.of(ErrorCode.SHIFT_ALREADY_OPEN);
        }
        shifts.insertEntry(c, new EntryRow(BizKey.next(BizKey.CASH_ENTRY), no, EntryKind.OPENING, cmd.openingMinor(),
                market.currency(), null, null, null, EntryKind.OPENING, c.actor(), openedAt));
        return view(c, shifts.findShift(c, no), zone);
    }

    /** 同一个本机班次号再来：是本人的就返回那一班，别人的说明这台机上那一班还占着。 */
    private ShiftView replayed(Counter c, ShiftRow prior, ZoneId zone) {
        if (!prior.cashierNo().equals(c.actor())) throw BizException.of(ErrorCode.SHIFT_ALREADY_OPEN);
        return view(c, prior, zone);
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.TRADE_TX_MANAGER, readOnly = true)
    public ShiftView current(Counter c) {
        ShiftRow row = shifts.openOf(c, c.actor());
        return row == null ? null : detailed(c, row);
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.TRADE_TX_MANAGER, readOnly = true)
    public ShiftView get(Counter c, String shiftNo) {
        return detailed(c, owned(c, shifts.findShift(c, shiftNo)));
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.TRADE_TX_MANAGER, readOnly = true)
    public List<ShiftView> list(Counter c, LocalDate businessDate) {
        BusinessCalendar calendar = StoreCalendars.of(market(c));
        ZoneId zone = calendar.zone();
        LocalDate date = businessDate == null ? calendar.today() : businessDate;
        return shifts.shiftsOfDate(c, date).stream()
                .filter(s -> c.canOthers() || s.cashierNo().equals(c.actor()))
                .map(s -> view(c, s, zone)).toList();
    }

    @Override
    public EntryView record(Counter c, EntryCmd cmd) {
        boolean in = EntryKind.PAY_IN.equals(cmd.kind());
        if (!in && !EntryKind.PAY_OUT.equals(cmd.kind())
                || !(in ? IN_REASONS : OUT_REASONS).contains(cmd.reasonCode())) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        ZoneId zone = zone(c);
        ShiftRow shift = lockOpen(c, cmd.shiftNo());
        EntryRow prior = shifts.findEntry(c, shift.shiftNo(), cmd.deviceEntryId());
        if (prior != null) return entry(prior, zone);
        LocalDateTime occurredAt = at(cmd.occurredAt());
        if (occurredAt.isBefore(shift.openedAt())) throw BizException.of(ErrorCode.BAD_REQUEST);
        if (!in && cmd.amountMinor() > expected(c, shift)) throw BizException.of(ErrorCode.CONFLICT);
        EntryRow row = new EntryRow(BizKey.next(BizKey.CASH_ENTRY), shift.shiftNo(), cmd.kind(), cmd.amountMinor(),
                shift.currency(), cmd.reasonCode(), cmd.note(), null, cmd.deviceEntryId(), c.actor(), occurredAt);
        shifts.insertEntry(c, row);
        return entry(row, zone);
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.TRADE_TX_MANAGER, readOnly = true)
    public List<EntryView> entries(Counter c, String shiftNo) {
        ZoneId zone = zone(c);
        ShiftRow shift = owned(c, shifts.findShift(c, shiftNo));
        return shifts.entries(c, shift.shiftNo()).stream().map(e -> entry(e, zone)).toList();
    }

    @Override
    public CountView count(Counter c, CountCmd cmd) {
        ZoneId zone = zone(c);
        ShiftRow shift = lockOpen(c, cmd.shiftNo());
        CountRow row = counted(c, shift, CountPurpose.SPOT, expected(c, shift), cmd.countedMinor(), cmd.pieces(),
                cmd.reason(), at(null));
        return new CountView(row.countNo(), row.shiftNo(), row.purpose(), row.expectedAmount(), row.countedAmount(),
                row.varianceAmount(), cmd.pieces(), row.reason(), row.countedBy(), iso(row.countedAt(), zone));
    }

    @Override
    public ShiftView close(Counter c, CloseCmd cmd) {
        ShiftRow shift = owned(c, shifts.lockShift(c, cmd.shiftNo()));
        if (ShiftStatus.CLOSED.equals(shift.status())) return detailed(c, shift);
        LocalDateTime closedAt = at(cmd.closedAt());
        if (closedAt.isBefore(shift.openedAt())) throw BizException.of(ErrorCode.BAD_REQUEST);
        // 先把班次号写到规则命中的现金行上，再合计：定格的数字就是写了班次号的那些行
        shifts.stamp(c, shift, shift.currency(), closedAt);
        Cash cash = shifts.cash(c, shift, shift.currency(), closedAt);
        long expected = shifts.ledger(c, shift.shiftNo()).net() + cash.net();
        CountRow count = counted(c, shift, CountPurpose.CLOSE, expected, cmd.countedMinor(), cmd.pieces(),
                cmd.reason(), closedAt);
        if (count.varianceAmount() != 0) {
            String kind = count.varianceAmount() > 0 ? EntryKind.OVER : EntryKind.SHORT;
            shifts.insertEntry(c, new EntryRow(BizKey.next(BizKey.CASH_ENTRY), shift.shiftNo(), kind,
                    Math.abs(count.varianceAmount()), shift.currency(), null, cmd.reason(), count.countNo(),
                    count.countNo(), c.actor(), closedAt));
        }
        if (shifts.closeShift(c, shift.shiftNo(), closedAt, count.countNo(), cash) != 1) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
        return detailed(c, shifts.findShift(c, shift.shiftNo()));
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.TRADE_TX_MANAGER, readOnly = true)
    public String openShiftNo(String entityNo, String storeNo, String cashierNo) {
        ShiftRow row = shifts.openOf(new Counter(entityNo, storeNo, cashierNo, false), cashierNo);
        return row == null ? null : row.shiftNo();
    }

    // ------------------------------------------------------------------ 内部

    /** 锁住要动的班：没给班次号就是操作人自己当班中的那个；必须当班中，别人的班要有权限。 */
    private ShiftRow lockOpen(Counter c, String shiftNo) {
        String no = shiftNo;
        if (no == null) {
            ShiftRow own = shifts.openOf(c, c.actor());
            if (own == null) throw BizException.of(ErrorCode.NOT_FOUND);
            no = own.shiftNo();
        }
        ShiftRow shift = owned(c, shifts.lockShift(c, no));
        if (!ShiftStatus.OPEN.equals(shift.status())) throw BizException.of(ErrorCode.CONFLICT);
        return shift;
    }

    /** 班不在本店按找不到算；别人的班没有「看别人的班次」权限的不能看、不能动。 */
    private static ShiftRow owned(Counter c, ShiftRow shift) {
        if (shift == null) throw BizException.of(ErrorCode.NOT_FOUND);
        if (!shift.cashierNo().equals(c.actor()) && !c.canOthers()) {
            throw BizException.of(ErrorCode.BIZ_ROLE_FORBIDDEN, BizPerms.labelOf(BizPerms.POS_SHIFT_OTHERS));
        }
        return shift;
    }

    /** 当班中的班现在的应有现金：钱箱流水净额 + 规则命中的现金收款 − 现金退款。 */
    private long expected(Counter c, ShiftRow shift) {
        return shifts.ledger(c, shift.shiftNo()).net() + shifts.cash(c, shift, shift.currency(), OPEN_END).net();
    }

    private CountRow counted(Counter c, ShiftRow shift, String purpose, long expected, long counted,
                             Map<Integer, Integer> pieces, String reason, LocalDateTime when) {
        CountRow row = new CountRow(BizKey.next(BizKey.CASH_COUNT), shift.shiftNo(), purpose, shift.currency(),
                expected, counted, counted - expected, pieces == null ? null : json.writeValueAsString(pieces),
                reason, c.actor(), when);
        shifts.insertCount(c, row);
        return row;
    }

    /** 带上各种方式的收退、订单数与优惠；一天的清单不带，免得每个班多查几次 */
    private ShiftView detailed(Counter c, ShiftRow s) {
        LocalDateTime until = until(s);
        MethodMoney external = Objects.requireNonNullElse(shifts.externalCard(c, s, until), NO_EXTERNAL_CARD);
        // 订单表的「本人」是买家，商户会话不解开就一张都看不到；主体与门店已由收款行限定
        Sales sales = DataScopeContext.executeWithoutScope(() -> shifts.sales(c, s, until));
        return view(c, s, zone(c)).withMoney(shifts.moneyByMethod(c, s, until), sales.discountMinor(),
                sales.orderCount(), external.as(OfflineReceiptCodes.shownMethod(external.method())));
    }

    private static LocalDateTime until(ShiftRow s) {
        return ShiftStatus.OPEN.equals(s.status()) ? OPEN_END : s.closedAt();
    }

    private ShiftView view(Counter c, ShiftRow s, ZoneId zone) {
        Ledger ledger = shifts.ledger(c, s.shiftNo());
        boolean open = ShiftStatus.OPEN.equals(s.status());
        Cash live = shifts.cash(c, s, s.currency(), until(s));
        if (open) {
            return new ShiftView(s.shiftNo(), s.status(), s.businessDate().toString(), s.deviceNo(), s.cashierNo(),
                    s.currency(), iso(s.openedAt(), zone), null, null, ledger.opening(), ledger.payIn(),
                    ledger.payOut(), live.sale(), live.refund(), ledger.net() + live.net(), null, null, null, 0,
                    null, null, null, null);
        }
        CountRow count = shifts.findCount(c, s.closeCountNo());
        long frozen = s.cashSaleAmount() - s.cashRefundAmount();
        return new ShiftView(s.shiftNo(), s.status(), s.businessDate().toString(), s.deviceNo(), s.cashierNo(),
                s.currency(), iso(s.openedAt(), zone), iso(s.closedAt(), zone), s.closedBy(), ledger.opening(),
                ledger.payIn(), ledger.payOut(), s.cashSaleAmount(), s.cashRefundAmount(), count.expectedAmount(),
                count.countedAmount(), count.varianceAmount(), count.reason(), live.net() - frozen, null, null,
                null, null);
    }

    private EntryView entry(EntryRow e, ZoneId zone) {
        return new EntryView(e.entryNo(), e.shiftNo(), e.kind(), e.amount(), e.currency(), e.reasonCode(), e.note(),
                e.operatorNo(), iso(e.occurredAt(), zone));
    }

    /** 收银机给的发生时间：不给就是现在；不能晚于现在（留一点时钟误差），不能早于 30 天前。库里存 UTC。 */
    private static LocalDateTime at(Instant given) {
        Instant now = Instant.now();
        if (given != null && (given.isAfter(now.plus(SKEW)) || given.isBefore(now.minus(BACKDATE)))) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        return LocalDateTime.ofInstant(given == null ? now : given, ZoneOffset.UTC);
    }

    static String iso(LocalDateTime utc, ZoneId zone) {
        return utc == null ? null : utc.atOffset(ZoneOffset.UTC).atZoneSameInstant(zone).toOffsetDateTime().toString();
    }

    private ZoneId zone(Counter c) {
        return StoreCalendars.of(market(c)).zone();
    }

    /** 门店所属主体的市场：币种、时区从这里取，不写死。 */
    private MarketBrief market(Counter c) {
        return markets.find(merchants.marketOf(c.entity())).orElseThrow(() -> BizException.of(ErrorCode.BAD_REQUEST));
    }
}
