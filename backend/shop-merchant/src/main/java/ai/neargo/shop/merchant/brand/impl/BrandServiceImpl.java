package ai.neargo.shop.merchant.brand.impl;

import static ai.neargo.shop.merchant.brand.ManagementModels.Actor;
import static ai.neargo.shop.merchant.brand.ManagementModels.BrandCreate;
import static ai.neargo.shop.merchant.brand.ManagementModels.BrandEdit;
import static ai.neargo.shop.merchant.brand.ManagementModels.StatusChange;
import static ai.neargo.shop.merchant.brand.ManagementModels.text;
import static ai.neargo.shop.merchant.brand.ManagementRepository.hash;
import static ai.neargo.shop.merchant.brand.ManagementRepository.num;
import static ai.neargo.shop.merchant.brand.ManagementRepository.str;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.merchant.brand.BrandService;
import ai.neargo.shop.merchant.brand.ManagementModels;
import ai.neargo.shop.merchant.brand.ManagementRepository;
import ai.neargo.shop.merchant.brand.ManagementScopeService;
import java.sql.Timestamp;
import java.text.Normalizer;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.ArrayList;
import java.util.HashSet;
import org.springframework.stereotype.Service;
import org.springframework.beans.factory.annotation.Autowired;
import ai.neargo.shop.spi.user.StoreOwnershipWritePort;
import ai.neargo.shop.merchant.brand.ManagementModels.BrandLegalEntity;

/**
 * 品牌资料（n_base 四域：品牌与连锁是两个实体）。门店成员、入退连锁、储值状态都在 {@code ChainServiceImpl}；
 * {@code legal_entity_no} 改义为商标权利人。This class never moves customer money.
 */
@Service("brandService")
public class BrandServiceImpl implements BrandService {
 private final ManagementRepository db;private final ManagementScopeService scopes;
 private StoreOwnershipWritePort entityWrites;
 @Autowired public void setEntityWrites(StoreOwnershipWritePort entityWrites){this.entityWrites=entityWrites;}
 public BrandServiceImpl(ManagementRepository db,ManagementScopeService scopes){this.db=db;this.scopes=scopes;}
 Map<String,Object> raw(Actor a,String no){var row=db.one("SELECT * FROM mch_brand WHERE tenant_no=? AND brand_no=? AND deleted=0",a.tenantNo(),no);if(row==null)throw BizException.of(ErrorCode.NOT_FOUND);return row;}
 public Map<String,Object> detail(Actor a,String no){var row=raw(a,no);var m=str(row,"management_no");scopes.resolve(a,m);scopes.require(a,m,"BRAND",no,"brand.read");var result=db.view(row);result.remove("storedValueStatus");result.remove("scopeRevision");result.put("chainCount",num(db.one("SELECT COUNT(*) AS total FROM mch_chain WHERE tenant_no=? AND brand_no=? AND deleted=0",a.tenantNo(),no),"total"));result.put("actions",List.of("brand.read","brand.manage","brand.audit.read","brand.change.decide","sv.issuer.read","sv.issuer.configure","sv.brand.activity.read","sv.brand.activity.manage","sv.brand.activity.publish","sv.brand.activity.approve","sv.brand.report","promotion.activity.read","promotion.activity.manage","promotion.activity.publish","promotion.coupon.read","promotion.coupon.manage","promotion.coupon.issue","promotion.cost.rule.manage").stream().filter(p->scopes.can(a,m,"BRAND",no,p)).toList());return result;}
 public Map<String,Object> create(Actor a,BrandCreate c,String key){
  var name=Normalizer.normalize(text(c.name(),100),Normalizer.Form.NFC);var status=c.status()==null?"DRAFT":c.status();
  if(!Set.of("DRAFT","ACTIVE").contains(status))throw BizException.of(ErrorCode.BAD_REQUEST);validateLogo(c.logo());text(key,64);
  var digest=hash(db.encode(c));return db.write(()->{
   scopes.lock(a,c.managementNo());scopes.resolve(a,c.managementNo());scopes.require(a,c.managementNo(),"SPACE",c.managementNo(),"brand.manage");
   // 建品牌的幂等走统一防重（原 create_key / hash 新库已去掉，Q10）
   String command=db.commandId(a,c.managementNo(),"BRAND_CREATE",key);
   var prior=db.replay(command,digest);if(prior!=null)return prior;
   var row=db.base(a);String no=BizKey.next(BizKey.BRAND);row.put("brand_no",no);row.put("management_no",c.managementNo());row.put("name",name);row.put("name_key",name);row.put("logo",c.logo());row.put("status",status);row.put("scope_revision",0);db.insert("mch_brand",row);
   // Creator receives only this brand, not any entity financial rights.
   scopes.seedBrandCreator(a,c.managementNo(),no);
   var result=db.view(row);db.emit(a,command,no,"BRAND_CREATE",digest,result);return result;
  });
 }
 private static void validateLogo(String logo){if(logo!=null&&!logo.isBlank()&&(!logo.startsWith("/")||logo.startsWith("//")||logo.contains("..")||logo.length()>512))throw BizException.of(ErrorCode.BAD_REQUEST);}
 public Map<String,Object> edit(Actor a,String no,BrandEdit c,String key){validateLogo(c.logo());var name=Normalizer.normalize(text(c.name(),100),Normalizer.Form.NFC);return mutate(a,no,"BRAND_EDIT",key,db.encode(c),c.expectedRevision(),()->db.update("UPDATE mch_brand SET name=?,name_key=?,logo=?,version=version+1,updated_at=?,updated_by=? WHERE tenant_no=? AND brand_no=? AND version=?",name,name,c.logo(),Timestamp.from(Instant.now()),a.actorKey(),a.tenantNo(),no,c.expectedRevision()));}
 public Map<String,Object> editResult(Actor a,String no,String key){
  var m=str(raw(a,no),"management_no");scopes.require(a,m,"SPACE",m,"management.enter");scopes.require(a,m,"BRAND",no,"brand.manage");
  return db.command(a,no,"BRAND_EDIT",key);
 }
 public List<Map<String,Object>> legalEntityCandidates(Actor a,String no){
  var m=str(raw(a,no),"management_no");scopes.require(a,m,"SPACE",m,"management.enter");scopes.require(a,m,"BRAND",no,"brand.manage");
  var candidates=new TreeSet<String>();scopes.ownerAccounts(a).forEach(r->candidates.add(str(r,"entity_no")));
  for(var g:db.rows("SELECT * FROM mch_grant WHERE grant_kind='PERMISSION' AND tenant_no=? AND management_no=? AND actor_no=? AND resource_type='ENTITY' AND permission_code='promotion.sponsor.authorize' AND deleted=0",a.tenantNo(),m,a.actorKey()))if(scopes.valid(a,g,new HashSet<>()))candidates.add(str(g,"resource_no"));
  var result=new ArrayList<Map<String,Object>>();
  for(var entity:candidates){var row=db.one("SELECT entity_no,name FROM mch_entity WHERE tenant_no=? AND entity_no=? AND status='ACTIVE' AND ownership_change_no IS NULL AND deleted=0",a.tenantNo(),entity);if(row!=null)result.add(Map.of("entityNo",entity,"name",str(row,"name")));}
  return List.copyOf(result);
 }
 public Map<String,Object> bindLegalEntity(Actor a,String no,BrandLegalEntity c,String key){
  return mutate(a,no,"BRAND_LEGAL_ENTITY",key,db.encode(c),c.expectedRevision(),()->{
   String m=str(raw(a,no),"management_no");entityWrites.lockEntityAndCheck(a.tenantNo(),c.entityNo());
   var entity=db.one("SELECT entity_no FROM mch_entity WHERE tenant_no=? AND entity_no=? AND status='ACTIVE' AND deleted=0 FOR SHARE",a.tenantNo(),c.entityNo());
   if(entity==null)throw BizException.of(ErrorCode.NOT_FOUND);
   var group=db.one("SELECT management_no FROM mch_entity WHERE tenant_no=? AND entity_no=? AND deleted=0",a.tenantNo(),c.entityNo());
   if(str(group,"management_no")!=null&&!m.equals(str(group,"management_no")))throw BizException.of(ErrorCode.CHAIN_ENTITY_NOT_ELIGIBLE);
   if(scopes.ownerAccounts(a).stream().noneMatch(r->c.entityNo().equals(str(r,"entity_no")))&&!scopes.can(a,m,"ENTITY",c.entityNo(),"promotion.sponsor.authorize"))throw BizException.of(ErrorCode.FORBIDDEN);
   return db.update("UPDATE mch_brand SET legal_entity_no=?,version=version+1,updated_at=?,updated_by=? WHERE tenant_no=? AND brand_no=? AND version=? AND legal_entity_no IS NULL",c.entityNo(),Timestamp.from(Instant.now()),a.actorKey(),a.tenantNo(),no,c.expectedRevision());
  });
 }
 public Map<String,Object> legalEntityResult(Actor a,String no,String key){
  var m=str(raw(a,no),"management_no");scopes.require(a,m,"SPACE",m,"management.enter");scopes.require(a,m,"BRAND",no,"brand.manage");return db.command(a,no,"BRAND_LEGAL_ENTITY",key);
 }
 public Map<String,Object> status(Actor a,String no,StatusChange c,String key){
  if(!Set.of("ACTIVE","INACTIVE").contains(c.targetStatus()))throw BizException.of(ErrorCode.BAD_REQUEST);text(c.reason(),255);
  return mutate(a,no,"BRAND_STATUS",key,db.encode(c),c.expectedRevision(),()->{
   // 还有在用的连锁用着这个品牌，不能停
   if("INACTIVE".equals(c.targetStatus())&&(db.one("SELECT chain_no FROM mch_chain WHERE tenant_no=? AND brand_no=? AND status='ACTIVE' AND deleted=0 LIMIT 1",a.tenantNo(),no)!=null))throw BizException.of(ErrorCode.CONFLICT);
   return db.update("UPDATE mch_brand SET status=?,version=version+1,updated_at=?,updated_by=? WHERE tenant_no=? AND brand_no=? AND version=?",c.targetStatus(),Timestamp.from(Instant.now()),a.actorKey(),a.tenantNo(),no,c.expectedRevision());
  });
 }
 private Map<String,Object> mutate(Actor a,String no,String action,String key,String body,long revision,java.util.function.IntSupplier update){
  var m=str(raw(a,no),"management_no");return db.write(()->{
  scopes.lock(a,m);var row=raw(a,no);if(!m.equals(str(row,"management_no")))throw BizException.of(ErrorCode.CONFLICT);scopes.resolve(a,m);scopes.require(a,m,"BRAND",no,"brand.manage");
  var id=db.commandId(a,no,action,key);var digest=hash(body);var replay=db.replay(id,digest);if(replay!=null)return replay;
  row=db.one("SELECT * FROM mch_brand WHERE tenant_no=? AND brand_no=? FOR UPDATE",a.tenantNo(),no);
  if(num(row,"version")!=revision||update.getAsInt()!=1)throw BizException.of(ErrorCode.CONFLICT);
  var result=db.view(raw(a,no));db.emit(a,id,no,action,digest,result);return result;
 });}
}
