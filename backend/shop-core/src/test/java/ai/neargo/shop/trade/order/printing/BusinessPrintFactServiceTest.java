package ai.neargo.shop.trade.order.printing;

import ai.neargo.shop.event.OutboxEventBus;
import ai.neargo.shop.print.api.*;
import ai.neargo.shop.store.entity.BizPrintFact;
import ai.neargo.shop.store.mapper.PrintFactMappers.PrintFactMapper;
import ai.neargo.shop.spi.trade.OrderEvents.StoreOrderRefunded;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.order.mapper.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import tools.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class BusinessPrintFactServiceTest {
    final PrintFactMapper rows = mock(PrintFactMapper.class);
    final OutboxEventBus events = mock(OutboxEventBus.class);
    final ObjectMapper json = new ObjectMapper();
    final PaymentMapper orders=mock(PaymentMapper.class);
    final OrderItemMapper items=mock(OrderItemMapper.class);
    final StoreOrderMapper storeOrders=mock(StoreOrderMapper.class);
    final StoreRefundReceiptMapper refundRows=mock(StoreRefundReceiptMapper.class);
    final BusinessPrintFactService service = new ai.neargo.shop.trade.order.printing.service.impl.BusinessPrintFactServiceImpl(rows, orders, items,
            storeOrders, refundRows, json, events);
    @Test void fullReferenceAndScopeAreRequiredToReadFrozenFacts() {
        when(rows.selectOne(any())).thenReturn(null);
        assertThrows(PrintFailure.class, () -> service.snapshot(new PrintFactRef("OTHER","M1","S1","RECHARGE","F1","1","RECHARGE_RECEIPT","hash")));
        assertThrows(PrintFailure.class, () -> service.resolveReference(new PrintSourceReference("REFUND","R1","F1","1","RECHARGE_RECEIPT"),new PrintScope("MAIN","M1","S1")));
    }
    @Test void refundAliasLookupKeepsScopeTypeFactSceneAndRevisionPredicates() {
        var f=new BizPrintFact(); f.setTenantNo("MAIN"); f.setEntityNo("M1"); f.setStoreNo("S1");
        f.setSourceType("AFTER_SALE"); f.setSourceNo("AS1"); f.setPayGroupNo("O1"); f.setStoreOrderNo("SUB1");
        f.setPrintFactNo("F1"); f.setBizRevision("1"); f.setScene("REFUND_RECEIPT"); f.setSnapshotHash("frozenHash");
        when(rows.selectOne(any())).thenReturn(f);
        var scope=new PrintScope("MAIN","M1","S1");
        assertEquals("F1",service.resolveReference(new PrintSourceReference("REFUND","O1","F1","1","REFUND_RECEIPT"),scope).factNo());
        var captured=org.mockito.ArgumentCaptor.forClass(com.baomidou.mybatisplus.core.conditions.query.QueryWrapper.class);
        verify(rows).selectOne(captured.capture());
        String sql=captured.getValue().getSqlSegment();
        for(var column:List.of("tenant_no","entity_no","store_no","source_type","print_fact_no","biz_revision","scene","source_no","pay_group_no","store_order_no")) assertTrue(sql.contains(column),sql);
        assertTrue(sql.contains(" OR "),sql);
        assertEquals("F1",service.resolveReference(new PrintSourceReference("REFUND","SUB1","F1","1","REFUND_RECEIPT"),scope).factNo());
    }
    /** 储值充值开的是交易库事务；这里认主库事务的话，交易库单独成源时充值小票每次都失败 */
    @Test void rechargeSlipJoinsTheTradeTransaction() throws Exception {
        var tx = ai.neargo.shop.trade.order.printing.service.impl.BusinessPrintFactServiceImpl.class
                .getMethod("recordRecharge", ai.neargo.shop.spi.trade.StoredValueTenderPort.RechargeSlip.class)
                .getAnnotation(org.springframework.transaction.annotation.Transactional.class);
        assertEquals(ai.neargo.shop.common.config.ModuleDataSources.TRADE_TX_MANAGER, tx.transactionManager());
    }
    @Test void rechargeDoesNotAcceptOrderAliases() {
        when(rows.selectOne(any())).thenReturn(null);
        assertThrows(PrintFailure.class,()->service.resolveReference(new PrintSourceReference("RECHARGE","O1","F1","1","RECHARGE_RECEIPT"),new PrintScope("MAIN","M1","S1")));
        var captured=org.mockito.ArgumentCaptor.forClass(com.baomidou.mybatisplus.core.conditions.query.QueryWrapper.class);
        verify(rows).selectOne(captured.capture());
        String sql=captured.getValue().getSqlSegment();
        assertTrue(sql.contains("source_no")); assertFalse(sql.contains("order_no"));
    }
    @Test void refundsRequireTerminalOwnerProofAndUsePartialPlanInsteadOfWholeOrder() {
        var sale=new ai.neargo.shop.trade.entity.OrdAfterSale();
        sale.setAfterSaleNo("AS1"); sale.setStoreOrderNo("SUB1"); sale.setEntityNo("M1"); sale.setReason("DAMAGED");
        var sub=new ai.neargo.shop.trade.entity.OrdSubOrder();
        sub.setTenantNo("MAIN"); sub.setEntityNo("M1"); sub.setStoreNo("S1"); sub.setStoreOrderNo("SUB1"); sub.setPayGroupNo("O1");
        var ex=new ai.neargo.shop.trade.order.entity.OrdRefundExecution();
        ex.setClosureVersion(2); ex.setAfterSaleNo("AS1"); ex.setSubOrderNo("SUB1"); ex.setExecutionNo("EX1"); ex.setCurrency("JPY");
        ex.setOriginPaymentNo("PAY1"); ex.setPaymentNo("REFPAY1"); ex.setPayChannel("WECHAT"); ex.setAmountMinor(300L); ex.setSucceededAt(1700000000000L);
        ex.setPlanJson(json.writeValueAsString(new ai.neargo.shop.trade.order.refund.model.RefundPlan("SUB1",
                List.of(new ai.neargo.shop.trade.order.refund.model.RefundLine(11L,1,300)),0)));
        ex.setStatus("UNKNOWN"); sale.setStatus("REFUNDING");
        assertThrows(IllegalArgumentException.class, ()->service.recordRefund(sale,sub,ex));
        verifyNoInteractions(rows,events);
        sale.setStatus("REFUNDED"); ex.setStatus("SUCCEEDED");
        ex.setClosureVersion(1);
        assertThrows(IllegalArgumentException.class,()->service.recordRefund(sale,sub,ex));
        verifyNoInteractions(rows,events);
        ex.setClosureVersion(2);
        var order=new ai.neargo.shop.trade.entity.OrdOrder(); order.setCurrency("JPY");
        when(orders.selectOne(any())).thenReturn(order);
        var item=new ai.neargo.shop.trade.entity.OrdItem(); item.setTitle("被退的一件商品");
        when(items.selectOne(any())).thenReturn(item);
        service.recordRefund(sale,sub,ex);
        var capture=org.mockito.ArgumentCaptor.forClass(BizPrintFact.class); verify(rows).insert(capture.capture());
        var f=capture.getValue(); var payload=json.readTree(f.getSnapshot());
        assertEquals("READY",f.getPrintability());
        assertEquals(1,payload.path("lines").size());
        assertEquals("300",payload.at("/fields/refundedAmount/minor").asText());
        assertEquals(0,payload.at("/fields/refundedAmount/scale").asInt());
        // A different cash amount must be blocked, never silently distributed over goods lines.
        ex.setAmountMinor(250L);
        service.recordRefund(sale,sub,ex);
        verify(rows,times(2)).insert(capture.capture());
        assertEquals("BLOCKED",capture.getValue().getPrintability());
    }
    /** 店里自己收的，退款小票上的渠道用对外的词：外接刷卡机不能印成收款终端的 CARD */
    @ParameterizedTest
    @CsvSource({"OFFLINE,CARD,EXTERNAL_POS", "OFFLINE,TRANSFER,BANK_TRANSFER", "OFFLINE,CASH,CASH",
            "STORE_COLLECT,CARD,CARD"})
    void aStoreRefundReceiptNamesTheChannelTheCustomerUsed(String source, String method, String shown) {
        var sub=new OrdSubOrder();
        sub.setTenantNo("MAIN"); sub.setEntityNo("M1"); sub.setStoreNo("S1"); sub.setStoreOrderNo("SO1");
        sub.setCurrency("TWD");
        when(storeOrders.selectOne(any())).thenReturn(sub);
        when(refundRows.refundRow("MAIN","M1","SO1","RF1")).thenReturn(new StoreRefundReceiptMapper.PaymentRow("R2",
                source,method,null,null,"R1","EXTERNAL","U1","TWD",LocalDateTime.of(2026,12,23,2,0)));

        service.recordStoreRefund(new StoreOrderRefunded("SO1",null,null,"M1","S1","RF1",300,300,true,null,"TWD",
                300L,null),Instant.EPOCH);

        var saved=org.mockito.ArgumentCaptor.forClass(BizPrintFact.class); verify(rows).insert(saved.capture());
        assertEquals(shown,json.readTree(saved.getValue().getSnapshot()).at("/fields/refundChannel").asText());
    }
    @Test void scanUsesRequestedSourceAndAllThreeScopeKeys() {
        when(rows.selectList(any())).thenReturn(List.of());
        service.scan(new PrintFactCursor(new PrintScope("TENANT","ENTITY","STORE"),"REFUND",
                java.time.Instant.EPOCH,java.time.Instant.now(),null,null),20);
        var captured=org.mockito.ArgumentCaptor.forClass(com.baomidou.mybatisplus.core.conditions.query.QueryWrapper.class);
        verify(rows).selectList(captured.capture());
        String sql=captured.getValue().getSqlSegment();
        assertTrue(sql.contains("tenant_no")); assertTrue(sql.contains("entity_no")); assertTrue(sql.contains("store_no")); assertTrue(sql.contains("source_type"));
        assertTrue(captured.getValue().getParamNameValuePairs().values().containsAll(List.of("TENANT","ENTITY","STORE","AFTER_SALE")));
    }
}
