package ai.neargo.shop.trade.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ai.neargo.shop.store.mapper.PaymentMappers.TerminalPaymentMapper;
import ai.neargo.shop.trade.delivery.OrderLineDelivery;
import ai.neargo.shop.trade.entity.OrdItem;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.mapper.OpsStoreOrderMapper;
import ai.neargo.shop.trade.mapper.StoreOrderRefundMapper;
import ai.neargo.shop.trade.mapper.TradeMappers;
import ai.neargo.shop.trade.payment.OrderPaymentCodes.Purpose;
import ai.neargo.shop.trade.payment.OrderPaymentCodes.Source;
import ai.neargo.shop.trade.payment.OrderPaymentCodes.Status;
import ai.neargo.shop.trade.service.OrderPageQueryService.Query;
import ai.neargo.shop.trade.service.OrderPageQueryService.Row;
import ai.neargo.shop.trade.service.PaymentExceptionNotices;
import ai.neargo.shop.trade.support.StoreCalendars;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSession;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/** 订单列表每行的收款方式（TDD-线下非现金收款的退款 §2.1）；收款行走真的 SQL */
class OrderListPaymentMethodsTest {

    private JdbcTemplate db;
    private SqlSession session;

    private final TradeMappers.OrderItemMapper items = mock(TradeMappers.OrderItemMapper.class);

    @BeforeEach
    void open() {
        var ds = new DriverManagerDataSource("jdbc:h2:mem:list_methods_" + UUID.randomUUID()
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
        db = new JdbcTemplate(ds);
        db.execute("CREATE TABLE ord_payment(id BIGINT AUTO_INCREMENT PRIMARY KEY,tenant_no VARCHAR(32) DEFAULT 'MAIN',"
                + "store_order_no VARCHAR(32),source VARCHAR(16),method VARCHAR(16),purpose VARCHAR(16),"
                + "status VARCHAR(10),deleted INT DEFAULT 0)");
        var config = new Configuration(new Environment("t", new JdbcTransactionFactory(), ds));
        config.setMapUnderscoreToCamelCase(true);
        config.addMapper(OpsStoreOrderMapper.class);
        session = new SqlSessionFactoryBuilder().build(config).openSession(true);
    }

    @AfterEach
    void close() {
        session.close();
    }

    /** 两种刷卡在库里都是 CARD，靠钱从哪条路进来区分；{@code paySummary} 是旧字段，保持原来的写法 */
    @Test
    void theStoresOwnCardMachineIsToldApartFromTheTerminal() {
        paid(Source.OFFLINE, "CARD");
        assertThat(row(null)).returns(List.of("EXTERNAL_POS"), Row::paymentMethods).returns("CARD", Row::paySummary);
    }

    @Test
    void aTerminalCardPaymentStaysCard() {
        paid(Source.STORE_COLLECT, "CARD");
        assertThat(row(null)).returns(List.of("CARD"), Row::paymentMethods).returns("CARD", Row::paySummary);
    }

    /** 与订单详情 {@code paymentMethod} 同一套词 */
    @Test
    void aTransferUsesTheWordTheDetailUses() {
        paid(Source.OFFLINE, "TRANSFER");
        assertThat(row(null)).returns(List.of("BANK_TRANSFER"), Row::paymentMethods)
                .returns("TRANSFER", Row::paySummary);
    }

    @Test
    void bothCardMachinesOnOneOrderAreBothListed() {
        paid(Source.STORE_COLLECT, "CARD");
        paid(Source.OFFLINE, "CARD");
        var row = row(null);
        assertThat(row.paymentMethods()).containsExactlyInAnyOrder("CARD", "EXTERNAL_POS");
        assertThat(row.paySummary()).isEqualTo("CARD");
    }

    @Test
    void repeatedMethodsAreListedOnceAndTheSummaryKeepsItsOrder() {
        paid(Source.OFFLINE, "TRANSFER");
        paid(Source.OFFLINE, "CASH");
        paid(Source.OFFLINE, "CASH");
        assertThat(row(null)).returns(List.of("CASH", "BANK_TRANSFER"), Row::paymentMethods)
                .returns("CASH+TRANSFER", Row::paySummary).returns("CASH", Row::entry);
    }

    /** 订单行上存了摘要的照用存的，收款方式仍按流水给 */
    @Test
    void aStoredSummaryIsKept() {
        paid(Source.OFFLINE, "CARD");
        assertThat(row("LINK")).returns(List.of("EXTERNAL_POS"), Row::paymentMethods).returns("LINK", Row::paySummary);
    }

    /** 退款行、作废的、没记方式的（钱包、扫码）都不列 */
    @Test
    void onlyConfirmedReceiptsWithAKnownMethodCount() {
        insert(Source.OFFLINE, "TRANSFER", Purpose.REFUND, Status.CONFIRMED);
        insert(Source.OFFLINE, "CARD", Purpose.PAY, Status.CANCELLED);
        paid(Source.STORE_COLLECT, null);
        assertThat(row(null)).returns(List.of(), Row::paymentMethods).returns(null, Row::paySummary);
    }

    @Test
    void anUnpaidOrderHasNone() {
        assertThat(row(null)).returns(List.of(), Row::paymentMethods).returns(null, Row::paySummary);
    }

    /** 列表没有逐行，只给整单已退几件（TDD-Pocket只读数据补充 AC1） */
    @Test
    void theRowCountsRefundedPieces() {
        when(items.selectList(any())).thenReturn(List.of(line(3, 2), line(1, null)));
        assertThat(row(null)).returns(4, Row::itemCount).returns(2, Row::refundedItemCount);
    }

    // ------------------------------------------------------------------ 夹具

    private static OrdItem line(int qty, Integer refunded) {
        var item = new OrdItem();
        item.setStoreOrderNo("SO1");
        item.setQty(qty);
        item.setRefundedQty(refunded);
        return item;
    }

    private void paid(String source, String method) {
        insert(source, method, Purpose.PAY, Status.CONFIRMED);
    }

    private void insert(String source, String method, String purpose, String status) {
        db.update("INSERT INTO ord_payment(store_order_no,source,method,purpose,status) VALUES('SO1',?,?,?,?)",
                source, method, purpose, status);
    }

    private Row row(String storedSummary) {
        var order = new OrdSubOrder();
        order.setId(1L);
        order.setStoreOrderNo("SO1");
        order.setPaySummary(storedSummary);
        order.setCheckoutAt(LocalDateTime.of(2026, 12, 23, 10, 0));
        order.setCreatedAt(LocalDateTime.of(2026, 12, 23, 10, 0));
        var orders = mock(TradeMappers.SubOrderMapper.class);
        when(orders.selectList(any())).thenReturn(List.of(order));
        var service = new OrderPageQueryServiceImpl(orders, items,
                mock(TerminalPaymentMapper.class), mock(StoreOrderRefundMapper.class),
                session.getMapper(OpsStoreOrderMapper.class), mock(StoreCalendars.class),
                mock(OrderLineDelivery.class), mock(PaymentExceptionNotices.class), null);
        var page = service.page("E1", null, new Query(List.of("STORE"), null, null, null, null, null, null, 20, null,
                null, null));
        assertThat(page.items()).hasSize(1);
        return page.items().getFirst();
    }
}
