package ai.neargo.shop.commercebridge;

import ai.neargo.commerce.api.mall.reporting.*;
import ai.neargo.commerce.api.mall.reporting.PurchaseReporting.*;
import ai.neargo.shop.merchant.plan.EntityPlanPurchaseService;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class PlatformMallReportingTest {
  final PurchaseOrderQueryPort stores=mock(PurchaseOrderQueryPort.class);
  final EntityPlanPurchaseService entities=mock(EntityPlanPurchaseService.class);
  final PlatformMallReporting service=new PlatformMallReporting(stores,entities);
  final PlatformMallAccess.Context all=new PlatformMallAccess.Context(new Access("MAIN",true,Set.of()),"OPS1",Set.of(Model.ENTITY,Model.STORE));
  final Filter filter=new Filter(null,null,null,null,null,null,null,false);
  Row row(Model model,String no,long time,String entity){return new Row(model,no,entity,"S1","TWD","100","CREATED",null,time);}
  @Test void mergesStableTiesWithoutPerEntityQueriesAndPassesScopeBeforeLimit() {
    when(entities.searchOperatorOrders(any(),any())).thenReturn(List.of(row(Model.ENTITY,"E2",20,"M1"),row(Model.ENTITY,"E1",10,"M1")));
    when(stores.search(any())).thenReturn(List.of(row(Model.STORE,"S2",20,"M1"),row(Model.STORE,"S1",9,"M1")));
    var page=service.orders(all,filter,null,2);
    assertEquals(List.of("E2","S2"),page.items().stream().map(Row::orderNo).toList());
    assertNotNull(page.nextCursor());
    service.orders(all,filter,page.nextCursor(),2);
    verify(stores).search(argThat(q->q.after()!=null && q.after().model()==Model.STORE && q.after().createdAt()==20 && q.limit()==3 && q.access().equals(all.access())));
    verify(entities,times(2)).searchOperatorOrders(any(),any());
  }
  @Test void validatesFiltersAndDoesNotQueryUnpermittedModel() {
    var context=new PlatformMallAccess.Context(all.access(),"OPS1",Set.of(Model.STORE));
    when(stores.search(any())).thenReturn(List.of());
    assertTrue(service.orders(context,filter,null,20).items().isEmpty());
    verifyNoInteractions(entities);
    assertThrows(RuntimeException.class,()->service.orders(all,filter,"broken!",20));
    assertThrows(RuntimeException.class,()->service.orders(all,filter,null,101));
  }
  @Test void cashReportIsUnavailableUntilNearPayExposesPlatformCashFacts() {
    var e=assertThrows(ai.neargo.shop.common.BizException.class,()->service.cash(all,0,100,null,null,null,null,20));
    assertEquals(ai.neargo.shop.common.ErrorCode.PAY_STANDALONE_UNAVAILABLE,e.errorCode());
    verifyNoInteractions(entities,stores);
  }
}
