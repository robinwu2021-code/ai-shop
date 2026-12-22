package ai.neargo.shop.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.pay.MarketPort;
import ai.neargo.shop.spi.pay.MarketPort.MarketBrief;
import ai.neargo.shop.spi.user.MerchantQueryPort;
import ai.neargo.shop.trade.mapper.CashShiftMapper;
import ai.neargo.shop.trade.service.CashShiftCodes.CountPurpose;
import ai.neargo.shop.trade.service.CashShiftCodes.DayStatus;
import ai.neargo.shop.trade.service.CashShiftCodes.EntryKind;
import ai.neargo.shop.trade.service.CashShiftCodes.Reason;
import ai.neargo.shop.trade.service.CashShiftCodes.ShiftStatus;
import ai.neargo.shop.trade.service.CashShiftService.CloseCmd;
import ai.neargo.shop.trade.service.CashShiftService.CountCmd;
import ai.neargo.shop.trade.service.CashShiftService.Counter;
import ai.neargo.shop.trade.service.CashShiftService.EntryCmd;
import ai.neargo.shop.trade.service.CashShiftService.EntryView;
import ai.neargo.shop.trade.service.CashShiftService.OpenCmd;
import ai.neargo.shop.trade.service.CashShiftService.ShiftView;
import ai.neargo.shop.trade.service.DayCloseService.DayView;
import ai.neargo.shop.trade.service.impl.CashShiftServiceImpl;
import ai.neargo.shop.trade.service.impl.DayCloseServiceImpl;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import tools.jackson.databind.ObjectMapper;

/**
 * 零售 T2.4（TDD-班次钱箱日结上服务端）：模块迁移 {@code db/n_trade} 从零建出的库上，用真实 Mapper 和真实服务
 * 走开班、收现金、存取钱箱、交班有差异、日结，以及重复开班、动别人的班、没交班就日结这几种被拒的情况。
 *
 * <p>现金收款不经过收款链：直接往 {@code ord_payment} 写它会写出的那种行。本任务不改收款链，
 * 班次只认表里的现金行，所以这里测的正是两边唯一的接触面。每个用例用自己的门店号，互不影响。
 */
class CashShiftMysqlTest {
    private static final ZoneId ZONE = ZoneId.of("Asia/Taipei");
    private static final String ENTITY = "E1";
    private static final AtomicInteger SEQ = new AtomicInteger();

    private static JdbcTemplate root;
    private static String schema;
    private static JdbcTemplate db;
    private static CashShiftServiceImpl shifts;
    private static DayCloseServiceImpl days;
    /** 各用例的「两小时前」：开班时间用它，现金的实收时间在它之后几分钟；避开门店时区的零点前后。 */
    private static Instant base;

    @BeforeAll
    static void buildDatabaseFromModuleMigrations() throws Exception {
        String url = System.getenv("COMMERCE_MYSQL_URL");
        assumeTrue(url != null && url.matches("jdbc:mysql://127\\.0\\.0\\.1:[0-9]+/\\?.*"));
        String user = System.getenv("COMMERCE_MYSQL_USER");
        String password = System.getenv("COMMERCE_MYSQL_PASSWORD");
        root = new JdbcTemplate(new DriverManagerDataSource(url, user, password));
        schema = "trade_fw_shift_" + UUID.randomUUID().toString().replace("-", "");
        root.execute("CREATE DATABASE " + schema);
        var ds = new DriverManagerDataSource(url.replace("/?", "/" + schema + "?"), user, password);
        TradeSchemaConfig.migrate(ds, "classpath:db/n_trade");
        var configuration = new MybatisConfiguration();
        configuration.setMapUnderscoreToCamelCase(true);
        configuration.addMapper(CashShiftMapper.class);
        var factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(ds);
        factory.setConfiguration(configuration);
        var mapper = new SqlSessionTemplate(factory.getObject()).getMapper(CashShiftMapper.class);
        db = new JdbcTemplate(ds);
        var merchants = mock(MerchantQueryPort.class);
        var markets = mock(MarketPort.class);
        when(merchants.marketOf(any())).thenReturn("TW");
        when(markets.find(any())).thenReturn(Optional.of(new MarketBrief("TW", "台湾", "TWD", 0, ZONE.getId(), 1, true)));
        var json = new ObjectMapper();
        shifts = new CashShiftServiceImpl(mapper, merchants, markets, json);
        days = new DayCloseServiceImpl(mapper, shifts, merchants, markets, json);
        base = Instant.now().minus(Duration.ofHours(2));
        if (base.atZone(ZONE).getHour() == 23) base = base.minus(Duration.ofHours(1));
    }

    @AfterAll
    static void dropDatabase() {
        if (root != null) root.execute("DROP DATABASE IF EXISTS " + schema);
    }

    @Test
    void openingAShiftCreatesTheShiftItsFloatEntryAndTheBusinessDay() {
        String store = store();
        ShiftView shift = open(clerk(store), "POS-A", 1000);

        assertThat(shift.shiftNo()).startsWith("CSH");
        assertThat(shift).extracting(ShiftView::status, ShiftView::cashierNo, ShiftView::deviceNo,
                ShiftView::currency, ShiftView::openingMinor, ShiftView::expectedMinor, ShiftView::countedMinor)
                .containsExactly(ShiftStatus.OPEN, "clerk", "POS-A", "TWD", 1000L, 1000L, null);
        assertThat(shift.businessDate()).isEqualTo(date().toString());
        assertThat(shifts.entries(clerk(store), shift.shiftNo())).singleElement()
                .extracting(EntryView::kind, EntryView::amountMinor).containsExactly(EntryKind.OPENING, 1000L);
        assertThat(db.queryForMap("SELECT status,policy_no,business_date FROM ord_business_day WHERE store_no=?",
                store)).containsEntry("status", DayStatus.OPEN).containsEntry("policy_no", "NATURAL");
        assertThat(shifts.current(clerk(store)).shiftNo()).isEqualTo(shift.shiftNo());
        assertThat(shifts.current(other(store))).as("别人没有当班中的班").isNull();
        assertThat(shifts.openShiftNo(ENTITY, store, "clerk")).isEqualTo(shift.shiftNo());
    }

    @Test
    void aSecondOpenShiftForTheSameCashierOrTheSameRegisterIsRejected() {
        String store = store();
        var first = new OpenCmd("POS-A", "local-1", 1000, base);
        ShiftView shift = shifts.open(clerk(store), first);

        assertThat(shifts.open(clerk(store), first).shiftNo()).as("同一个本机班次号重发").isEqualTo(shift.shiftNo());
        rejected(() -> shifts.open(clerk(store), new OpenCmd("POS-B", "local-2", 0, base)),
                ErrorCode.SHIFT_ALREADY_OPEN);
        rejected(() -> shifts.open(other(store), new OpenCmd("POS-A", "local-3", 0, base)),
                ErrorCode.SHIFT_ALREADY_OPEN);
        rejected(() -> shifts.open(other(store), first), ErrorCode.SHIFT_ALREADY_OPEN);
        assertThat(db.queryForObject("SELECT COUNT(*) FROM ord_cash_shift WHERE store_no=?", Integer.class, store))
                .isEqualTo(1);

        // 另一位收银员在另一台机上可以同时当班；交了班之后，同一台机、同一个人都能再开
        assertThat(shifts.open(other(store), new OpenCmd("POS-B", "local-4", 0, base)).status())
                .isEqualTo(ShiftStatus.OPEN);
        shifts.close(clerk(store), new CloseCmd(shift.shiftNo(), 1000, null, null, null));
        assertThat(shifts.open(clerk(store), new OpenCmd("POS-A", "local-5", 500, null)).openingMinor())
                .isEqualTo(500);
    }

    @Test
    void expectedCashCountsOnlyThisCashiersCashInsideTheShift() {
        String store = store();
        ShiftView shift = open(clerk(store), "POS-A", 1000);
        pay(store, "clerk", "CASH", 500, "CONFIRMED", 1);
        pay(store, "clerk", "CASH", 300, "REVERSED", 2);      // 收了又退：钱进过钱箱
        pay(store, "clerk", "CASH", -300, "CONFIRMED", 3);    // 退出去的那一笔
        pay(store, "clerk", "CASH", 50, "CANCELLED", 4);      // 记错作废的
        pay(store, "clerk", "CARD", 777, "CONFIRMED", 5);     // 不是现金
        pay(store, "other", "CASH", 999, "CONFIRMED", 6);     // 别人收的
        pay(store, "clerk", "CASH", 40, "CONFIRMED", -30);    // 开班之前收的

        assertThat(shifts.current(clerk(store))).extracting(ShiftView::cashSaleMinor, ShiftView::cashRefundMinor,
                ShiftView::expectedMinor).containsExactly(800L, 300L, 1500L);
        assertThat(shifts.get(clerk(store), shift.shiftNo()).expectedMinor()).isEqualTo(1500);
    }

    @Test
    void payInsAndPayOutsMoveTheDrawerAndAreRecordedOnce() {
        String store = store();
        ShiftView shift = open(clerk(store), "POS-A", 1000);
        var in = new EntryCmd(null, EntryKind.PAY_IN, 200, Reason.CHANGE_FUND, "补零钱", "CM-1", null);

        EntryView entry = shifts.record(clerk(store), in);
        assertThat(shifts.record(clerk(store), in).entryNo()).as("同一个本机流水号重发").isEqualTo(entry.entryNo());
        shifts.record(clerk(store), new EntryCmd(shift.shiftNo(), EntryKind.PAY_OUT, 100, Reason.EXPENSE, null,
                "CM-2", null));

        assertThat(shifts.current(clerk(store))).extracting(ShiftView::payInMinor, ShiftView::payOutMinor,
                ShiftView::expectedMinor).containsExactly(200L, 100L, 1100L);
        assertThat(shifts.entries(clerk(store), shift.shiftNo())).extracting(EntryView::kind)
                .containsExactly(EntryKind.OPENING, EntryKind.PAY_IN, EntryKind.PAY_OUT);
        rejected(() -> shifts.record(clerk(store), new EntryCmd(null, EntryKind.PAY_OUT, 1101,
                Reason.BANK_DEPOSIT, null, "CM-3", null)), ErrorCode.CONFLICT);
        rejected(() -> shifts.record(clerk(store), new EntryCmd(null, EntryKind.PAY_OUT, 10,
                Reason.CHANGE_FUND, null, "CM-4", null)), ErrorCode.BAD_REQUEST);
        rejected(() -> shifts.record(clerk(store), new EntryCmd(null, EntryKind.OVER, 10, Reason.OTHER, null,
                "CM-5", null)), ErrorCode.BAD_REQUEST);
        rejected(() -> shifts.record(other(store), in), ErrorCode.NOT_FOUND);

        // 班中点钞只留记录，不动账
        assertThat(shifts.count(clerk(store), new CountCmd(null, 1090, Map.of(1000, 1, 10, 9), "待查")))
                .extracting(v -> v.purpose(), v -> v.expectedMinor(), v -> v.varianceMinor())
                .containsExactly(CountPurpose.SPOT, 1100L, -10L);
        assertThat(shifts.current(clerk(store)).expectedMinor()).isEqualTo(1100);
    }

    @Test
    void closingWithAVarianceRecordsTheCountTheShortageAndStampsTheCashRows() {
        String store = store();
        ShiftView shift = open(clerk(store), "POS-A", 1000);
        pay(store, "clerk", "CASH", 500, "CONFIRMED", 1);
        pay(store, "clerk", "CASH", -120, "CONFIRMED", 2);
        pay(store, "other", "CASH", 999, "CONFIRMED", 3);
        shifts.record(clerk(store), new EntryCmd(null, EntryKind.PAY_OUT, 300, Reason.BANK_DEPOSIT, null, "CM-1",
                null));

        ShiftView closed = shifts.close(clerk(store),
                new CloseCmd(shift.shiftNo(), 1050, Map.of(1000, 1, 50, 1), "找錯錢", null));

        assertThat(closed).extracting(ShiftView::status, ShiftView::closedBy, ShiftView::cashSaleMinor,
                ShiftView::cashRefundMinor, ShiftView::expectedMinor, ShiftView::countedMinor,
                ShiftView::varianceMinor, ShiftView::varianceReason, ShiftView::lateCashMinor)
                .containsExactly(ShiftStatus.CLOSED, "clerk", 500L, 120L, 1080L, 1050L, -30L, "找錯錢", 0L);
        assertThat(closed.closedAt()).isNotNull();
        assertThat(db.queryForMap("SELECT purpose,expected_amount,counted_amount,variance_amount,"
                + "JSON_EXTRACT(pieces,'$.\"50\"') AS fifty FROM ord_cash_count WHERE shift_no=?", shift.shiftNo()))
                .containsEntry("purpose", CountPurpose.CLOSE).containsEntry("expected_amount", 1080L)
                .containsEntry("counted_amount", 1050L).containsEntry("variance_amount", -30L)
                .containsEntry("fifty", "1");
        assertThat(shifts.entries(clerk(store), shift.shiftNo())).last()
                .extracting(EntryView::kind, EntryView::amountMinor).containsExactly(EntryKind.SHORT, 30L);
        assertThat(db.queryForList("SELECT recorded_by FROM ord_payment WHERE store_no=? AND cash_shift_no=?",
                String.class, store, shift.shiftNo())).as("只有本班的现金写上了班次号")
                .containsExactlyInAnyOrder("clerk", "clerk");
        assertThat(db.queryForMap("SELECT cash_sale_amount,cash_refund_amount,open_cashier_key,open_device_key"
                + " FROM ord_cash_shift WHERE shift_no=?", shift.shiftNo()))
                .containsEntry("cash_sale_amount", 500L).containsEntry("cash_refund_amount", 120L)
                .containsEntry("open_cashier_key", null).containsEntry("open_device_key", null);

        // 已交的班：再交返回原结果，不能再存取
        assertThat(shifts.close(clerk(store), new CloseCmd(shift.shiftNo(), 9999, null, null, null)).countedMinor())
                .isEqualTo(1050);
        rejected(() -> shifts.record(clerk(store), new EntryCmd(shift.shiftNo(), EntryKind.PAY_IN, 10,
                Reason.OTHER, null, "CM-9", null)), ErrorCode.CONFLICT);
        assertThat(shifts.current(clerk(store))).isNull();
    }

    @Test
    void someoneElsesShiftNeedsThePermissionAndAManagerCanCloseItForThem() {
        String store = store();
        ShiftView shift = open(clerk(store), "POS-A", 1000);
        Counter stranger = other(store);

        rejected(() -> shifts.get(stranger, shift.shiftNo()), ErrorCode.BIZ_ROLE_FORBIDDEN);
        rejected(() -> shifts.entries(stranger, shift.shiftNo()), ErrorCode.BIZ_ROLE_FORBIDDEN);
        rejected(() -> shifts.record(stranger, new EntryCmd(shift.shiftNo(), EntryKind.PAY_OUT, 10, Reason.EXPENSE,
                null, "CM-1", null)), ErrorCode.BIZ_ROLE_FORBIDDEN);
        rejected(() -> shifts.close(stranger, new CloseCmd(shift.shiftNo(), 1000, null, null, null)),
                ErrorCode.BIZ_ROLE_FORBIDDEN);
        assertThat(shifts.list(stranger, date())).as("没有权限只列自己的").isEmpty();
        rejected(() -> shifts.get(new Counter(ENTITY, store(), "manager", true), shift.shiftNo()),
                ErrorCode.NOT_FOUND);
        assertThat(shifts.current(clerk(store)).status()).as("被拒之后班没被动过").isEqualTo(ShiftStatus.OPEN);

        Counter manager = new Counter(ENTITY, store, "manager", true);
        assertThat(shifts.list(manager, date())).extracting(ShiftView::shiftNo).containsExactly(shift.shiftNo());
        assertThat(shifts.close(manager, new CloseCmd(shift.shiftNo(), 1000, null, null, null)))
                .extracting(ShiftView::status, ShiftView::cashierNo, ShiftView::closedBy)
                .containsExactly(ShiftStatus.CLOSED, "clerk", "manager");
    }

    @Test
    void dayCloseNeedsEveryShiftHandedOverThenFreezesTheStoreTotalsOnce() {
        String store = store();
        Counter manager = new Counter(ENTITY, store, "manager", true);
        ShiftView first = open(clerk(store), "POS-A", 1000);
        ShiftView second = open(other(store), "POS-B", 2000);
        pay(store, "clerk", "CASH", 500, "CONFIRMED", 1);
        pay(store, "other", "CASH", 800, "CONFIRMED", 2);
        pay(store, "other", "CASH", -100, "CONFIRMED", 3);
        pay(store, "ghost", "CASH", 70, "CONFIRMED", 4);      // 没开班的人收的现金
        shifts.record(other(store), new EntryCmd(null, EntryKind.PAY_IN, 300, Reason.OWNER_DEPOSIT, null, "CM-1",
                null));
        shifts.close(clerk(store), new CloseCmd(first.shiftNo(), 1490, null, "待查", null));

        assertThat(days.get(manager, date())).extracting(DayView::status, DayView::closeNo, DayView::shiftCount,
                DayView::openShiftCount, DayView::unassignedCashMinor)
                .containsExactly(DayStatus.OPEN, null, 2, 1, 70L);
        rejected(() -> days.close(manager, date()), ErrorCode.DAY_CLOSE_SHIFT_OPEN);
        rejected(() -> days.close(manager, LocalDate.now(ZONE).plusDays(1)), ErrorCode.BAD_REQUEST);
        shifts.close(other(store), new CloseCmd(second.shiftNo(), 3000, null, null, null));

        DayView day = days.close(manager, date());

        assertThat(day.closeNo()).startsWith("DCL");
        assertThat(day).extracting(DayView::status, DayView::currency, DayView::shiftCount, DayView::openShiftCount,
                DayView::openingMinor, DayView::cashSaleMinor, DayView::cashRefundMinor, DayView::payInMinor,
                DayView::payOutMinor, DayView::expectedMinor, DayView::countedMinor, DayView::varianceMinor,
                DayView::lateCashMinor, DayView::unassignedCashMinor, DayView::lateAfterCloseMinor,
                DayView::closedBy)
                .containsExactly(DayStatus.CLOSED, "TWD", 2, 0, 3000L, 1300L, 100L, 300L, 0L, 4500L, 4490L, -10L,
                        0L, 70L, 0L, "manager");
        assertThat(day.shifts()).hasSize(2);
        assertThat(days.close(manager, date()).closeNo()).as("重复日结返回同一张").isEqualTo(day.closeNo());
        assertThat(days.get(manager, date()).closeNo()).isEqualTo(day.closeNo());
        assertThat(days.list(manager, null, null)).extracting(DayView::closeNo).containsExactly(day.closeNo());
        assertThat(db.queryForMap("SELECT status,JSON_UNQUOTE(JSON_EXTRACT(current_close_refs,'$.TWD')) AS ref"
                + " FROM ord_business_day WHERE store_no=?", store))
                .containsEntry("status", DayStatus.CLOSED).containsEntry("ref", day.closeNo());
        assertThat(db.queryForObject("SELECT COUNT(*) FROM ord_day_close WHERE store_no=?", Integer.class, store))
                .isEqualTo(1);

        // 已日结的营业日不能再开班
        rejected(() -> shifts.open(clerk(store), new OpenCmd("POS-A", "after-close", 0, base)),
                ErrorCode.SHIFT_DAY_CLOSED);
    }

    @Test
    void cashUploadedAfterHandoverIsShownAsLateWithoutChangingTheFrozenNumbers() {
        String store = store();
        Counter manager = new Counter(ENTITY, store, "manager", true);
        ShiftView shift = open(clerk(store), "POS-A", 1000);
        pay(store, "clerk", "CASH", 500, "CONFIRMED", 1);
        shifts.close(clerk(store), new CloseCmd(shift.shiftNo(), 1500, null, null, null));

        pay(store, "clerk", "CASH", 200, "CONFIRMED", 5);     // 离线收的，交班后才补传，实收时间在班里

        assertThat(shifts.get(clerk(store), shift.shiftNo())).extracting(ShiftView::cashSaleMinor,
                ShiftView::expectedMinor, ShiftView::varianceMinor, ShiftView::lateCashMinor)
                .containsExactly(500L, 1500L, 0L, 200L);
        assertThat(days.get(manager, date())).extracting(DayView::lateCashMinor, DayView::unassignedCashMinor)
                .as("归得到班的不算「不属于任何班次」").containsExactly(200L, 0L);

        DayView day = days.close(manager, date());

        assertThat(day).extracting(DayView::cashSaleMinor, DayView::lateCashMinor, DayView::lateAfterCloseMinor)
                .containsExactly(500L, 200L, 0L);
        assertThat(db.queryForObject("SELECT COUNT(*) FROM ord_payment WHERE store_no=? AND cash_shift_no=?",
                Integer.class, store, shift.shiftNo())).as("日结时补进来的也写上了班次号").isEqualTo(2);

        pay(store, "clerk", "CASH", 60, "CONFIRMED", 6);      // 日结之后才补到
        assertThat(days.get(manager, date())).extracting(DayView::lateCashMinor, DayView::lateAfterCloseMinor)
                .as("日结单不改，多出来的现算").containsExactly(200L, 60L);
    }

    // ------------------------------------------------------------------ 夹具

    private static String store() {
        return "S" + SEQ.incrementAndGet();
    }

    private static Counter clerk(String store) {
        return new Counter(ENTITY, store, "clerk", false);
    }

    private static Counter other(String store) {
        return new Counter(ENTITY, store, "other", false);
    }

    private static LocalDate date() {
        return base.atZone(ZONE).toLocalDate();
    }

    private static ShiftView open(Counter counter, String device, long opening) {
        return shifts.open(counter, new OpenCmd(device, "local-" + UUID.randomUUID(), opening, base));
    }

    /** 收款链会写出的一行：{@code minutes} 是相对各用例开班时间的分钟数。 */
    private static void pay(String store, String cashier, String method, long amount, String status, int minutes) {
        db.update("INSERT INTO ord_payment (tenant_no,record_no,entity_no,store_no,amount_minor,currency,method,"
                        + "source,purpose,received_at,status,recorded_by) VALUES ('MAIN',?,?,?,?,'TWD',?,'OFFLINE','PAY',?,?,?)",
                "R" + UUID.randomUUID().toString().replace("-", "").substring(0, 24), ENTITY, store, amount, method,
                LocalDateTime.ofInstant(base.plus(Duration.ofMinutes(minutes)), ZoneOffset.UTC), status, cashier);
    }

    private static void rejected(ThrowingCallable call, ErrorCode code) {
        assertThatThrownBy(call).isInstanceOfSatisfying(BizException.class,
                e -> assertThat(e.errorCode()).isEqualTo(code));
    }
}
