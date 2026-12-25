package ai.neargo.shop.trade.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import ai.neargo.shop.event.EventPublisher;
import ai.neargo.shop.numbering.CountingNumbers;
import ai.neargo.shop.spi.invoice.InvoicePort;
import ai.neargo.shop.spi.pay.PaidCollectionPort;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.mapper.TradeMappers.OrderMapper;
import ai.neargo.shop.trade.order.StoreOrderValues;
import ai.neargo.shop.trade.service.StoreOrderService.SaleAmounts;
import ai.neargo.shop.trade.service.StoreOrderService.Scope;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

/** 按端上单号找建成的单（TDD-收银读端补字段与小修 §2.17），内存库加真的映射器 */
class StoreOrderByClientNoTest {

    private final QuotedSaleTables db = new QuotedSaleTables();
    private StoreOrderServiceImpl sales;

    @BeforeEach
    void wire() {
        var none = new StaticListableBeanFactory();
        var invoices = none.getBeanProvider(InvoicePort.class);
        var settlement = new StoreOrderSettlementServiceImpl(mock(OrderMapper.class), db.orders, db.payments,
                mock(EventPublisher.class), none.getBeanProvider(PaidCollectionPort.class), invoices, db.tx);
        settlement.setSequenceNumbers(new CountingNumbers());
        sales = new StoreOrderServiceImpl(mock(OrderMapper.class), db.orders, db.items, null, null, null, null, null,
                invoices, db.tx, settlement);
        order("SO1", "E1", "S1", "POS-1", StoreOrderServiceImpl.STORE_SALE);
    }

    @Test
    void theOrderIsFoundByTheNumberItWasCreatedWith() {
        assertThat(find("E1", "S1", "POS-1")).hasValueSatisfying(o -> assertThat(o)
                .returns("SO1", SaleAmounts::storeOrderNo).returns("POS-1", SaleAmounts::clientOrderNo)
                .returns("AWAITING_PAYMENT", SaleAmounts::status).returns("TWD", SaleAmounts::currency)
                .returns(1000L, SaleAmounts::totalMinor).returns(0L, SaleAmounts::paidMinor));
        assertThat(find("E1", "S1", "POS-2")).isEmpty();
        assertThat(find("E1", "S1", "pos-1")).as("一字不差才算").isEmpty();
    }

    /** App 要据此知道不能再收，或要换新单号 */
    @Test
    void paidAndCancelledOrdersAreStillFound() {
        status(OrdSubOrder.COMPLETED);
        assertThat(find("E1", "S1", "POS-1")).map(SaleAmounts::status).contains("PAID");
        status("CANCELLED");
        assertThat(find("E1", "S1", "POS-1")).map(SaleAmounts::status).contains("CANCELLED");
    }

    /** 别的门店、别的商家用过同一个号，与从没用过一样；顾客线上单不归这里 */
    @Test
    void anotherStoreOrMerchantLooksUnused() {
        assertThat(find("E1", "S2", "POS-1")).isEmpty();
        assertThat(find("E2", "S1", "POS-1")).isEmpty();
        order("SO2", "E1", "S1", "WEB-1", StoreOrderValues.Admission.LEGACY_FUNDED);
        assertThat(find("E1", "S1", "WEB-1")).isEmpty();
    }

    private Optional<SaleAmounts> find(String entityNo, String storeNo, String clientOrderNo) {
        return sales.byClientOrderNo(new Scope(entityNo, storeNo, "SF-1", false, false), clientOrderNo);
    }

    private void status(String status) {
        db.sql.update("UPDATE ord_store_order SET status=?", status);
    }

    private void order(String no, String entityNo, String storeNo, String clientOrderNo, String admission) {
        var order = new OrdSubOrder();
        order.setTenantNo("MAIN");
        order.setStoreOrderNo(no);
        order.setEntityNo(entityNo);
        order.setStoreNo(storeNo);
        order.setClientOrderNo(clientOrderNo);
        order.setCaller(StoreOrderValues.Caller.RETAIL);
        order.setAdmissionKind(admission);
        order.setCurrency("TWD");
        order.setStatus(OrdSubOrder.WAIT_PAY);
        order.setPayAmount(1000L);
        db.orders.insert(order);
    }
}
