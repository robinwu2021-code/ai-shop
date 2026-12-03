package ai.neargo.shop.merchantbridge.port;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.pay.client.PayInternalApi;
import ai.neargo.shop.pay.client.PayStoredValueMerchantRequests;
import ai.neargo.shop.payclient.RemoteEntitlementCalls;
import ai.neargo.shop.spi.storedvalue.BrandChangeImpactPort;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** Acquires Pay-owned evidence outside Merchant transactions. Transport failure fails closed. */
@Component
public class BrandChangeImpactFacade implements BrandChangeImpactPort {
 private final PayInternalApi remote;
 public BrandChangeImpactFacade(ObjectProvider<PayInternalApi> remote){this.remote=remote.getIfAvailable();}
 public Impact inspect(String tenantNo,String entity,String store){
  var facts=RemoteEntitlementCalls.call(()->remote.svOrganizationImpact(new PayStoredValueMerchantRequests.OrganizationImpact(tenantNo,entity,store)));
  if(facts==null||!tenantNo.equals(facts.tenantNo())||!entity.equals(facts.entityNo())||!store.equals(facts.storeNo()))throw BizException.of(ErrorCode.ENTITLEMENT_FEATURE_UNAVAILABLE);
  return new Impact(facts.complete(),facts.brandFinancialEnabled(),facts.outstandingMinor(),facts.heldMinor(),facts.pendingRecharges(),facts.unattributedAccounts());
 }
}
