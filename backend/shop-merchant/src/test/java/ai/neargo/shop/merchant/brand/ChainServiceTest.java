package ai.neargo.shop.merchant.brand;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.merchant.brand.impl.BrandServiceImpl;
import ai.neargo.shop.merchant.chain.ChainService;
import ai.neargo.shop.merchant.chain.impl.ChainServiceImpl;
import ai.neargo.shop.spi.storedvalue.BrandChangeImpactPort;
import org.junit.jupiter.api.Test;
import static ai.neargo.shop.merchant.brand.ManagementModels.*;
import static org.assertj.core.api.Assertions.*;
import java.util.*;
import java.util.concurrent.*;
/**
 * 连锁（n_base 四域 WP2）：建连锁校验同集团与主体就绪、结算指定确认后写连锁主体、门店入 / 退 / 换连锁当场生效且按权益准入
 * （TDD-平台基础库换表「连锁按权益准入」，2026-11-28 用户定：不走审批）。
 */
class ChainServiceTest {
 private record Setup(BrandFixture f,ChainService chains,String management,String chain){}
 private static ChainService chains(BrandFixture f,BrandChangeImpactPort impacts){
  return new ChainServiceImpl(f.repo,f.scopes,new ManagementTokenCodec("0123456789abcdefghijklmnopqrstuvwxyz-secret",f.repo.json),impacts,f.numbers());
 }
 private Setup setup() throws Exception {
  var f=new BrandFixture();var m=f.no(f.space(),"managementNo");
  f.scopes.grant(f.owner,m,new GrantCommand("MCH:MA1","STORE","S1","store.read",null,null,false,null,false));
  f.scopes.grant(f.owner,m,new GrantCommand("MCH:MA1","STORE","S1","store.brand.change",null,null,false,null,false));
  var chains=chains(f,(a,e,s)->new BrandChangeImpactPort.Impact(true,false,0,0,0,0));
  var c=f.chain(chains,m,"示例连锁");return new Setup(f,chains,m,f.no(c,"chainNo"));
 }
 private ChainChangeSubmit command(Setup s){
  var check=s.chains.check(s.f.owner,"S1",new ChainChangeCheck("JOIN",s.chain));
  assertThat(check).containsEntry("allowed",true);
  return new ChainChangeSubmit("JOIN",s.chain,(String)check.get("checkToken"),0,0,null,0L,"加入连锁");
 }
 private static void code(org.assertj.core.api.ThrowableAssert.ThrowingCallable call,ErrorCode code){
  assertThatThrownBy(call).isInstanceOfSatisfying(BizException.class,e->assertThat(e.errorCode()).isEqualTo(code));
 }

 // ---------------------------------------------------------------- 建连锁与结算指定

 @Test void createWritesChainAndFirstActiveDesignation() throws Exception {
  var s=setup();
  assertThat(s.f.jdbc.queryForObject("SELECT entity_no FROM mch_chain WHERE chain_no=?",String.class,s.chain)).isEqualTo("E1");
  var d=s.f.jdbc.queryForMap("SELECT entity_no,status,version_index FROM mch_settlement_designation WHERE subject_type='CHAIN' AND subject_no=?",s.chain);
  assertThat(d.get("entity_no")).isEqualTo("E1");assertThat(d.get("status")).isEqualTo("ACTIVE");assertThat(((Number)d.get("version_index")).intValue()).isEqualTo(1);
  assertThat(s.chains.detail(s.f.owner,s.chain)).containsEntry("entityNo","E1").containsEntry("storeCount",0L);
  // 建连锁的人拿到连锁的三项权限
  assertThat(s.f.jdbc.queryForObject("SELECT count(*) FROM mch_grant WHERE resource_type='CHAIN' AND resource_no=? AND status='ACTIVE'",Long.class,s.chain)).isGreaterThanOrEqualTo(1);
 }
 @Test void createRejectsEntityOrBrandOutsideTheGroupOrNotReady() throws Exception {
  var s=setup();var brand=new BrandServiceImpl(s.f.repo,s.f.scopes).create(s.f.owner,new BrandCreate(s.management,"另一品牌",null,"ACTIVE"),"b2");
  String b=s.f.no(brand,"brandNo");
  // 别的集团的主体
  s.f.jdbc.update("UPDATE mch_entity SET management_no='OTHER' WHERE entity_no='E2'");
  code(()->s.chains.create(s.f.owner,new ChainCreate(s.management,"乙连锁",b,"E2"),"c2"),ErrorCode.CHAIN_ENTITY_NOT_ELIGIBLE);
  // 同集团但不在用 / 正在过户
  s.f.jdbc.update("UPDATE mch_entity SET management_no=?,status='INACTIVE' WHERE entity_no='E2'",s.management);
  code(()->s.chains.create(s.f.owner,new ChainCreate(s.management,"乙连锁",b,"E2"),"c3"),ErrorCode.CHAIN_ENTITY_NOT_ELIGIBLE);
  s.f.jdbc.update("UPDATE mch_entity SET status='ACTIVE',ownership_change_no='OC1' WHERE entity_no='E2'");
  code(()->s.chains.create(s.f.owner,new ChainCreate(s.management,"乙连锁",b,"E2"),"c4"),ErrorCode.CHAIN_ENTITY_NOT_ELIGIBLE);
  // 别的集团的品牌
  s.f.jdbc.update("UPDATE mch_brand SET management_no='OTHER' WHERE brand_no=?",b);
  code(()->s.chains.create(s.f.owner,new ChainCreate(s.management,"乙连锁",b,"E1"),"c5"),ErrorCode.CHAIN_ENTITY_NOT_ELIGIBLE);
  assertThat(s.f.jdbc.queryForObject("SELECT count(*) FROM mch_chain",Long.class)).isEqualTo(1);
  // 不是集团成员的人不能建（集团对他不可见）
  code(()->s.chains.create(s.f.other,new ChainCreate(s.management,"丙连锁",b,"E1"),"c6"),ErrorCode.NOT_FOUND);
 }
 @Test void acceptedDesignationReplacesTheChainEntity() throws Exception {
  var s=setup();s.f.jdbc.update("UPDATE mch_entity SET management_no=? WHERE entity_no='E2'",s.management);
  var draft=s.chains.designate(s.f.owner,s.chain,new DesignationCreate("E2",null,"换主体收款"),"d1");
  assertThat(draft).containsEntry("status","DRAFT").containsEntry("versionIndex",2L);
  assertThat(s.f.jdbc.queryForObject("SELECT entity_no FROM mch_chain WHERE chain_no=?",String.class,s.chain)).isEqualTo("E1");
  // 同时只留一份草稿
  code(()->s.chains.designate(s.f.owner,s.chain,new DesignationCreate("E2",null,null),"d2"),ErrorCode.CONFLICT);
  // 被指定主体的老板确认（MA2 是 E2 的老板，不是集团成员）
  var accepted=s.chains.accept(s.f.other,s.f.no(draft,"designationNo"),"a1");
  assertThat(accepted).containsEntry("status","ACTIVE");
  assertThat(s.f.jdbc.queryForObject("SELECT entity_no FROM mch_chain WHERE chain_no=?",String.class,s.chain)).isEqualTo("E2");
  assertThat(s.f.jdbc.queryForObject("SELECT status FROM mch_settlement_designation WHERE subject_no=? AND version_index=1",String.class,s.chain)).isEqualTo("SUPERSEDED");
  assertThat(s.chains.accept(s.f.other,s.f.no(draft,"designationNo"),"a1")).containsEntry("status","ACTIVE");
  code(()->s.chains.accept(s.f.other,s.f.no(draft,"designationNo"),"a2"),ErrorCode.CONFLICT);
 }
 @Test void strangerCannotAcceptADesignation() throws Exception {
  var s=setup();s.f.jdbc.update("UPDATE mch_entity SET management_no=? WHERE entity_no='E2'",s.management);
  s.f.jdbc.update("INSERT INTO mch_account VALUES('MAIN','MA4','U4','E9','外人',true,'ACTIVE',0)");
  var draft=s.chains.designate(s.f.owner,s.chain,new DesignationCreate("E2",null,null),"d1");
  code(()->s.chains.accept(new Actor("MAIN","MCH:MA4"),s.f.no(draft,"designationNo"),"x"),ErrorCode.NOT_FOUND);
  assertThat(s.f.jdbc.queryForObject("SELECT entity_no FROM mch_chain WHERE chain_no=?",String.class,s.chain)).isEqualTo("E1");
 }
 @Test void membersShowOwnershipAndClearing() throws Exception {
  var s=setup();s.chains.submit(s.f.owner,"S1",command(s),"join");
  var stores=s.chains.stores(s.f.owner,s.chain);
  assertThat(stores).singleElement().satisfies(x->assertThat(x).containsEntry("storeNo","S1").containsEntry("ownership","DIRECT").containsEntry("clearingRequired",false));
  // 连锁主体换成 E2 后，S1（E1）要清分；E1 仍在本集团 → 仍是直营
  s.f.jdbc.update("UPDATE mch_chain SET entity_no='E2' WHERE chain_no=?",s.chain);
  assertThat(s.chains.stores(s.f.owner,s.chain)).singleElement().satisfies(x->assertThat(x).containsEntry("ownership","DIRECT").containsEntry("clearingRequired",true));
  s.f.jdbc.update("UPDATE mch_entity SET management_no='OTHER' WHERE entity_no='E1'");
  assertThat(s.chains.stores(s.f.owner,s.chain)).singleElement().satisfies(x->assertThat(x).containsEntry("ownership","FRANCHISE"));
 }
 @Test void chainWithMembersCannotBeDeactivated() throws Exception {
  var s=setup();s.chains.submit(s.f.owner,"S1",command(s),"join");
  code(()->s.chains.status(s.f.owner,s.chain,new ChainStatusChange("INACTIVE",null,null),"stop"),ErrorCode.CONFLICT);
 }

 // ---------------------------------------------------------------- 门店入 / 退 / 换连锁

 @Test void simultaneousRequestsAllowOnlyOneActiveBinding() throws Exception {
  var s=setup();var c=command(s);var gate=new CountDownLatch(1);var pool=Executors.newFixedThreadPool(2);
  try {
   var tasks=new ArrayList<Future<Map<String,Object>>>();
   for(int i=0;i<2;i++){final String key="change-"+i;tasks.add(pool.submit(()->{gate.await();try{return s.chains.submit(s.f.owner,"S1",c,key);}catch(BizException e){return Map.of();}}));}
   gate.countDown();var results=new ArrayList<Map<String,Object>>();for(var t:tasks)results.add(t.get(10,TimeUnit.SECONDS));
   assertThat(results.stream().filter(x->!x.isEmpty()).count()).isEqualTo(1);
   var result=results.stream().filter(x->!x.isEmpty()).findFirst().orElseThrow();
   assertThat(result).containsEntry("applied",true).containsEntry("admissionBasis","LEGACY");
   assertThat(s.f.jdbc.queryForObject("SELECT count(*) FROM mch_chain_store WHERE store_no='S1' AND status='ACTIVE'",Long.class)).isEqualTo(1);
   assertThat(s.f.jdbc.queryForObject("SELECT chain_no FROM mch_chain_store WHERE store_no='S1' AND status='ACTIVE'",String.class)).isEqualTo(s.chain);
  }finally{pool.shutdownNow();}
 }
 @Test void replayReturnsOriginalButChangedCommandConflicts() throws Exception {
  var s=setup();var c=command(s);var original=s.chains.submit(s.f.owner,"S1",c,"same");
  assertThat(original).containsEntry("applied",true);
  assertThat(s.chains.submit(s.f.owner,"S1",c,"same")).containsEntry("changeNo",original.get("changeNo"));
  assertThatThrownBy(()->s.chains.submit(s.f.owner,"S1",new ChainChangeSubmit("LEAVE",null,c.checkToken(),0,0,null,null,"其他"),"same")).isInstanceOf(BizException.class);
 }
 @Test void actionMustMatchTheCurrentMembership() throws Exception {
  var s=setup();
  code(()->s.chains.check(s.f.owner,"S1",new ChainChangeCheck("LEAVE",null)),ErrorCode.CHAIN_NOT_FOUND_FOR_STORE);
  code(()->s.chains.check(s.f.owner,"S1",new ChainChangeCheck("MOVE",s.chain)),ErrorCode.BAD_REQUEST);
  s.chains.submit(s.f.owner,"S1",command(s),"join");
  code(()->s.chains.check(s.f.owner,"S1",new ChainChangeCheck("JOIN",s.chain)),ErrorCode.CONFLICT);
 }
 @Test void switchMovesTheStoreBetweenChains() throws Exception {
  var s=setup();s.chains.submit(s.f.owner,"S1",command(s),"join");
  var second=s.f.no(s.f.chain(s.chains,s.management,"第二连锁"),"chainNo");
  var check=s.chains.check(s.f.owner,"S1",new ChainChangeCheck("SWITCH",second));
  assertThat(check).containsEntry("allowed",true).containsEntry("fromChainNo",s.chain).containsEntry("toChainNo",second);
  var moved=s.chains.submit(s.f.owner,"S1",new ChainChangeSubmit("SWITCH",second,(String)check.get("checkToken"),
    ((Number)check.get("storeVersion")).longValue(),((Number)check.get("bindingRevision")).longValue(),((Number)check.get("fromRevision")).longValue(),((Number)check.get("toRevision")).longValue(),"换连锁"),"switch");
  assertThat(moved).containsEntry("applied",true);
  assertThat(s.f.jdbc.queryForObject("SELECT chain_no FROM mch_chain_store WHERE store_no='S1' AND status='ACTIVE'",String.class)).isEqualTo(second);
  assertThat(s.f.jdbc.queryForObject("SELECT scope_revision FROM mch_chain WHERE chain_no=?",Long.class,s.chain)).isEqualTo(2);
 }
 @Test void staleTokenAndUnknownOrFinancialImpactsNeverApply() throws Exception {
  var s=setup();var c=command(s);s.f.jdbc.update("UPDATE mch_store SET version=1 WHERE store_no='S1'");
  assertThatThrownBy(()->s.chains.submit(s.f.owner,"S1",c,"stale")).isInstanceOf(BizException.class);
  var unknown=chains(s.f,(a,e,st)->new BrandChangeImpactPort.Impact(false,false,0,0,0,0));
  assertThat(unknown.check(s.f.owner,"S1",new ChainChangeCheck("JOIN",s.chain))).containsEntry("allowed",false);
  var fresh=new ChainChangeSubmit("JOIN",s.chain,(String)unknown.check(s.f.owner,"S1",new ChainChangeCheck("JOIN",s.chain)).get("checkToken"),1,0,null,0L,"加入连锁");
  assertThat(unknown.submit(s.f.owner,"S1",fresh,"unknown")).containsEntry("applied",false);
  assertThat(s.f.jdbc.queryForObject("SELECT count(*) FROM mch_chain_store",Long.class)).isZero();
 }
 @Test void originalSubmitReplaysAfterBindingHasChanged() throws Exception {
  var s=setup();var c=command(s);var original=s.chains.submit(s.f.owner,"S1",c,"original");var no=s.f.no(original,"changeNo");
  // 已改绑后影响检查依赖不可用，重放仍返回原结果（不重算）
  var unavailable=chains(s.f,(a,e,st)->{throw new IllegalStateException("Pay unavailable");});
  assertThat(unavailable.submit(s.f.owner,"S1",c,"original")).containsEntry("changeNo",no).containsEntry("applied",true);
 }
 @Test void currentStoreAndChainVersionsAreFrozenInCheck() throws Exception {
  var s=setup();var c=command(s);
  var forged=new ChainChangeSubmit("JOIN",s.chain,c.checkToken(),0,0,null,999L,"修改版本");
  assertThatThrownBy(()->s.chains.submit(s.f.owner,"S1",forged,"forged")).isInstanceOf(BizException.class);
 }
 @Test void impactBlockerNeverApplies() throws Exception {
  var s=setup();var c=command(s);
  var indebted=chains(s.f,(a,e,st)->new BrandChangeImpactPort.Impact(true,false,1,0,0,0));
  var result=indebted.submit(s.f.owner,"S1",c,"after-debt");
  assertThat(result).containsEntry("applied",false);assertThat(result.get("blockers")).asList().containsExactly("STORED_VALUE_UNRESOLVED");
  assertThat(s.f.jdbc.queryForObject("SELECT count(*) FROM mch_chain_store",Long.class)).isZero();
 }
 @Test void newModelStoreNeedsChainEntitlement() throws Exception {
  var s=setup();s.f.jdbc.update("UPDATE mch_store SET commerce_model='STORE_V1' WHERE store_no='S1'");
  var check=s.chains.check(s.f.owner,"S1",new ChainChangeCheck("JOIN",s.chain));
  assertThat(check).containsEntry("allowed",false).containsEntry("nextAction","BUY");
  assertThat(check.get("blockers")).asList().containsExactly("CHAIN_ENTITLEMENT_REQUIRED");
  var c=new ChainChangeSubmit("JOIN",s.chain,(String)check.get("checkToken"),0,0,null,0L,"加入连锁");
  assertThat(s.chains.submit(s.f.owner,"S1",c,"no-entitlement")).containsEntry("applied",false);
  assertThat(s.f.jdbc.queryForObject("SELECT count(*) FROM mch_chain_store",Long.class)).isZero();
  // 过期的、撤销的都不算
  long now=System.currentTimeMillis();
  grant(s,"G1",now-200_000,now-100_000,"ENDED");grant(s,"G2",now-100_000,null,"REVOKED");
  assertThat(s.chains.check(s.f.owner,"S1",new ChainChangeCheck("JOIN",s.chain))).containsEntry("allowed",false);
  grant(s,"G3",now-100_000,now+86_400_000L,"ACTIVE");
  check=s.chains.check(s.f.owner,"S1",new ChainChangeCheck("JOIN",s.chain));
  assertThat(check).containsEntry("allowed",true);
  @SuppressWarnings("unchecked") var admission=(Map<String,Object>)check.get("admission");assertThat(admission).containsEntry("basis","ENTITLEMENT").containsEntry("entitledUntil",now+86_400_000L);
  var applied=s.chains.submit(s.f.owner,"S1",new ChainChangeSubmit("JOIN",s.chain,(String)check.get("checkToken"),0,0,null,0L,"加入连锁"),"entitled");
  assertThat(applied).containsEntry("applied",true).containsEntry("admissionBasis","ENTITLEMENT");
  assertThat(s.f.jdbc.queryForObject("SELECT admission_basis FROM mch_chain_store WHERE store_no='S1' AND status='ACTIVE'",String.class)).isEqualTo("ENTITLEMENT");
 }
 @Test void leavingTheChainNeedsNoEntitlement() throws Exception {
  var s=setup();s.chains.submit(s.f.owner,"S1",command(s),"join");
  s.f.jdbc.update("UPDATE mch_store SET commerce_model='STORE_V1' WHERE store_no='S1'");
  var check=s.chains.check(s.f.owner,"S1",new ChainChangeCheck("LEAVE",null));
  assertThat(check).containsEntry("allowed",true);
  long storeVersion=((Number)check.get("storeVersion")).longValue(),binding=((Number)check.get("bindingRevision")).longValue(),from=((Number)check.get("fromRevision")).longValue();
  var left=s.chains.submit(s.f.owner,"S1",new ChainChangeSubmit("LEAVE",null,(String)check.get("checkToken"),storeVersion,binding,from,null,"退出连锁"),"leave");
  assertThat(left).containsEntry("applied",true);
  assertThat(s.f.jdbc.queryForObject("SELECT count(*) FROM mch_chain_store WHERE store_no='S1' AND status='ACTIVE'",Long.class)).isZero();
  assertThat(s.f.jdbc.queryForObject("SELECT count(*) FROM mch_chain_store WHERE store_no='S1' AND active_store_no IS NOT NULL",Long.class)).isZero();
 }
 private static void grant(Setup s,String no,long start,Long end,String state){
  s.f.jdbc.update("INSERT INTO mch_store_end_grant(tenant_no,grant_no,store_no,end_code,entitlement_code,start_at,end_at,state) VALUES('MAIN',?,'S1','CHAIN','END_CHAIN',?,?,?)",no,start,end,state);
 }
 @Test void revocationCommittedWhileMutationWaitsIsObserved() throws Exception {
  org.junit.jupiter.api.Assumptions.assumeTrue(System.getProperty("p1.mysql.url")!=null,"MySQL repeatable-read regression");
  var s=setup();var staff=new Actor("MAIN","MCH:MA3");
  var brands=new BrandServiceImpl(s.f.repo,s.f.scopes);var brand=s.f.no(brands.create(s.f.owner,new BrandCreate(s.management,"示例品牌",null,"ACTIVE"),"brand-create"),"brandNo");
  s.f.scopes.grant(s.f.owner,s.management,new GrantCommand(staff.actorKey(),"SPACE",s.management,"management.enter",null,null,false,null,false));
  var grant=s.f.scopes.grant(s.f.owner,s.management,new GrantCommand(staff.actorKey(),"BRAND",brand,"brand.manage",null,null,false,null,false));
  var started=new CountDownLatch(1);var pool=Executors.newSingleThreadExecutor();
  try{var future=s.f.repo.write(()->{
   s.f.scopes.lock(s.f.owner,s.management);
   var task=pool.submit(()->{started.countDown();return brands.edit(staff,brand,new BrandEdit("不得修改",null,0),"revoked-edit");});
   try{started.await();Thread.sleep(300);}catch(InterruptedException e){throw new RuntimeException(e);}
   s.f.scopes.revoke(s.f.owner,s.management,(String)grant.get("grantNo"),0,"撤回授权");return task;
  });
  assertThatThrownBy(()->future.get(10,TimeUnit.SECONDS)).isInstanceOf(ExecutionException.class).hasCauseInstanceOf(BizException.class);
  assertThat(brands.detail(s.f.owner,brand)).containsEntry("name","示例品牌");
  }finally{pool.shutdownNow();}
 }
}
