package ai.neargo.shop.trade.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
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
import ai.neargo.shop.trade.mapper.PosActivitySaleMapper;
import ai.neargo.shop.trade.mapper.TradeMappers.OrderMapper;
import ai.neargo.shop.trade.order.machine.order.OrderEvent;
import ai.neargo.shop.trade.order.machine.order.OrderStatus;
import ai.neargo.shop.trade.order.statemachine.Actor;
import ai.neargo.shop.trade.order.statemachine.Fired;
import ai.neargo.shop.trade.order.transition.TradeStatusWriter;
import ai.neargo.shop.trade.payment.OfflineReceipt;
import ai.neargo.shop.trade.service.CollectOutcomeService.OrderNow;
import ai.neargo.shop.trade.service.CollectOutcomeService.Outcome;
import ai.neargo.shop.trade.service.CollectOutcomeService.State;
import ai.neargo.shop.trade.service.OfflineRecordService.OfflineRecordView;
import ai.neargo.shop.trade.service.OfflineRecordService.RecordCmd;
import ai.neargo.shop.trade.service.OfflineRecordService.Scope;
import ai.neargo.shop.trade.service.OfflineRecordService.VoidCmd;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.json.JsonMapper;

/** 按收款键查有没有记上（TDD-收银读端补字段与小修 §2.15）。内存库加真的映射器，记账走真的写入路径 */
class CollectOutcomeTest {

    private static final Scope TILL = new Scope("E1", "S1", "SF-1");

    private final QuotedSaleTables db = new QuotedSaleTables();
    private OfflineRecordServiceImpl records;
    private CollectOutcomeServiceImpl outcomes;

    @BeforeEach
    void wire() {
        // 内存库的 JSON 列会把写进去的字串再包一层引号
        db.sql.execute("ALTER TABLE ord_payment ALTER COLUMN offline_history VARCHAR(4000)");
        var none = new StaticListableBeanFactory();
        var writer = mock(TradeStatusWriter.class);
        when(writer.order(any(), eq(OrderEvent.PAID), any(), any(), any(), any())).thenAnswer(call -> {
            OrdSubOrder sub = call.getArgument(0);
            db.sql.update("UPDATE ord_store_order SET status=? WHERE id=?", OrdSubOrder.COMPLETED, sub.getId());
            return new Fired<>(OrderStatus.WAIT_PAY, OrderStatus.COMPLETED, OrderEvent.PAID, Actor.SYSTEM, List.of());
        });
        var settlement = new StoreOrderSettlementServiceImpl(mock(OrderMapper.class), db.orders, db.payments,
                mock(EventPublisher.class), none.getBeanProvider(ai.neargo.shop.spi.pay.PaidCollectionPort.class),
                none.getBeanProvider(ai.neargo.shop.spi.invoice.InvoicePort.class), db.tx);
        settlement.setSequenceNumbers(new CountingNumbers());
        settlement.setStatusWriter(writer);
        settlement.setDeliveries(mock(OrderLineDelivery.class));
        ReflectionTestUtils.setField(settlement, "posMembers", mock(PosSaleMemberPort.class));
        ReflectionTestUtils.setField(settlement, "posFacts", mock(PosActivitySaleMapper.class));
        ReflectionTestUtils.setField(settlement, "stock", mock(StockPort.class));

        var merchants = mock(MerchantQueryPort.class);
        when(merchants.marketOf(any())).thenReturn("TW");
        var markets = mock(MarketPort.class);
        when(markets.find("TW")).thenReturn(Optional.of(
                new MarketPort.MarketBrief("TW", "台灣", "TWD", 2, "Asia/Taipei", 1, true)));
        records = new OfflineRecordServiceImpl(db.payments, db.orders, merchants, markets, mock(UserQueryPort.class), db.tx);
        records.setSequenceNumbers(new CountingNumbers());
        records.setOwnershipWrites(mock(StoreOwnershipWritePort.class));
        records.setStoreSettlements(settlement);
        ReflectionTestUtils.setField(records, "json", JsonMapper.builder().build());
        var sales = new StoreOrderServiceImpl(mock(OrderMapper.class), db.orders, db.items, null, null, null, null,
                null, none.getBeanProvider(ai.neargo.shop.spi.invoice.InvoicePort.class), db.tx, settlement);
        outcomes = new CollectOutcomeServiceImpl(records, sales);
        order("SO1", "S1", 100000);
    }

    /** 只收了一部分：这笔答得出，单还在待付款 */
    @Test
    void aRecordedPartOfTheOrderIsFoundByItsKey() {
        var saved = record(TILL, "K1", "SO1", 60000, "BANK_TRANSFER");

        var found = ask(TILL, "K1", null);

        assertThat(found.state()).isEqualTo(State.RECORDED);
        assertThat(found.record()).satisfies(r -> {
            assertThat(r.recordNo()).isEqualTo(saved.recordNo());
            assertThat(r.storeOrderNo()).isEqualTo("SO1");
            assertThat(r.splitShareNo()).isNull();
            assertThat(r.amountMinor()).isEqualTo(60000);
            assertThat(r.currency()).isEqualTo("TWD");
            assertThat(r.method()).as("对外的词，不是库里的").isEqualTo("BANK_TRANSFER");
            assertThat(r.recordedAt()).isEqualTo(saved.recordedAt()).endsWith("+08:00");
            assertThat(r.status()).isEqualTo(OfflineReceipt.RECORDED);
        });
        assertThat(found.order()).isEqualTo(new OrderNow("SO1", "AWAITING_PAYMENT", "TWD", 100000, 60000, 0));
    }

    /** 分开付：两份各一把键，各答各的；第二份付清了单 */
    @Test
    void eachShareAnswersForItself() {
        var first = record(TILL, "K1-p1", "SO1", 60000, "CASH");
        db.payments.linkShare(first.recordNo(), "SPS1");
        var second = record(TILL, "K1-p2", "SO1", 40000, "CASH");
        db.payments.linkShare(second.recordNo(), "SPS2");

        assertThat(ask(TILL, "K1-p1", null).record().splitShareNo()).isEqualTo("SPS1");
        var last = ask(TILL, "K1-p2", null);
        assertThat(last.record().splitShareNo()).isEqualTo("SPS2");
        assertThat(last.order()).isEqualTo(new OrderNow("SO1", "PAID", "TWD", 100000, 100000, 0));
        assertThat(ask(TILL, "K1-p3", "SO1").state()).isEqualTo(State.NOT_RECORDED);
    }

    /** 没记上：带了单号就说这张单现在怎样，App 据此用原单再收或另建 */
    @Test
    void anUnknownKeyTellsHowTheOrderStands() {
        assertThat(ask(TILL, "K9", null)).isEqualTo(new Outcome(State.NOT_RECORDED, null, null));
        assertThat(ask(TILL, "K9", "SO1").order().status()).isEqualTo("AWAITING_PAYMENT");

        db.sql.update("UPDATE ord_store_order SET status='CANCELLED'");
        assertThat(ask(TILL, "K9", "SO1").order().status()).isEqualTo("CANCELLED");
        assertThat(db.sql.queryForObject("SELECT COUNT(*) FROM ord_payment", Integer.class)).as("只读").isZero();
    }

    @Test
    void aVoidedReceiptIsNotReportedAsRecorded() {
        var saved = record(TILL, "K1", "SO1", 60000, "CASH");
        records.voidRecord(TILL, saved.recordNo(), new VoidCmd("按错了", saved.version()));

        var found = ask(TILL, "K1", null);

        assertThat(found.state()).isEqualTo(State.VOIDED);
        assertThat(found.record().status()).isEqualTo(OfflineReceipt.VOIDED);
        assertThat(found.order().paidMinor()).isZero();
    }

    /** 钱收过、后来退了：仍是记上了 */
    @Test
    void aRefundedReceiptWasStillRecorded() {
        record(TILL, "K1", "SO1", 60000, "CASH");
        db.sql.update("UPDATE ord_payment SET status='REVERSED'");

        var found = ask(TILL, "K1", null);

        assertThat(found.state()).isEqualTo(State.RECORDED);
        assertThat(found.record().status()).isEqualTo(OfflineReceipt.REFUNDED);
    }

    /** 别的门店用过同一把键：这里等于没有，不透露那家有这笔 */
    @Test
    void anotherStoresKeyLooksUnused() {
        record(TILL, "K1", "SO1", 60000, "CASH");
        order("SO2", "S2", 5000);
        var other = new Scope("E1", "S2", "SF-9");

        assertThat(ask(other, "K1", "SO2")).isEqualTo(new Outcome(State.NOT_RECORDED, null,
                new OrderNow("SO2", "AWAITING_PAYMENT", "TWD", 5000, 0, 0)));
        assertNotFound(other, "SO1");
        assertNotFound(TILL, "SO-none");
    }

    /** 同店交接班：另一位收银员也查得到；单号给错了以那笔记到的单为准 */
    @Test
    void aColleagueSeesItAndTheReceiptsOwnOrderWins() {
        record(TILL, "K1", "SO1", 60000, "CASH");
        order("SO3", "S1", 700);

        var found = ask(new Scope("E1", "S1", "SF-2"), "K1", "SO3");

        assertThat(found.state()).isEqualTo(State.RECORDED);
        assertThat(found.order().storeOrderNo()).isEqualTo("SO1");
    }

    /** 没挂单的收款 */
    @Test
    void aReceiptWithoutAnOrderHasNoOrderPart() {
        record(TILL, "K1", null, 60000, "OTHER");
        assertThat(ask(TILL, "K1", null).order()).isNull();
    }

    // ------------------------------------------------------------------ 夹具

    private Outcome ask(Scope scope, String key, String storeOrderNo) {
        return outcomes.outcome(scope, key, storeOrderNo);
    }

    private void assertNotFound(Scope scope, String storeOrderNo) {
        assertThatThrownBy(() -> ask(scope, "K9", storeOrderNo)).isInstanceOfSatisfying(BizException.class,
                e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.NOT_FOUND));
    }

    private OfflineRecordView record(Scope scope, String key, String storeOrderNo, long minor, String method) {
        return records.record(scope, new RecordCmd(key, minor, "TWD", method, storeOrderNo, null, null, null));
    }

    private void order(String no, String storeNo, long due) {
        var order = new OrdSubOrder();
        order.setTenantNo("MAIN");
        order.setStoreOrderNo(no);
        order.setEntityNo("E1");
        order.setStoreNo(storeNo);
        order.setCaller("RETAIL");
        order.setAdmissionKind(StoreOrderServiceImpl.STORE_SALE);
        order.setCurrency("TWD");
        order.setStatus(OrdSubOrder.WAIT_PAY);
        order.setPayAmount(due);
        db.orders.insert(order);
    }
}
