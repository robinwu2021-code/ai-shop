package ai.neargo.shop.commercebridge;

import ai.neargo.shop.payclient.nearpay.NearPayCapability;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.commerce.api.mall.reporting.*;
import ai.neargo.commerce.api.mall.reporting.PurchaseReporting.*;
import ai.neargo.shop.merchant.plan.EntityPlanPurchaseService;
import ai.neargo.shop.merchant.plan.EntityPlanPurchaseService.Actor;
import ai.neargo.shop.commercebridge.PlatformMallAccess.Context;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.context.annotation.Profile;

@Service
@Profile("ops")
@ConditionalOnProperty(name={"commerce.enabled","commerce.mall.http.enabled","commerce.mall.enabled","commerce.mall.payment.enabled","commerce.mall.offline.enabled"},havingValue="true")
public class PlatformMallReporting {
  private final PlatstoreCalls mall;
  private final EntityPlanPurchaseService entities;
  public PlatformMallReporting(PlatstoreCalls mall,EntityPlanPurchaseService entities) {
    this.mall=mall;this.entities=entities;
  }
  public record OrderPage(List<Row> items,String nextCursor,Set<Model> includedModels,long queriedAt) {}
  public record CashRow(String paymentNo,String orderNo,String originalPaymentNo,String direction,String currency,String amountMinor,long occurredAt,String classification,Model model,String entityNo,String storeNo) {}
  public record Summary(Model model,String currency,String classification,String receivedMinor,String refundedMinor,String netMinor,long receiptCount,long refundCount) {}
  public record CashPage(List<Summary> summary,List<CashRow> items,String nextCursor,long queriedAt,String coverage) {}
  public OrderPage orders(Context context,Filter filter,String after,int limit) {
    validate(filter,limit);
    var query=new Query(context.access(),filter,decodeOrder(after),limit+1);
    var rows=new ArrayList<Row>();
    if(context.models().contains(Model.ENTITY)) rows.addAll(entities.searchOperatorOrders(actor(context),query));
    if(context.models().contains(Model.STORE)) rows.addAll(List.of(mall.query("orders/search",query,Row[].class)));
    rows.sort(PurchaseReporting.ORDER);
    boolean more=rows.size()>limit;
    var page=List.copyOf(rows.subList(0,Math.min(limit,rows.size())));
    return new OrderPage(page,more?encodeOrder(page.getLast()):null,context.models(),System.currentTimeMillis());
  }
  /** 资金流水来自支付域的平台收款事实；主应用不再内嵌支付域，near-pay 补「平台收款事实」接口前不可用。 */
  public CashPage cash(Context context,long from,long to,String currency,String entityNo,String storeNo,String after,int limit) {
    validate(new Filter(entityNo,storeNo,null,null,currency,null,null,false),limit);
    throw NearPayCapability.PLATFORM_MALL_CASH_REPORT.unavailable();
  }
  private static Actor actor(Context c){return new Actor(c.operatorNo(),null,null,true);}
  private static void validate(Filter f,int limit){
    if(limit<1 || limit>100) throw bad();
    for(String value:Arrays.asList(f.entityNo(),f.storeNo(),f.orderNo(),f.status())) if(value!=null && (value.isBlank() || value.length()>64)) throw bad();
    if(f.currency()!=null && !f.currency().matches("[A-Z]{3}")) throw bad();
    if(f.createdFrom()!=null && f.createdFrom()<0 || f.createdTo()!=null && f.createdTo()<0 || f.createdFrom()!=null && f.createdTo()!=null && f.createdTo()<=f.createdFrom()) throw bad();
  }
  private static String encode(String raw){return Base64.getUrlEncoder().withoutPadding().encodeToString(raw.getBytes(StandardCharsets.UTF_8));}
  private static String decode(String raw){try{if(raw.length()>512)throw bad();return new String(Base64.getUrlDecoder().decode(raw),StandardCharsets.UTF_8);}catch(IllegalArgumentException e){throw bad();}}
  private static String encodeOrder(Row r){return encode(r.createdAt()+"\n"+r.model()+"\n"+r.orderNo());}
  private static Cursor decodeOrder(String raw){if(raw==null)return null;try{var p=decode(raw).split("\n",-1);if(p.length!=3 || p[2].isBlank() || p[2].length()>64)throw bad();long t=Long.parseLong(p[0]);if(t<0)throw bad();return new Cursor(t,Model.valueOf(p[1]),p[2]);}catch(IllegalArgumentException e){throw bad();}}
  private static BizException bad(){return BizException.of(ErrorCode.BAD_REQUEST);}
}
