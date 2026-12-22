package ai.neargo.shop.merchant.brand.impl;

import static ai.neargo.shop.merchant.brand.ManagementModels.Actor;
import static ai.neargo.shop.merchant.brand.ManagementModels.GrantCommand;
import static ai.neargo.shop.merchant.brand.ManagementModels.text;
import static ai.neargo.shop.merchant.brand.ManagementRepository.bool;
import static ai.neargo.shop.merchant.brand.ManagementRepository.hash;
import static ai.neargo.shop.merchant.brand.ManagementRepository.instant;
import static ai.neargo.shop.merchant.brand.ManagementRepository.num;
import static ai.neargo.shop.merchant.brand.ManagementRepository.str;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.merchant.brand.ManagementModels;
import ai.neargo.shop.merchant.brand.ManagementRepository;
import ai.neargo.shop.merchant.brand.ManagementScopeService;
import ai.neargo.shop.merchant.paymerchant.CollectingMerchants;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.springframework.stereotype.Service;

/** Explicit management authorization, independent of the currently selected store. */
@Service("managementScopeService")
public class ManagementScopeServiceImpl implements ManagementScopeService {
 final ManagementRepository db;
 private final CollectingMerchants collecting;
 private static final org.slf4j.Logger LOG=org.slf4j.LoggerFactory.getLogger(ManagementScopeServiceImpl.class);
 private static final Map<String,Set<String>> PERMISSIONS=Map.of(
  "SPACE",Set.of("management.enter","management.resource.read","management.grant.manage","brand.manage","chain.manage","brand.change.read","brand.change.decide","sv.policy.read","sv.policy.manage","sv.store.activity.approve","sv.store.report.all"),
  "BRAND",Set.of("promotion.activity.read","promotion.activity.manage","promotion.activity.publish","promotion.coupon.read","promotion.coupon.manage","promotion.coupon.issue","promotion.cost.rule.manage","brand.read","brand.manage","brand.audit.read","brand.change.read","brand.change.decide","sv.issuer.read","sv.issuer.configure","sv.policy.read","sv.policy.manage","sv.brand.activity.read","sv.brand.activity.manage","sv.brand.activity.publish","sv.brand.activity.approve","sv.brand.report","sv.activity.report"),
  // 连锁运营（n_base 四域）：建 / 改连锁、下发、结算指定与确认；储值、营销码仍挂 BRAND（资源号 = 连锁号）
  "CHAIN",Set.of("chain.manage","chain.goods.release","settlement.designate","settlement.accept"),
  "STORE",Set.of("promotion.participate","store.read","store.brand.change","sv.issuer.read","sv.issuer.configure","sv.policy.read","sv.policy.manage","sv.store.activity.read","sv.store.activity.manage","sv.store.activity.publish","sv.store.report","sv.activity.report"),
  // 连锁内门店分组（n_base 四域 05 §4.4）：组上的授权覆盖它的成员门店（区域经理），能力码与 STORE 相同
  "STORE_GROUP",Set.of("promotion.participate","store.read","store.brand.change","sv.issuer.read","sv.issuer.configure","sv.policy.read","sv.policy.manage","sv.store.activity.read","sv.store.activity.manage","sv.store.activity.publish","sv.store.report","sv.activity.report"),
  "ENTITY",Set.of("promotion.sponsor.authorize","promotion.cost.read","promotion.cost.authorize","promotion.cost.confirm","entity.read","payment.merchant.read","sv.issuer.settlement.authorize","sv.issuer.collection.confirm","sv.settlement.read","sv.settlement.generate","sv.settlement.reconcile","sv.settlement.dispute","sv.settlement.dispute.resolve","sv.settlement.adjust","sv.settlement.payment.register","sv.settlement.receipt.confirm","sv.settlement.payment.void","sv.settlement.audit"),
  "PAYMENT_MERCHANT",Set.of("payment.merchant.read"));
 public ManagementScopeServiceImpl(ManagementRepository db,CollectingMerchants collecting){this.db=db;this.collecting=collecting;}
 public Map<String,Object> space(Actor a,String m){return db.one("SELECT * FROM mch_group WHERE tenant_no=? AND management_no=? AND deleted=0",a.tenantNo(),m);}
 public Map<String,Object> resolve(Actor a,String m){
  var space=space(a,m);if(space==null||!"ACTIVE".equals(str(space,"status"))||!can(a,m,"SPACE",m,"management.enter"))throw BizException.of(ErrorCode.NOT_FOUND);
  return db.view(space);
 }
 public void lock(Actor a,String m){
  var row=db.one("SELECT * FROM mch_group WHERE tenant_no=? AND management_no=? AND deleted=0 FOR UPDATE",a.tenantNo(),m);
  if(row==null||!"ACTIVE".equals(str(row,"status")))throw BizException.of(ErrorCode.NOT_FOUND);
 }
 public boolean can(Actor a,String m,String type,String no,String permission){
  var s=space(a,m);if(s==null||!"ACTIVE".equals(str(s,"status"))||!PERMISSIONS.getOrDefault(type,Set.of()).contains(permission))return false;
  if(a.actorKey().equals(str(s,"owner_actor_no"))){
   if("SPACE".equals(type)&&m.equals(no))return true;
   if(ownedChainOrBrand(a,m,type,no))return true;
  }
  for(var g:db.rows("SELECT * FROM mch_grant WHERE grant_kind='PERMISSION' AND tenant_no=? AND management_no=? AND actor_no=? AND resource_type=? AND resource_no=? AND permission_code=? AND deleted=0",a.tenantNo(),m,a.actorKey(),type,no,permission))
   if(valid(a,g,new HashSet<>()))return true;
  return "STORE".equals(type)&&groupGrantCovers(a,m,no,permission);
 }
 /** 门店分组上的授权覆盖组内、且仍是该连锁生效成员的门店（n_base 四域 AC10） */
 private boolean groupGrantCovers(Actor a,String m,String store,String permission){
  for(var g:db.rows("SELECT g.* FROM mch_grant g JOIN mch_store_group sg ON sg.tenant_no=g.tenant_no AND sg.group_no=g.resource_no AND sg.deleted=0"
    +" JOIN mch_store_group_member sm ON sm.tenant_no=sg.tenant_no AND sm.group_no=sg.group_no"
    +" JOIN mch_chain_store cs ON cs.tenant_no=sm.tenant_no AND cs.chain_no=sg.chain_no AND cs.store_no=sm.store_no AND cs.status='ACTIVE' AND cs.deleted=0"
    +" WHERE g.grant_kind='PERMISSION' AND g.tenant_no=? AND g.management_no=? AND g.actor_no=? AND g.resource_type='STORE_GROUP' AND sm.store_no=? AND g.permission_code=? AND g.deleted=0",
    a.tenantNo(),m,a.actorKey(),store,permission))
   if(valid(a,g,new HashSet<>()))return true;
  return false;
 }
 public boolean valid(Actor a,Map<String,Object> g,Set<String> seen){
  if(g==null||!"ACTIVE".equals(str(g,"status"))||seen.size()>=8||!seen.add(str(g,"grant_no")))return false;
  String recipient=str(g,"actor_no");
  if(recipient==null||db.one("SELECT mch_account_no FROM mch_account WHERE tenant_no=? AND "+(recipient.startsWith("MCH:")?"mch_account_no":"login_no")+"=? AND status='ACTIVE' AND deleted=0",a.tenantNo(),recipient.substring(recipient.indexOf(':')+1))==null)return false;
  var now=Instant.now();var from=instant(g.get("valid_from"));var to=instant(g.get("valid_to"));
  if(now.isBefore(from)||(to!=null&&!now.isBefore(to)))return false;
  var m=space(a,str(g,"management_no"));if(m==null||!"ACTIVE".equals(str(m,"status")))return false;
  String source=str(g,"authority_source_type"),no=str(g,"authority_source_no");
  if("SPACE_OWNER".equals(source))return no.equals(str(m,"management_no"))&&ownedBySpace(a,m,str(g,"resource_type"),str(g,"resource_no"));
  if("OWNER_ACCOUNT".equals(source)){
   var account=db.one("SELECT * FROM mch_account WHERE tenant_no=? AND mch_account_no=? AND status='ACTIVE' AND is_owner=true AND deleted=0",a.tenantNo(),no);
   return account!=null&&resourceEntity(a,str(g,"resource_type"),str(g,"resource_no")).equals(str(account,"entity_no"));
  }
  if(!"PARENT_GRANT".equals(source))return false;
  var parent=db.one("SELECT * FROM mch_grant WHERE grant_kind='PERMISSION' AND tenant_no=? AND grant_no=? AND deleted=0",a.tenantNo(),no);
  return parent!=null&&bool(parent,"delegatable")&&Objects.equals(str(g,"management_no"),str(parent,"management_no"))
   &&Objects.equals(str(g,"resource_type"),str(parent,"resource_type"))&&Objects.equals(str(g,"resource_no"),str(parent,"resource_no"))
   &&Objects.equals(str(g,"permission_code"),str(parent,"permission_code"))&&valid(a,parent,seen);
 }
 boolean ownedBySpace(Actor a,Map<String,Object> space,String type,String no){
  return "SPACE".equals(type)&&no.equals(str(space,"management_no"))||ownedChainOrBrand(a,str(space,"management_no"),type,no);
 }
 /** 集团下的品牌或连锁。储值、营销码仍挂 BRAND 资源、资源号是连锁号（迁移令连锁号 = 原品牌号），所以 BRAND 也认连锁号 */
 private boolean ownedChainOrBrand(Actor a,String m,String type,String no){
  boolean chain=("CHAIN".equals(type)||"BRAND".equals(type))&&db.one("SELECT chain_no FROM mch_chain WHERE tenant_no=? AND management_no=? AND chain_no=? AND deleted=0",a.tenantNo(),m,no)!=null;
  if("STORE_GROUP".equals(type))return db.one("SELECT g.group_no FROM mch_store_group g JOIN mch_chain c ON c.tenant_no=g.tenant_no AND c.chain_no=g.chain_no AND c.deleted=0 WHERE g.tenant_no=? AND c.management_no=? AND g.group_no=? AND g.deleted=0",a.tenantNo(),m,no)!=null;
  return chain||"BRAND".equals(type)&&db.one("SELECT brand_no FROM mch_brand WHERE tenant_no=? AND management_no=? AND brand_no=? AND deleted=0",a.tenantNo(),m,no)!=null;
 }
 public String resourceEntity(Actor a,String type,String no){
  if("PAYMENT_MERCHANT".equals(type))return paymentMerchantEntity(a,no);
  Map<String,Object> row=switch(type){
   case "ENTITY" -> db.one("SELECT entity_no FROM mch_entity WHERE tenant_no=? AND entity_no=? AND deleted=0",a.tenantNo(),no);
   case "STORE" -> db.one("SELECT entity_no FROM mch_store WHERE tenant_no=? AND store_no=? AND deleted=0",a.tenantNo(),no);
   default -> null;
  };return row==null?"":str(row,"entity_no");
 }
 /**
  * 收款号属于哪个主体：支付服务只能按主体查，所以先列出可能的主体（本人名下的，加上授权过这个号的老板的），再逐个核对名下有没有它。
  * 查不到支付服务时抛出，不当成「不属于」。
  */
 private String paymentMerchantEntity(Actor a,String no){
  var entities=new java.util.LinkedHashSet<String>();for(var owner:ownerAccounts(a))entities.add(str(owner,"entity_no"));
  for(var row:db.rows("SELECT DISTINCT ac.entity_no FROM mch_grant g JOIN mch_account ac ON ac.tenant_no=g.tenant_no AND ac.mch_account_no=g.authority_source_no AND ac.deleted=0 WHERE g.grant_kind='PERMISSION' AND g.tenant_no=? AND g.resource_type='PAYMENT_MERCHANT' AND g.resource_no=? AND g.authority_source_type='OWNER_ACCOUNT' AND g.deleted=0",a.tenantNo(),no))entities.add(str(row,"entity_no"));
  for(String entity:entities)if(entity!=null&&collecting.payMerchantNos(entity).contains(no))return entity;
  return "";
 }
 /** 建集团页要列的收款号；支付服务查不到时不列，不挡住整页 */
 private List<Map<String,Object>> paymentMerchants(String entity){
  try{return collecting.payMerchantNos(entity).stream().map(no->Map.<String,Object>of("payMerchantNo",no)).toList();}
  catch(RuntimeException e){LOG.warn("[management] 问不到主体 {} 的收款号：{}",entity,e.toString());return List.of();}
 }
 public void require(Actor a,String m,String type,String no,String permission){if(!can(a,m,type,no,permission))throw BizException.of(ErrorCode.FORBIDDEN);}
 public List<Map<String,Object>> ownerAccounts(Actor a){
  boolean mch=a.actorKey().startsWith("MCH:");String no=a.actorKey().substring(a.actorKey().indexOf(':')+1);
  return db.rows("SELECT * FROM mch_account WHERE tenant_no=? AND "+(mch?"mch_account_no":"login_no")+"=? AND status='ACTIVE' AND is_owner=true AND deleted=0",a.tenantNo(),no);
 }
 public Map<String,Object> context(Actor a){
  var spaces=db.rows("SELECT DISTINCT s.* FROM mch_group s WHERE s.tenant_no=? AND s.status='ACTIVE' AND s.deleted=0 AND (s.owner_actor_no=? OR EXISTS (SELECT 1 FROM mch_grant g WHERE g.grant_kind='PERMISSION' AND g.tenant_no=s.tenant_no AND g.management_no=s.management_no AND g.actor_no=? AND g.status='ACTIVE' AND g.deleted=0)) ORDER BY s.id DESC",a.tenantNo(),a.actorKey(),a.actorKey()).stream()
   .filter(s->can(a,str(s,"management_no"),"SPACE",str(s,"management_no"),"management.enter"))
   .map(s->{var v=db.view(s);v.put("actions",PERMISSIONS.get("SPACE").stream().filter(p->can(a,str(s,"management_no"),"SPACE",str(s,"management_no"),p)).sorted().toList());return v;}).toList();
  return Map.of("actorKey",a.actorKey(),"spaces",spaces,"canBootstrap",!ownerAccounts(a).isEmpty(),"bootstrapSources",ownerAccounts(a).stream().map(x->{var entity=db.one("SELECT name FROM mch_entity WHERE tenant_no=? AND entity_no=? AND deleted=0",a.tenantNo(),str(x,"entity_no"));return Map.of("accountNo",str(x,"mch_account_no"),"entityNo",str(x,"entity_no"),"entityName",entity==null?"—":str(entity,"name"),"stores",db.rows("SELECT store_no AS storeNo,name FROM mch_store WHERE tenant_no=? AND entity_no=? AND deleted=0",a.tenantNo(),str(x,"entity_no")),"paymentMerchants",paymentMerchants(str(x,"entity_no")));}).toList());
 }
 public Map<String,Object> create(Actor a,String name,String source,String key){
  name=text(name,64);key=text(key,64);final String n=name,k=key;
  String hash=ManagementRepository.hash(db.encode(List.of(n,source)));
  return db.write(()->{
   if(ownerAccounts(a).stream().noneMatch(x->source.equals(str(x,"mch_account_no"))))throw BizException.of(ErrorCode.FORBIDDEN);
   // Lock the source row, so concurrent initialization using the same key is serialized.
   db.one("SELECT mch_account_no FROM mch_account WHERE tenant_no=? AND mch_account_no=? FOR UPDATE",a.tenantNo(),source);
   // 建集团的幂等走统一防重（原 bootstrap_key / hash 新库已去掉，Q10）：同一人同一幂等键重放上次结果，内容不同报冲突
   String command=db.commandId(a,"SPACE","SPACE_CREATE",k);
   var prior=db.replay(command,hash);if(prior!=null)return prior;
   var row=db.base(a);String no=BizKey.next(BizKey.MANAGEMENT_SPACE);
   row.put("management_no",no);row.put("name",n);row.put("owner_actor_no",a.actorKey());row.put("status","ACTIVE");row.put("bootstrap_source_account_no",source);row.put("auth_revision",0);
   db.insert("mch_group",row);seedOwnedResource(a,no,"SPACE",no,PERMISSIONS.get("SPACE"));var result=db.view(row);db.emit(a,command,no,"SPACE_CREATE",hash,result);return result;
  });
 }
 // Called only inside the authorized creation transaction, never from a grant API.
 public void seedBrandCreator(Actor a,String m,String brand){
  require(a,m,"SPACE",m,"brand.manage");
  if(db.one("SELECT brand_no FROM mch_brand WHERE tenant_no=? AND management_no=? AND brand_no=? AND created_by=? AND deleted=0",a.tenantNo(),m,brand,a.actorKey())==null)throw BizException.of(ErrorCode.FORBIDDEN);
  seedOwnedResource(a,m,"BRAND",brand,PERMISSIONS.get("BRAND"));
 }
 public void seedChainCreator(Actor a,String m,String chain){
  require(a,m,"SPACE",m,"chain.manage");
  if(db.one("SELECT chain_no FROM mch_chain WHERE tenant_no=? AND management_no=? AND chain_no=? AND created_by=? AND deleted=0",a.tenantNo(),m,chain,a.actorKey())==null)throw BizException.of(ErrorCode.FORBIDDEN);
  seedOwnedResource(a,m,"CHAIN",chain,PERMISSIONS.get("CHAIN"));
 }
 private void seedOwnedResource(Actor a,String m,String type,String no,Set<String> permissions){
  for(String permission:permissions){var g=db.base(a);g.put("grant_no",BizKey.next(BizKey.MANAGEMENT_GRANT));g.put("management_no",m);g.put("actor_no",a.actorKey());g.put("resource_type",type);g.put("resource_no",no);g.put("permission_code",permission);g.put("status","ACTIVE");g.put("valid_from",Timestamp.from(Instant.now()));g.put("delegatable",1);g.put("authority_source_type","SPACE_OWNER");g.put("authority_source_no",m);g.put("authority_snapshot",db.encode(Map.of("actor",a.actorKey(),"creationAuthorized",true)));g.put("grant_kind","PERMISSION");db.insert("mch_grant",g);}
 }
 public Set<String> permissions(String type){return PERMISSIONS.getOrDefault(type,Set.of());}
 public Map<String,Object> grant(Actor a,String m,GrantCommand c){return grant(a,m,c,null);}
 public Map<String,Object> grant(Actor a,String m,GrantCommand c,String key){return db.write(()->{
  lock(a,m);require(a,m,"SPACE",m,"management.grant.manage");
  String digest=ManagementRepository.hash(db.encode(c));
  String command=key==null?null:db.commandId(a,m,"GRANT_ISSUE",key);
  if(command!=null){var prior=db.replay(command,digest);if(prior!=null){requireGrantResource(a,m,prior);return prior;}}

  new Actor(a.tenantNo(),c.actorNo());
  if(!PERMISSIONS.getOrDefault(c.resourceType(),Set.of()).contains(c.permissionCode()))throw BizException.of(ErrorCode.BAD_REQUEST);
  String target=c.actorNo().substring(c.actorNo().indexOf(':')+1);
  // Existing entity membership is required for a grant recipient; arbitrary user identifiers are not an invitation mechanism.
  if(db.one("SELECT mch_account_no FROM mch_account WHERE tenant_no=? AND "+(c.actorNo().startsWith("MCH:")?"mch_account_no":"login_no")+"=? AND status='ACTIVE' AND deleted=0",a.tenantNo(),target)==null)throw BizException.of(ErrorCode.NOT_FOUND);
  var space=space(a,m);String sourceType=null,sourceNo=null;
  if(a.actorKey().equals(str(space,"owner_actor_no"))&&ownedBySpace(a,space,c.resourceType(),c.resourceNo())){sourceType="SPACE_OWNER";sourceNo=m;}
  if(sourceType==null){String entity=resourceEntity(a,c.resourceType(),c.resourceNo());var owner=ownerAccounts(a).stream().filter(x->!entity.isEmpty()&&entity.equals(str(x,"entity_no"))).findFirst();if(owner.isPresent()){sourceType="OWNER_ACCOUNT";sourceNo=str(owner.get(),"mch_account_no");}}
  if(sourceType==null){for(var g:db.rows("SELECT * FROM mch_grant WHERE grant_kind='PERMISSION' AND tenant_no=? AND management_no=? AND actor_no=? AND resource_type=? AND resource_no=? AND permission_code=? AND delegatable=1 AND deleted=0",a.tenantNo(),m,a.actorKey(),c.resourceType(),c.resourceNo(),c.permissionCode()))if(valid(a,g,new HashSet<>())){sourceType="PARENT_GRANT";sourceNo=str(g,"grant_no");break;}}
  if(sourceType==null)throw BizException.of(ErrorCode.FORBIDDEN);
  var from=c.validFrom()==null?Instant.now():c.validFrom();if(c.validTo()!=null&&!c.validTo().isAfter(from))throw BizException.of(ErrorCode.BAD_REQUEST);
  var existing=db.one("SELECT * FROM mch_grant WHERE grant_kind='PERMISSION' AND tenant_no=? AND management_no=? AND actor_no=? AND resource_type=? AND resource_no=? AND permission_code=?",a.tenantNo(),m,c.actorNo(),c.resourceType(),c.resourceNo(),c.permissionCode());
  if(existing!=null&&c.expectedRevision()==null){
   if(!valid(a,existing,new HashSet<>())||bool(existing,"delegatable")!=c.delegatable()||c.validFrom()!=null||c.validTo()!=null)throw BizException.of(ErrorCode.CONFLICT);
   var result=db.view(existing);if(command!=null)db.emit(a,command,m,"GRANT_ISSUE",digest,result);return result;
  }
  String no=existing==null?BizKey.next(BizKey.MANAGEMENT_GRANT):str(existing,"grant_no");
  if("PARENT_GRANT".equals(sourceType)&&sourceNo.equals(no))throw BizException.of(ErrorCode.FORBIDDEN);
  var row=existing==null?db.base(a):new LinkedHashMap<>(existing);
  if(existing!=null){if(c.expectedRevision()!=num(existing,"version")||!"ACTIVE".equals(str(existing,"status"))&&!c.reactivate())throw BizException.of(ErrorCode.CONFLICT);}
  row.put("grant_no",no);row.put("management_no",m);row.put("actor_no",c.actorNo());row.put("resource_type",c.resourceType());row.put("resource_no",c.resourceNo());row.put("permission_code",c.permissionCode());row.put("status","ACTIVE");row.put("valid_from",Timestamp.from(from));row.put("valid_to",c.validTo()==null?null:Timestamp.from(c.validTo()));row.put("delegatable",c.delegatable()?1:0);row.put("authority_source_type",sourceType);row.put("authority_source_no",sourceNo);row.put("authority_snapshot",db.encode(Map.of("actor",a.actorKey(),"type",sourceType,"no",sourceNo)));
  row.put("grant_kind","PERMISSION");
  if(existing==null)db.insert("mch_grant",row);
  else{int changed=db.update("UPDATE mch_grant SET status='ACTIVE',valid_from=?,valid_to=?,delegatable=?,authority_source_type=?,authority_source_no=?,authority_snapshot=?,updated_at=?,updated_by=?,version=version+1 WHERE tenant_no=? AND grant_no=? AND version=?",row.get("valid_from"),row.get("valid_to"),row.get("delegatable"),sourceType,sourceNo,row.get("authority_snapshot"),Timestamp.from(Instant.now()),a.actorKey(),a.tenantNo(),no,c.expectedRevision());if(changed!=1)throw BizException.of(ErrorCode.CONFLICT);}
  db.update("UPDATE mch_group SET auth_revision=auth_revision+1,version=version+1,updated_at=?,updated_by=? WHERE tenant_no=? AND management_no=?",Timestamp.from(Instant.now()),a.actorKey(),a.tenantNo(),m);
  var result=db.view(db.one("SELECT * FROM mch_grant WHERE grant_kind='PERMISSION' AND tenant_no=? AND grant_no=?",a.tenantNo(),no));
  db.emit(a,command==null?ManagementRepository.hash(a.tenantNo()+no+result.get("revision")):command,m,command==null?"GRANT_CHANGED":"GRANT_ISSUE",digest,result);return result;
 });}
 public boolean canDelegate(Actor a,String m,String type,String no,String permission){
  var space=space(a,m);if(space==null)return false;
  if(a.actorKey().equals(str(space,"owner_actor_no"))&&ownedBySpace(a,space,type,no))return true;
  String entity=resourceEntity(a,type,no);if(!entity.isEmpty()&&ownerAccounts(a).stream().anyMatch(owner->entity.equals(str(owner,"entity_no"))))return true;
  return db.rows("SELECT * FROM mch_grant WHERE grant_kind='PERMISSION' AND tenant_no=? AND management_no=? AND actor_no=? AND resource_type=? AND resource_no=? AND permission_code=? AND delegatable=1 AND deleted=0",a.tenantNo(),m,a.actorKey(),type,no,permission).stream().anyMatch(grant->valid(a,grant,new HashSet<>()));
 }
 public Map<String,Object> grantResult(Actor a,String m,String action,String key){
  if(!Set.of("GRANT_ISSUE","GRANT_REVOKE").contains(action))throw BizException.of(ErrorCode.BAD_REQUEST);
  require(a,m,"SPACE",m,"management.enter");require(a,m,"SPACE",m,"management.resource.read");require(a,m,"SPACE",m,"management.grant.manage");var result=db.command(a,m,action,key);requireGrantResource(a,m,result);return result;
 }
 private void requireGrantResource(Actor a,String m,Map<String,Object> grant){
  if(!canDelegate(a,m,(String)grant.get("resourceType"),(String)grant.get("resourceNo"),(String)grant.get("permissionCode")))throw BizException.of(ErrorCode.FORBIDDEN);
 }
 public Map<String,Object> revoke(Actor a,String m,String no,long revision,String reason){return revoke(a,m,no,revision,reason,null);}
 public Map<String,Object> revoke(Actor a,String m,String no,long revision,String reason,String key){return db.write(()->{
  lock(a,m);require(a,m,"SPACE",m,"management.grant.manage");text(reason,255);
  String digest=ManagementRepository.hash(db.encode(List.of(no,revision,reason)));
  String command=key==null?null:db.commandId(a,m,"GRANT_REVOKE",key);
  if(command!=null){var prior=db.replay(command,digest);if(prior!=null){requireGrantResource(a,m,prior);return prior;}}

  var row=db.one("SELECT * FROM mch_grant WHERE grant_kind='PERMISSION' AND tenant_no=? AND management_no=? AND grant_no=? AND deleted=0",a.tenantNo(),m,no);
  if(row==null)throw BizException.of(ErrorCode.NOT_FOUND);
  // The revoker must also control the grant's actual resource, not just its space.
  if(!canDelegate(a,m,str(row,"resource_type"),str(row,"resource_no"),str(row,"permission_code")))throw BizException.of(ErrorCode.FORBIDDEN);
  if("SPACE".equals(str(row,"resource_type"))&&str(row,"actor_no").equals(str(space(a,m),"owner_actor_no")))throw BizException.of(ErrorCode.CONFLICT);
  if("REVOKED".equals(str(row,"status"))){var result=db.view(row);if(command!=null)db.emit(a,command,m,"GRANT_REVOKE",digest,result);return result;}
  if(num(row,"version")!=revision)throw BizException.of(ErrorCode.CONFLICT);
  db.update("UPDATE mch_grant SET status='REVOKED',version=version+1,updated_at=?,updated_by=? WHERE tenant_no=? AND grant_no=? AND version=?",Timestamp.from(Instant.now()),a.actorKey(),a.tenantNo(),no,revision);
  db.update("UPDATE mch_group SET auth_revision=auth_revision+1,version=version+1,updated_at=?,updated_by=? WHERE tenant_no=? AND management_no=?",Timestamp.from(Instant.now()),a.actorKey(),a.tenantNo(),m);
  var result=db.view(db.one("SELECT * FROM mch_grant WHERE grant_kind='PERMISSION' AND tenant_no=? AND grant_no=?",a.tenantNo(),no));db.emit(a,command==null?ManagementRepository.hash(a.tenantNo()+no+result.get("revision")):command,m,command==null?"GRANT_REVOKED":"GRANT_REVOKE",command==null?ManagementRepository.hash(reason):digest,result);return result;
 });}
}
