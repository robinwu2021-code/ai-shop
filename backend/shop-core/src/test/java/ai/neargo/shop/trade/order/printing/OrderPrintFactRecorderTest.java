package ai.neargo.shop.trade.order.printing;
import ai.neargo.shop.common.MaskScope;
import ai.neargo.shop.common.Masks;
import ai.neargo.shop.store.entity.BizPrintFact;
import ai.neargo.shop.trade.entity.*;
import ai.neargo.shop.trade.order.mapper.*;
import ai.neargo.shop.trade.order.service.lifecycle.PaymentLifecycleService.ConfirmedPayment;
import tools.jackson.databind.json.JsonMapper;
import org.junit.jupiter.api.*;
import java.time.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.any;
class OrderPrintFactRecorderTest {
 PaymentMapper orders=mock(PaymentMapper.class);StoreOrderMapper subs=mock(StoreOrderMapper.class);OrderItemMapper items=mock(OrderItemMapper.class);OrdOrder order;OrdSubOrder sub;OrdItem item;
 @BeforeEach void data(){order=new OrdOrder();order.setPayGroupNo("O1");order.setTenantNo("T1");order.setCurrency("CNY");order.setPayAmount(8800L);order.setCreatedAt(LocalDateTime.of(2026,10,23,1,0));order.setPaidAt(Instant.parse("2026-10-23T01:01:00Z").toEpochMilli());sub=new OrdSubOrder();sub.setStoreOrderNo("SO1");sub.setPayGroupNo("O1");sub.setEntityNo("E1");sub.setStoreNo("S1");sub.setEntityName("Test store");sub.setGoodsAmount(10000L);sub.setDiscountAmount(1200L);sub.setFreightAmount(0L);sub.setPayAmount(8800L);sub.setFulfillment("PICKUP");sub.setVersion(3L);item=new OrdItem();item.setId(1L);item.setTitle("Frozen product");item.setQty(2);item.setAmount(10000L);when(orders.selectOne(any())).thenReturn(order);when(subs.selectOne(any())).thenReturn(sub);when(items.selectList(any())).thenReturn(List.of(item));}
 BizPrintFact capture(ConfirmedPayment p){return new OrderPrintFactRecorder(orders,subs,items,JsonMapper.builder().build()).capturePaidSubOrder("O1","SO1",p);}
 @Test void capturesSubOrderAmountsAndImmutableLineData(){var f=capture(new ConfirmedPayment("WECHAT","PAY1"));assertEquals("READY",f.getPrintability());assertTrue(f.getSnapshot().contains("8800"));String frozen=f.getSnapshot();item.setTitle("Changed after payment");sub.setPayAmount(1L);assertEquals(frozen,f.getSnapshot());assertEquals(ai.neargo.shop.print.api.PrintHashes.sha256(frozen),f.getSnapshotHash());}
 @Test void unsupportedCompositionIsDurablyBlockedInsteadOfFabricated(){sub.setPayAmount(8799L);var f=capture(new ConfirmedPayment("WECHAT","PAY1"));assertEquals("BLOCKED",f.getPrintability());assertTrue(f.getDiagnostics().contains("sourceCompositionUnsupported"));}
 @Test void missingPaymentProofIsBlocked(){assertEquals("BLOCKED",capture(new ConfirmedPayment("WECHAT",null)).getPrintability());}
 @Test void noCashDoesNotInventPaymentTransaction(){order.setPayAmount(0L);sub.setDiscountAmount(10000L);sub.setPayAmount(0L);var f=capture(new ConfirmedPayment("NO_CASH",null));assertEquals("READY",f.getPrintability());assertTrue(f.getSnapshot().contains("免支付"));assertFalse(f.getSnapshot().contains("\"tradeNo\""));}
 /** 部分退款之后备货：拣货单、配送交接单只列没退的件；小票照原单 */
 @Test void workTicketsListOnlyWhatWasNotRefunded(){item.setQty(3);item.setRefundedQty(1);var gone=new OrdItem();gone.setId(2L);gone.setTitle("Refunded away");gone.setQty(1);gone.setRefundedQty(1);gone.setAmount(0L);when(items.selectList(any())).thenReturn(List.of(item,gone));
  var recorder=new OrderPrintFactRecorder(orders,subs,items,JsonMapper.builder().build());
  for(var fact:List.of(recorder.capturePicking("O1","SO1",Instant.EPOCH),recorder.captureDeliveryHandover("O1","SO1",null,Instant.EPOCH))){
   assertTrue(fact.getSnapshot().contains("\"quantity\":\"2\""));assertFalse(fact.getSnapshot().contains("Refunded away"));}
  assertTrue(capture(new ConfirmedPayment("WECHAT","PAY1")).getSnapshot().contains("Refunded away"));}
 @Test void handoverFollowsDisplaySetting(){var recorder=new OrderPrintFactRecorder(orders,subs,items,JsonMapper.builder().build());
  sub.setReceiverName("𠮷野家");sub.setReceiverPhone("13800138000");
  String shown=recorder.captureDeliveryHandover("O1","SO1",null,Instant.EPOCH).getSnapshot();
  assertTrue(shown.contains("\"recipientDisplay\":\"𠮷野家\""));assertTrue(shown.contains("\"maskedPhone\":\"13800138000\""));
  Masks.install(EnumSet.allOf(MaskScope.class));
  try{String masked=recorder.captureDeliveryHandover("O1","SO1",null,Instant.EPOCH).getSnapshot();
   assertTrue(masked.contains("\"recipientDisplay\":\"𠮷**\""));assertTrue(masked.contains("\"maskedPhone\":\"138****8000\""));
  }finally{Masks.install(Masks.defaults());}
  sub.setReceiverName(null);assertTrue(recorder.captureDeliveryHandover("O1","SO1",null,Instant.EPOCH).getSnapshot().contains("\"recipientDisplay\":\"\""));}
}
