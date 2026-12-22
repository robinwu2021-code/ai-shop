package ai.neargo.shop.merchant.brand.impl;

import static ai.neargo.shop.merchant.brand.ManagementModels.Actor;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.merchant.brand.ManagementModels;
import ai.neargo.shop.merchant.brand.ManagementRepository;
import ai.neargo.shop.merchant.brand.ManagementScopeService;
import ai.neargo.shop.merchant.brand.PaymentMerchantScopeService;
import ai.neargo.shop.merchant.paymerchant.CollectingMerchants;
import ai.neargo.shop.merchant.paymerchant.entity.MchPaymentMerchant;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Service;

@Service("paymentMerchantScopeService")
public class PaymentMerchantScopeServiceImpl implements PaymentMerchantScopeService {
 private final ManagementRepository db;private final ManagementScopeService scopes;
 private final CollectingMerchants collecting;
 public PaymentMerchantScopeServiceImpl(ManagementRepository db,ManagementScopeService scopes,CollectingMerchants collecting){this.db=db;this.scopes=scopes;this.collecting=collecting;}
 public List<Map<String,Object>> candidates(Actor a,String m,String entity,String channel,String scene,String store){
  scopes.resolve(a,m);scopes.require(a,m,"ENTITY",entity,"entity.read");scopes.require(a,m,"ENTITY",entity,"payment.merchant.read");
  if(store!=null){scopes.require(a,m,"STORE",store,"store.read");if(!entity.equals(scopes.resourceEntity(a,"STORE",store)))throw BizException.of(ErrorCode.FORBIDDEN);}
  if(channel!=null&&!Set.of("WECHAT","ALIPAY").contains(channel))throw BizException.of(ErrorCode.BAD_REQUEST);
  if(scene!=null&&!Set.of("JSAPI","APP","H5","NATIVE","MICROPAY","PAYCODE").contains(scene))throw BizException.of(ErrorCode.BAD_REQUEST);
  // 支付服务不给支付方式（为空）时不按场景筛；给了就必须包含
  var seen=new HashSet<String>();
  return collecting.active(entity).stream()
   .filter(row->channel==null||channel.equals(row.getPayChannel()))
   .filter(row->store==null||row.getStoreNo()==null||row.getStoreNo().isEmpty()||store.equals(row.getStoreNo()))
   .filter(row->scene==null||row.getPayMethods()==null||authorizedMethods(row.getPayMethods()).contains(scene))
   .filter(row->seen.add(row.getPayMerchantNo()))
   .filter(row->scopes.can(a,m,"PAYMENT_MERCHANT",row.getPayMerchantNo(),"payment.merchant.read"))
   .sorted(java.util.Comparator.comparing(MchPaymentMerchant::getPayMerchantNo))
   .map(this::view).toList();
 }
 private Map<String,Object> view(MchPaymentMerchant row){
  var result=new LinkedHashMap<String,Object>();
  result.put("payMerchantNo",row.getPayMerchantNo());result.put("entityNo",row.getEntityNo());result.put("storeNo",row.getStoreNo());
  result.put("payChannel",row.getPayChannel());result.put("applyStatus",row.getApplyStatus());result.put("payMethods",authorizedMethods(row.getPayMethods()));
  return result;
 }
 private List<String> authorizedMethods(String json){try{return json==null?List.of():db.stringList(json);}catch(RuntimeException e){return List.of();}}
}
