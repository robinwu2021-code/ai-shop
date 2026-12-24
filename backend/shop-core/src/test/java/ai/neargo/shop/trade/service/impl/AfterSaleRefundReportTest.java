package ai.neargo.shop.trade.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ai.neargo.shop.common.time.BusinessCalendar;
import ai.neargo.shop.spi.user.UserQueryPort;
import ai.neargo.shop.trade.entity.OrdAfterSale;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.mapper.MoneySummaryMapper;
import ai.neargo.shop.trade.order.mapper.AfterSaleMapper;
import ai.neargo.shop.trade.order.mapper.AfterSaleRefundMapper;
import ai.neargo.shop.trade.order.mapper.OrderItemMapper;
import ai.neargo.shop.trade.order.mapper.OrderStatusLogMapper;
import ai.neargo.shop.trade.order.mapper.PaymentMapper;
import ai.neargo.shop.trade.order.mapper.StoreOrderMapper;
import ai.neargo.shop.trade.payment.OrderPaymentCodes.Purpose;
import ai.neargo.shop.trade.payment.OrderPaymentCodes.RefundKind;
import ai.neargo.shop.trade.payment.OrderPaymentCodes.Source;
import ai.neargo.shop.trade.payment.OrderPaymentCodes.Status;
import ai.neargo.shop.trade.payment.OrderPaymentTimes;
import ai.neargo.shop.trade.service.MerchantOrderService.DailyAgg;
import ai.neargo.shop.trade.service.MoneySummaryService;
import ai.neargo.shop.trade.service.MoneySummaryService.Money;
import ai.neargo.shop.trade.service.OrderService;
import ai.neargo.shop.trade.support.StoreCalendars;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * 线上售后的一笔退款，在经营汇总与经营日报里各只算一次（TDD-售后退款走统一退款单 §2.7）。
 *
 * <p>旧执行只记在售后单上；走统一退款单的另有负数收款行，那时只从收款行算。内存库跑真实 SQL。
 */
class AfterSaleRefundReportTest {

    private static final LocalDate DAY = LocalDate.of(2026, 12, 4);
    /** 台北 12-04 12:00 */
    private static final Instant NOON = Instant.parse("2026-12-04T04:00:00Z");

    private JdbcTemplate db;
    private MoneySummaryMapper money;
    private MerchantOrderServiceImpl orders;

    @BeforeEach
    void setUp() throws Exception {
        var dataSource = new DriverManagerDataSource("jdbc:h2:mem:after_sale_report_" + UUID.randomUUID()
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
        db = new JdbcTemplate(dataSource);
        var configuration = new MybatisConfiguration();
        configuration.addMapper(MoneySummaryMapper.class);
        configuration.addMapper(AfterSaleMapper.class);
        configuration.addMapper(StoreOrderMapper.class);
        var factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(dataSource);
        factory.setConfiguration(configuration);
        var session = new SqlSessionTemplate(factory.getObject());
        createTable(OrdAfterSale.class);
        createTable(OrdSubOrder.class);
        db.execute("CREATE TABLE ord_payment(tenant_no VARCHAR(32),entity_no VARCHAR(32),store_no VARCHAR(32),"
                + "store_order_no VARCHAR(32),amount_minor BIGINT,currency CHAR(3),method VARCHAR(16),"
                + "biz_type VARCHAR(16),source VARCHAR(16),purpose VARCHAR(16),note VARCHAR(400),"
                + "received_at DATETIME(3),status VARCHAR(10),created_at DATETIME(3),deleted INT)");
        db.execute("CREATE TABLE ord_refund_obligation(tenant_no VARCHAR(32),execution_no VARCHAR(32),"
                + "after_sale_no VARCHAR(32),store_order_no VARCHAR(32),kind VARCHAR(24),amount_minor BIGINT,"
                + "state VARCHAR(10),deleted INT)");
        db.update("INSERT INTO ord_store_order(tenant_no,entity_no,store_no,store_order_no,order_channel,order_kind,"
                + "currency,pay_amount,status,deleted) VALUES('MAIN','E1','S1','SO1','ONLINE','SALE','TWD',900,"
                + "'COMPLETED',0)");
        money = session.getMapper(MoneySummaryMapper.class);
        orders = new MerchantOrderServiceImpl(session.getMapper(StoreOrderMapper.class), mock(OrderItemMapper.class),
                mock(PaymentMapper.class), mock(OrderService.class), mock(OrderStatusLogMapper.class),
                mock(UserQueryPort.class), session.getMapper(AfterSaleMapper.class), null);
        ReflectionTestUtils.setField(orders, "moneySummaries", money);
    }

    /** 开关关着：没有方案，也没有负数收款行，仍从售后单算 */
    @Test
    void theOldExecutionIsCountedFromTheAfterSale() {
        afterSale("AS1", 150);
        obligation("RF-AS1", "AS1", "CASH", 150);

        assertRefunded(150, 1);
    }

    /** 开关打开：钱在收款行上，售后单不再算一遍 */
    @Test
    void theUnifiedRefundIsCountedOnce() {
        unified("AS1", 150);

        assertRefunded(150, 1);
    }

    /** 同一张单同一刻、同样金额的几笔，靠售后单号认，谁也不会被当成重复 */
    @Test
    void equalRefundsAtTheSameMomentAreNotMistakenForOne() {
        afterSale("AS1", 150);
        obligation("RF-AS1", "AS1", "CASH", 150);
        unified("AS2", 150);
        // 店员按单退的，没有售后
        obligation("SRX-CLERK", null, "COLLECT", 150);
        paidBack(150);

        assertRefunded(450, 3);
    }

    /** 方案定了、钱还没退成：售后单没有退款时间，收款行也没有，两边都不算 */
    @Test
    void nothingIsCountedBeforeTheMoneyLeaves() {
        afterSale("AS1", 150);
        db.update("UPDATE ord_after_sale SET refunded_at=NULL");
        obligation("ASR-AS1", "AS1", AfterSaleRefundMapper.KIND, 150);

        assertRefunded(0, 0);
    }

    /** 零元售后没有收款行，照旧从售后单数一笔，金额为 0 */
    @Test
    void aZeroRefundIsStillOneRefund() {
        afterSale("AS1", 0);
        obligation("ASR-AS1", "AS1", AfterSaleRefundMapper.KIND, 0);

        assertRefunded(0, 1);
    }

    /** 没有接收款记录的部署：日报只有售后单一个来源，不能排除 */
    @Test
    void withoutThePaymentJournalTheAfterSaleStillCounts() {
        unified("AS1", 150);
        ReflectionTestUtils.setField(orders, "moneySummaries", null);

        assertThat(orders.dailyStoreAggregates(DAY, DAY)).singleElement().extracting(DailyAgg::refundMinor)
                .isEqualTo(150L);
    }

    /** 日报与门店首页是同一套数：优惠、实收、退款都相等，储值充值不算营业额，用余额付的算 */
    @Test
    void theDailyReportSaysTheSameAsTheHomePage() {
        order("SO2", "STORE", 500, 60, DAY.atTime(12, 0));
        paid("CASH", "SUB_ORDER", 500);
        paid("STORED_VALUE", "SUB_ORDER", 300);
        paid("CASH", "SV_RECHARGE", 1000);
        unified("AS1", 150);
        afterSale("AS2", 40);
        obligation("RF-AS2", "AS2", "CASH", 40);

        var home = homePage().business();
        assertThat(home).isEqualTo(new MoneySummaryService.Business(1, 500, 60, 800, 190, 0, 2));
        assertThat(orders.dailyStoreAggregates(DAY, DAY)).singleElement().satisfies(d -> {
            assertThat(d.orders()).isEqualTo(1);
            assertThat(d.gmvMinor()).isEqualTo(home.soldMinor());
            assertThat(d.discountMinor()).isEqualTo(home.discountMinor());
            assertThat(d.refundMinor()).isEqualTo(home.refundedMinor());
            assertThat(d.refundOrders()).isEqualTo(2);
            assertThat(d.receivedMinor()).isEqualTo(home.receivedMinor()).isEqualTo(610);
        });
    }

    /** 离线单按下单那天算，不按补传那天，与首页一致 */
    @Test
    void anOfflineOrderBelongsToTheDayItWasSold() {
        order("SO2", "STORE", 500, 0, DAY.atTime(12, 0));
        db.update("UPDATE ord_store_order SET created_at=? WHERE store_order_no='SO2'", DAY.plusDays(2).atTime(9, 0));

        assertThat(orders.dailyStoreAggregates(DAY, DAY.plusDays(2))).singleElement()
                .extracting(DailyAgg::statDate).isEqualTo(DAY);
    }

    // ------------------------------------------------------------------ 夹具

    private MoneySummaryService.Summary homePage() {
        var calendars = mock(StoreCalendars.class);
        when(calendars.of("E1")).thenReturn(BusinessCalendar.current());
        return new MoneySummaryServiceImpl(money, calendars).summary("E1", null, DAY, DAY);
    }

    private void order(String no, String channel, long pay, long discount, LocalDateTime checkoutAt) {
        db.update("INSERT INTO ord_store_order(tenant_no,entity_no,store_no,store_order_no,order_channel,order_kind,"
                + "currency,pay_amount,discount_amount,status,checkout_at,created_at,deleted)"
                + " VALUES('MAIN','E1','S1',?,?,'SALE','TWD',?,?,'COMPLETED',?,?,0)", no, channel, pay, discount,
                checkoutAt, checkoutAt);
    }

    private void paid(String method, String bizType, long amount) {
        var at = OrderPaymentTimes.utc(NOON);
        db.update("INSERT INTO ord_payment VALUES('MAIN','E1','S1','SO2',?,'TWD',?,?,?,?,NULL,?,?,?,0)", amount,
                method, bizType, Source.OFFLINE, Purpose.PAY, at, Status.CONFIRMED, at);
    }

    private void assertRefunded(long minor, int count) {
        assertThat(homePage().money().stream().mapToLong(Money::refundedMinor).sum()).as("经营汇总").isEqualTo(minor);
        var daily = orders.dailyStoreAggregates(DAY, DAY);
        assertThat(daily.stream().mapToLong(DailyAgg::refundMinor).sum()).as("经营日报金额").isEqualTo(minor);
        assertThat(daily.stream().mapToInt(DailyAgg::refundOrders).sum()).as("经营日报笔数").isEqualTo(count);
    }

    /** 统一退款单退成之后库里的样子：售后单、方案、退款单一笔、负数收款行 */
    private void unified(String afterSaleNo, long amount) {
        afterSale(afterSaleNo, amount);
        obligation("ASR-" + afterSaleNo, afterSaleNo, AfterSaleRefundMapper.KIND, amount);
        obligation("SRX-" + afterSaleNo, afterSaleNo, "COLLECT", amount);
        paidBack(amount);
    }

    private void afterSale(String no, long amount) {
        db.update("INSERT INTO ord_after_sale(after_sale_no,store_order_no,entity_no,status,refund_minor,refunded_at,"
                + "deleted) VALUES(?,'SO1','E1','REFUNDED',?,?,0)", no, amount, NOON.toEpochMilli());
    }

    private void obligation(String executionNo, String afterSaleNo, String kind, long amount) {
        db.update("INSERT INTO ord_refund_obligation VALUES('MAIN',?,?,'SO1',?,?,'SUCCEEDED',0)", executionNo,
                afterSaleNo, kind, amount);
    }

    private void paidBack(long amount) {
        var at = OrderPaymentTimes.utc(NOON);
        db.update("INSERT INTO ord_payment VALUES('MAIN','E1','S1','SO1',?,'TWD',NULL,'SUB_ORDER',?,?,?,?,?,?,0)",
                -amount, Source.ONLINE, Purpose.REFUND, RefundKind.REFUND, at, Status.CONFIRMED, at);
    }

    /** 按实体的列建表：查询会取全部列 */
    private void createTable(Class<?> entity) {
        var table = TableInfoHelper.getTableInfo(entity);
        String columns = table.getFieldList().stream().map(f -> f.getColumn() + " " + type(f.getPropertyType()))
                .collect(Collectors.joining(","));
        db.execute("CREATE TABLE " + table.getTableName() + "(id BIGINT AUTO_INCREMENT PRIMARY KEY," + columns + ")");
    }

    private static String type(Class<?> java) {
        if (java == LocalDateTime.class) return "DATETIME(3)";
        if (java == Boolean.class) return "BOOLEAN";
        return Number.class.isAssignableFrom(java) || java.isPrimitive() ? "BIGINT" : "VARCHAR(400)";
    }
}
