package ai.neargo.shop.trade.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.common.data.scope.DataScopeHandler;
import ai.neargo.common.data.scope.DataScopeTableRegistry;
import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.auth.ScopeDim;
import ai.neargo.shop.spi.pay.MarketPort;
import ai.neargo.shop.spi.pay.MarketPort.MarketBrief;
import ai.neargo.shop.spi.user.MerchantQueryPort;
import ai.neargo.shop.trade.mapper.CashShiftMapper;
import ai.neargo.shop.trade.mapper.CashShiftMapper.Sales;
import ai.neargo.shop.trade.mapper.CashShiftMapper.ShiftRow;
import ai.neargo.shop.trade.payment.OrderPaymentCodes.Purpose;
import ai.neargo.shop.trade.payment.OrderPaymentCodes.RefundKind;
import ai.neargo.shop.trade.payment.OrderPaymentCodes.Source;
import ai.neargo.shop.trade.payment.OrderPaymentCodes.Status;
import ai.neargo.shop.trade.service.CashShiftCodes.ShiftStatus;
import ai.neargo.shop.trade.service.CashShiftService.Counter;
import ai.neargo.shop.trade.service.CashShiftService.MethodMoney;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.DataPermissionInterceptor;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSession;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import tools.jackson.databind.json.JsonMapper;

/** 一个班按付款方式收了、退了多少，优惠多少（TDD-Pocket只读数据补充 AC6）。直接跑 {@link CashShiftMapper} 的 SQL */
class CashShiftMoneyTest {

    private static final LocalDateTime OPENED = LocalDateTime.of(2026, 12, 23, 1, 0);
    private static final LocalDateTime CLOSED = OPENED.plusHours(8);
    private static final Counter DESK = new Counter("E1", "S1", "SF-1", false);
    private static final ShiftRow MORNING = shift("CS-1", "SF-1", OPENED);
    private static final ShiftRow EVENING = shift("CS-2", "SF-2", CLOSED);

    private JdbcTemplate db;
    private SqlSession session;
    private CashShiftMapper shifts;

    @BeforeEach
    void open() {
        var ds = new DriverManagerDataSource("jdbc:h2:mem:shift_money_" + UUID.randomUUID()
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
        db = new JdbcTemplate(ds);
        db.execute("CREATE TABLE ord_payment(tenant_no VARCHAR(32) DEFAULT 'MAIN',entity_no VARCHAR(32) DEFAULT 'E1',"
                + "store_no VARCHAR(32) DEFAULT 'S1',store_order_no VARCHAR(32),pay_order_no VARCHAR(32),"
                + "amount_minor BIGINT,currency CHAR(3) DEFAULT 'TWD',method VARCHAR(16),biz_type VARCHAR(16),"
                + "source VARCHAR(16),purpose VARCHAR(16),note VARCHAR(400),received_at DATETIME(3),"
                + "status VARCHAR(10),recorded_by VARCHAR(32),cash_shift_no VARCHAR(32),deleted INT DEFAULT 0)");
        db.execute("CREATE TABLE ord_terminal_payment(tenant_no VARCHAR(32),pay_order_no VARCHAR(32),"
                + "operator_no VARCHAR(32))");
        db.execute("CREATE TABLE ord_store_order(tenant_no VARCHAR(32),store_order_no VARCHAR(32),"
                + "order_kind VARCHAR(16),discount_amount BIGINT,status VARCHAR(16),deleted INT,user_no VARCHAR(32))");
        db.execute("CREATE TABLE ord_cash_shift(id BIGINT AUTO_INCREMENT PRIMARY KEY,tenant_no VARCHAR(32),"
                + "entity_no VARCHAR(32),store_no VARCHAR(32),shift_no VARCHAR(32),day_no VARCHAR(32),"
                + "business_date DATE,device_no VARCHAR(32),device_shift_id VARCHAR(32),cashier_no VARCHAR(32),"
                + "currency CHAR(3),status VARCHAR(16),opened_at DATETIME(3),closed_at DATETIME(3),"
                + "closed_by VARCHAR(32),close_count_no VARCHAR(32),cash_sale_amount BIGINT,cash_refund_amount BIGINT)");
        db.execute("CREATE TABLE ord_cash_entry(tenant_no VARCHAR(32),entity_no VARCHAR(32),store_no VARCHAR(32),"
                + "shift_no VARCHAR(32),kind VARCHAR(16),amount BIGINT)");
        // 与线上同一道数据范围；登记的列照抄 DataScopeRegistration 里订单表那一行
        var scopes = new DataScopeTableRegistry();
        scopes.register("ord_store_order", Map.of(ScopeDim.SELF, "user_no", ScopeDim.MERCHANT, "entity_no"));
        var scope = new MybatisPlusInterceptor();
        scope.addInnerInterceptor(new DataPermissionInterceptor(new DataScopeHandler(scopes)));
        var config = new Configuration(new Environment("t", new JdbcTransactionFactory(), ds));
        config.setMapUnderscoreToCamelCase(true);
        config.addInterceptor(scope);
        config.addMapper(CashShiftMapper.class);
        session = new SqlSessionFactoryBuilder().build(config).openSession(true);
        shifts = session.getMapper(CashShiftMapper.class);
    }

    @AfterEach
    void close() {
        DataScopeContext.clear();
        session.close();
    }

    @Test
    void theShiftSplitsWhatItTookAndGaveBackByMethod() {
        cash("SO1", 1000, "SF-1", 1);
        cash("SO2", 500, "SF-1", 2);
        cash("SO1", -300, "SF-1", 3);
        cash("SO3", 9000, "SF-2", 3);          // 别人收的
        cash("SO4", 7000, "SF-1", 9);          // 交班以后
        card("SO5", 2000, "SF-1", 1);
        card("SO6", 8000, "SF-2", 1);          // 别人发起的
        row("SO5", null, -2000, "CARD", Source.STORE_COLLECT, Purpose.REFUND, RefundKind.REFUND, "SF-1", 4);
        row("SO5", null, -70, "CARD", Source.STORE_COLLECT, Purpose.REFUND, RefundKind.RETURN, "SF-1", 4);
        row("SO7", "PO-7", 6000, "WECHAT", Source.ONLINE, Purpose.PAY, null, null, 2);   // 顾客自己付的

        assertThat(shifts.moneyByMethod(DESK, MORNING, CLOSED)).containsExactly(
                new MethodMoney("CARD", 1, 2000, 2000, 70, 1), new MethodMoney("CASH", 2, 1500, 300, 0, 1));
        var cash = shifts.cash(DESK, MORNING, "TWD", CLOSED);
        assertThat(cash.sale()).isEqualTo(1500);
        assertThat(cash.refund()).isEqualTo(300);
    }

    /** 交班时写了班次号的，按班次号认 */
    @Test
    void aStampedRowBelongsToItsShift() {
        cash("SO1", 1000, "SF-1", 1);
        db.update("UPDATE ord_payment SET cash_shift_no='CS-9'");
        assertThat(shifts.moneyByMethod(DESK, MORNING, CLOSED)).isEmpty();
        db.update("UPDATE ord_payment SET cash_shift_no='CS-1', recorded_by='SF-8'");
        session.clearCache();
        assertThat(shifts.moneyByMethod(DESK, MORNING, CLOSED)).hasSize(1);
    }

    /** 冲正的收款当时进过钱箱，要算；作废的没收过，不算 */
    @Test
    void reversedMoneyCountsAndCancelledDoesNot() {
        cash("SO1", 1000, "SF-1", 1);
        db.update("UPDATE ord_payment SET status=?", Status.REVERSED);
        cash("SO2", 400, "SF-1", 1);
        db.update("UPDATE ord_payment SET status=? WHERE store_order_no='SO2'", Status.CANCELLED);
        assertThat(shifts.moneyByMethod(DESK, MORNING, CLOSED)).singleElement()
                .extracting(MethodMoney::collectedMinor).isEqualTo(1000L);
    }

    @Test
    void ordersAndDiscountGoToTheShiftThatTookTheLastPayment() {
        order("SO1", 100, "COMPLETED");
        order("SO2", 40, "COMPLETED");
        order("SO3", 7000, "CANCELLED");
        cash("SO1", 500, "SF-1", 1);
        card("SO1", 400, "SF-1", 2);           // 同一班分两次收，优惠只算一次
        cash("SO2", 300, "SF-1", 3);
        cash("SO2", 300, "SF-2", 9);           // 尾款由晚班收
        cash("SO3", 300, "SF-1", 3);
        cash("SO1", -50, "SF-1", 4);           // 退款不影响优惠

        assertThat(shifts.sales(DESK, MORNING, CLOSED)).isEqualTo(new Sales(1, 100));
        assertThat(shifts.sales(DESK, EVENING, CashShiftServiceImpl.OPEN_END)).isEqualTo(new Sales(1, 40));
    }

    static Stream<Arguments> cashiers() {
        return Stream.of(
                Arguments.of("店主：登录号与员工号不同", LoginUser.merchantByUser("U-9", "店主")),
                Arguments.of("员工：登录号就是员工号", LoginUser.merchant("SF-1", "收银员")));
    }

    /** 商户会话的数据范围是「本人」，对着订单上的买家号；班次数的是店里的单，谁登录都一样（D31） */
    @ParameterizedTest(name = "{0}")
    @MethodSource("cashiers")
    void whoeverIsLoggedInSeesEveryOrderOfTheShift(String who, LoginUser user) {
        db.update("INSERT INTO ord_cash_shift(tenant_no,entity_no,store_no,shift_no,business_date,cashier_no,currency,"
                + "status,opened_at) VALUES('MAIN','E1','S1','CS-1',?,'SF-1','TWD',?,?)", OPENED.toLocalDate(),
                ShiftStatus.OPEN, OPENED);
        order("SO1", 100, "COMPLETED");
        order("SO2", 40, "COMPLETED");
        db.update("UPDATE ord_store_order SET user_no='BUYER-1' WHERE store_order_no='SO2'");
        cash("SO1", 500, "SF-1", 1);
        cash("SO2", 300, "SF-1", 2);
        DataScopeContext.set(user.dataScope());

        var view = service().get(DESK, "CS-1");

        assertThat(view.orderCount()).isEqualTo(2);
        assertThat(view.discountMinor()).isEqualTo(140);
        assertThat(view.moneyByMethod()).containsExactly(new MethodMoney("CASH", 2, 800, 0, 0, 0));
        assertThat(view.cashSaleMinor()).isEqualTo(800);
    }

    private CashShiftServiceImpl service() {
        var merchants = mock(MerchantQueryPort.class);
        when(merchants.marketOf("E1")).thenReturn("TW");
        var markets = mock(MarketPort.class);
        when(markets.find("TW")).thenReturn(
                Optional.of(new MarketBrief("TW", "台湾", "TWD", 0, "Asia/Taipei", 1, true)));
        return new CashShiftServiceImpl(shifts, merchants, markets, JsonMapper.builder().build());
    }

    /** 收款终端与外接刷卡机在库里都是 CARD，看钱是不是店员记的 */
    @Test
    void theExternalCardMachineIsToldApartFromTheTerminal() {
        card("SO1", 2000, "SF-1", 1);
        assertThat(shifts.externalCard(DESK, MORNING, CLOSED)).isNull();
        session.clearCache();
        row("SO2", null, 700, "CARD", Source.OFFLINE, Purpose.PAY, null, "SF-1", 1);
        row("SO2", null, -200, "CARD", Source.OFFLINE, Purpose.REFUND, RefundKind.REFUND, "SF-1", 2);
        row("SO3", null, 900, "CARD", Source.OFFLINE, Purpose.PAY, null, "SF-2", 1);     // 别人记的
        cash("SO4", 50, "SF-1", 1);

        assertThat(shifts.externalCard(DESK, MORNING, CLOSED)).isEqualTo(new MethodMoney("CARD", 1, 700, 200, 0, 1));
        assertThat(shifts.moneyByMethod(DESK, MORNING, CLOSED)).contains(new MethodMoney("CARD", 2, 2700, 200, 0, 1));
    }

    private static ShiftRow shift(String no, String cashier, LocalDateTime openedAt) {
        return new ShiftRow(no, "D1", openedAt.toLocalDate(), "POS-1", "L1", cashier, "TWD", ShiftStatus.OPEN,
                openedAt, null, null, null, null, null);
    }

    private void order(String no, long discount, String status) {
        db.update("INSERT INTO ord_store_order VALUES('MAIN',?,'NORMAL',?,?,0,NULL)", no, discount, status);
    }

    private void cash(String order, long amount, String by, int hours) {
        row(order, null, amount, "CASH", Source.OFFLINE, Purpose.PAY, null, by, hours);
    }

    /** 刷卡收款行不写收款人，发起的人在收款尝试上 */
    private void card(String order, long amount, String by, int hours) {
        db.update("INSERT INTO ord_terminal_payment VALUES('MAIN',?,?)", "PO-" + order, by);
        row(order, "PO-" + order, amount, "CARD", Source.STORE_COLLECT, Purpose.PAY, null, null, hours);
    }

    private void row(String order, String payOrder, long amount, String method, String source, String purpose,
                     String note, String by, int hours) {
        db.update("INSERT INTO ord_payment(store_order_no,pay_order_no,amount_minor,method,source,purpose,note,"
                + "received_at,status,recorded_by) VALUES(?,?,?,?,?,?,?,?,?,?)", order, payOrder, amount, method, source,
                purpose, note, OPENED.plusHours(hours), Status.CONFIRMED, by);
    }
}
