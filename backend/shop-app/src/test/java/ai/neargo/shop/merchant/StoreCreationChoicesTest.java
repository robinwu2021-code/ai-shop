package ai.neargo.shop.merchant;
import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.merchant.dto.EntityStoresVO;
import ai.neargo.shop.merchant.dto.EntityVO;
import ai.neargo.shop.merchant.dto.StoreVO;
import ai.neargo.shop.merchant.service.MerchantEntityService;
import ai.neargo.shop.merchant.service.MerchantPlanService;
import ai.neargo.shop.merchant.service.impl.StoreCreationAccessServiceImpl;
import ai.neargo.shop.spi.pay.CollectingAccountPort;
import java.util.List;
import java.util.Collections;
import java.util.Set;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
class StoreCreationChoicesTest {
 @Test void existingActiveEntityAllowsAnotherButPendingOrFullQuotaDoesNot() {
  var user=LoginUser.merchantByUser("OWNER","owner");var entities=mock(MerchantEntityService.class);
  var service=new StoreCreationAccessServiceImpl(entities,mock(MerchantPlanService.class),mock(CollectingAccountPort.class),true);
  var active=new EntityStoresVO(new EntityVO("E1","Entity","ACTIVE",true,null,0,true,true),List.of());
  when(entities.myStores(user)).thenReturn(List.of(active));
  assertTrue(service.access(user).canQuickStart());
  // 待补证照只有「已经开出门店」时才挡快速开店、允许续开（09eba90fd 起）
  var pending=new EntityStoresVO(new EntityVO("E1","Entity","PENDING_LICENSE",false,null,0,true,true),List.of(mock(ai.neargo.shop.merchant.dto.StoreVO.class)));
  when(entities.myStores(user)).thenReturn(List.of(pending));
  assertFalse(service.access(user).canQuickStart());assertTrue(service.access(user).canResumeQuickStart());
  when(entities.myStores(user)).thenReturn(Collections.nCopies(5,active));
  assertFalse(service.access(user).canQuickStart());
 }

 /** 09-API设计 §3.2：每个来源带 entityName、paymentReady；pocket 读的 firstStoreSources 与 sources 同内容 */
 @Test void sourcesCarryEntityNameAndPaymentReadyAndThePocketAlias() {
  var user=LoginUser.merchantByUser("OWNER","owner");var entities=mock(MerchantEntityService.class);
  var plans=mock(MerchantPlanService.class);var collecting=mock(CollectingAccountPort.class);
  var service=new StoreCreationAccessServiceImpl(entities,plans,collecting,true);
  var store=mock(StoreVO.class);when(store.status()).thenReturn("ACTIVE");when(store.market()).thenReturn("TW");when(store.storeNo()).thenReturn("S1");
  var plan=mock(MerchantPlanService.MinePlanVO.class);when(plan.storeQuota()).thenReturn(3);when(plan.storeUsed()).thenReturn(1);
  when(plans.mine(anyString())).thenReturn(plan);
  when(entities.myStores(user)).thenReturn(List.of(
      new EntityStoresVO(new EntityVO("E1","Paid Entity","ACTIVE",true,null,1,true,true),List.of(store)),
      new EntityStoresVO(new EntityVO("E2","Unpaid Entity","ACTIVE",true,null,1,false,true),List.of(store))));
  when(collecting.livePayMerchantNos("E1")).thenReturn(Set.of("PM1"));
  when(collecting.livePayMerchantNos("E2")).thenReturn(Set.of());

  var access=service.access(user);
  assertEquals(2,access.sources().size());
  assertEquals("Paid Entity",access.sources().get(0).entityName());
  assertTrue(access.sources().get(0).paymentReady());
  assertFalse(access.sources().get(1).paymentReady());
  assertTrue(access.storeOpeningSupported());

  var json=new ObjectMapper().valueToTree(access);
  assertEquals(json.get("sources"),json.get("firstStoreSources"));
  assertEquals("E1",json.at("/firstStoreSources/0/entityNo").asString());
  assertTrue(json.at("/sources/0/paymentReady").asBoolean());
  assertTrue(json.get("canQuickStart").isBoolean());
 }
}
