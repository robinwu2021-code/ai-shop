package ai.neargo.shop.trade.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.event.EventPublisher;
import ai.neargo.shop.numbering.CountingNumbers;
import ai.neargo.shop.spi.member.PosSaleMemberPort;
import ai.neargo.shop.spi.pay.MarketPort;
import ai.neargo.shop.spi.product.StockPort;
import ai.neargo.shop.spi.user.MerchantQueryPort;
import ai.neargo.shop.spi.user.StoreOwnershipWritePort;
import ai.neargo.shop.spi.user.UserQueryPort;
import ai.neargo.shop.trade.delivery.OrderLineDelivery;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.mapper.TradeMappers.OrderMapper;
import ai.neargo.shop.trade.order.machine.order.OrderEvent;
import ai.neargo.shop.trade.order.machine.order.OrderStatus;
import ai.neargo.shop.trade.order.statemachine.Actor;
import ai.neargo.shop.trade.order.statemachine.Fired;
import ai.neargo.shop.trade.order.transition.TradeStatusWriter;
import ai.neargo.shop.trade.service.OfflineRecordService.CorrectCmd;
import ai.neargo.shop.trade.service.OfflineRecordService.OfflineRecordView;
import ai.neargo.shop.trade.service.OfflineRecordService.RecordCmd;
import ai.neargo.shop.trade.service.OfflineRecordService.Scope;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.json.JsonMapper;

/** 记现金或其他付款时，加上已收的不能超过应收（TDD-Pocket只读数据补充 §7）。内存库加真的映射器，订单行锁是真的 */
class OfflineOverpaymentTest {

    private static final Scope TILL = new Scope("E1", "S1", "SF-1");

    private final QuotedSaleTables db = new QuotedSaleTables();
    private final TradeStatusWriter writer = mock(TradeStatusWriter.class);
    private OfflineRecordServiceImpl records;

    @BeforeEach
    void wire() {
        // 内存库的 JSON 列会把写进去的字串再包一层引号
        db.sql.execute("ALTER TABLE ord_payment ALTER COLUMN offline_history VARCHAR(4000)");
        var none = new StaticListableBeanFactory();
        var settlement = new StoreOrderSettlementServiceImpl(mock(OrderMapper.class), db.orders, db.payments,
                mock(EventPublisher.class), none.getBeanProvider(ai.neargo.shop.spi.pay.PaidCollectionPort.class),
                none.getBeanProvider(ai.neargo.shop.spi.invoice.InvoicePort.class), db.tx);
        settlement.setSequenceNumbers(new CountingNumbers());
        settlement.setStatusWriter(writer);
        settlement.setDeliveries(mock(OrderLineDelivery.class));
        ReflectionTestUtils.setField(settlement, "posMembers", mock(PosSaleMemberPort.class));
        ReflectionTestUtils.setField(settlement, "posFacts", mock(ai.neargo.shop.trade.mapper.PosActivitySaleMapper.class));
        ReflectionTestUtils.setField(settlement, "stock", mock(StockPort.class));
        when(writer.order(any(), eq(OrderEvent.PAID), any(), any(), any(), any())).thenAnswer(call -> {
            OrdSubOrder sub = call.getArgument(0);
            db.sql.update("UPDATE ord_store_order SET status=? WHERE id=?", OrdSubOrder.COMPLETED, sub.getId());
            return new Fired<>(OrderStatus.WAIT_PAY, OrderStatus.COMPLETED, OrderEvent.PAID, Actor.SYSTEM, List.of());
        });

        var merchants = mock(MerchantQueryPort.class);
        when(merchants.marketOf("E1")).thenReturn("TW");
        var markets = mock(MarketPort.class);
        when(markets.find("TW")).thenReturn(Optional.of(
                new MarketPort.MarketBrief("TW", "台灣", "TWD", 2, "Asia/Taipei", 1, true)));
        records = new OfflineRecordServiceImpl(db.payments, db.orders, merchants, markets, mock(UserQueryPort.class), db.tx);
        records.setSequenceNumbers(new CountingNumbers());
        records.setOwnershipWrites(mock(StoreOwnershipWritePort.class));
        records.setStoreSettlements(settlement);
        ReflectionTestUtils.setField(records, "json", JsonMapper.builder().build());
        waitingForPayment(100000);
    }

    @ParameterizedTest
    @ValueSource(strings = {"CASH", "BANK_TRANSFER", "EXTERNAL_POS", "OTHER"})
    void moreThanWhatIsLeftIsRefusedAndLeavesNoTrace(String method) {
        record("K1", 60000, "CASH");

        var refused = refusal(() -> record("K2", 40100, method));

        assertThat(refused.errorCode()).isEqualTo(ErrorCode.STORE_ORDER_PAYMENT_OVER_DUE);
        assertThat(refused.args()).as("还差多少").containsExactly("TWD 400");
        assertThat(rows()).isEqualTo(1);
        assertThat(status()).isEqualTo(OrdSubOrder.WAIT_PAY);
    }

    /** 收到剩下的正好那么多，照常付清 */
    @Test
    void theExactRestSettlesTheOrder() {
        record("K1", 60000, "CASH");
        record("K2", 40000, "BANK_TRANSFER");

        assertThat(status()).isEqualTo(OrdSubOrder.COMPLETED);
        assertThat(received()).isEqualTo(100000);
    }

    /** 两台机器各收 600：谁后拿到订单锁谁被拒 */
    @RepeatedTest(5)
    void twoTillsNeverTakeMoreThanTheOrder() throws Exception {
        var outcomes = race(() -> record("A", 60000, "CASH"), () -> record("B", 60000, "BANK_TRANSFER"));

        assertThat(outcomes).filteredOn(BizException.class::isInstance).singleElement()
                .extracting(e -> ((BizException) e).errorCode()).isEqualTo(ErrorCode.STORE_ORDER_PAYMENT_OVER_DUE);
        assertThat(received()).isEqualTo(60000);
    }

    /** 同一把键重送：即使剩下的已经不够再收一次，也回原来那笔 */
    @Test
    void theSameKeyAgainReturnsTheFirstReceipt() {
        var first = record("K1", 60000, "CASH");
        assertThat(record("K1", 60000, "CASH").recordNo()).isEqualTo(first.recordNo());

        var rest = record("K2", 40000, "CASH");
        assertThat(record("K2", 40000, "CASH").recordNo()).as("付清之后重送").isEqualTo(rest.recordNo());
        assertThat(received()).isEqualTo(100000);
    }

    /** 更正成更大的金额是同一条规则；拒绝时原记录不动 */
    @Test
    void aCorrectionCannotGoOverEither() {
        record("K1", 60000, "CASH");
        var second = record("K2", 10000, "CASH");

        var refused = refusal(() -> records.correct(TILL, second.recordNo(),
                new CorrectCmd(50000, "TWD", "CASH", null, "少打了", second.version())));

        assertThat(refused.errorCode()).isEqualTo(ErrorCode.STORE_ORDER_PAYMENT_OVER_DUE);
        assertThat(refused.args()).containsExactly("TWD 400");
        assertThat(received()).isEqualTo(70000);
    }

    /** 没挂订单的收款没有应收可比，照记 */
    @Test
    void moneyWithoutAnOrderHasNoLimit() {
        records.record(TILL, new RecordCmd("K1", 900000, "TWD", "CASH", null, null, null, null, null));
        assertThat(rows()).isEqualTo(1);
    }

    // ------------------------------------------------------------------ 夹具

    private OfflineRecordView record(String key, long minor, String method) {
        return records.record(TILL, new RecordCmd(key, minor, "TWD", method, "SO1", null, null, null, null));
    }

    private static BizException refusal(org.assertj.core.api.ThrowableAssert.ThrowingCallable call) {
        return catchThrowableOfType(BizException.class, call);
    }

    private long received() {
        return db.sql.queryForObject("SELECT COALESCE(SUM(amount_minor),0) FROM ord_payment", Long.class);
    }

    private int rows() {
        return db.sql.queryForObject("SELECT COUNT(*) FROM ord_payment", Integer.class);
    }

    private String status() {
        return db.sql.queryForObject("SELECT status FROM ord_store_order", String.class);
    }

    private void waitingForPayment(long due) {
        var order = new OrdSubOrder();
        order.setTenantNo("MAIN");
        order.setStoreOrderNo("SO1");
        order.setEntityNo("E1");
        order.setStoreNo("S1");
        order.setCaller("RETAIL");
        order.setAdmissionKind(StoreOrderServiceImpl.STORE_SALE);
        order.setCurrency("TWD");
        order.setStatus(OrdSubOrder.WAIT_PAY);
        order.setPayAmount(due);
        db.orders.insert(order);
    }

    private static List<Object> race(Callable<Object> a, Callable<Object> b) throws Exception {
        var start = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var running = List.of(a, b).stream().map(action -> pool.submit(() -> {
                start.await();
                try {
                    return action.call();
                } catch (BizException refused) {
                    return refused;
                }
            })).toList();
            start.countDown();
            return List.of(running.get(0).get(), running.get(1).get());
        }
    }
}
