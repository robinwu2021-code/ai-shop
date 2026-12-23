package ai.neargo.shop.member.scope;
import org.junit.jupiter.api.Test;import static org.assertj.core.api.Assertions.*;import ai.neargo.shop.common.BizException;import java.util.concurrent.*;
class MemberBrandScopeTest {
 @Test void sameBrandDifferentEntitiesShareIdentityButNotPrivateProfile() throws Exception {
  var f=new ScopeFixture();var member=f.members.enroll("MAIN","E1","S1","P1","A","甲店私有备注");
  var second=f.members.require("MAIN","E2","S2",member.scopeMemberNo());assertThat(second.customerNo()).isEqualTo("P1");
  var local=f.query.detail("MAIN","E1","S1",member.scopeMemberNo());var other=f.query.detail("MAIN","E2","S2",member.scopeMemberNo());
  assertThat(local.remark()).isEqualTo("甲店私有备注");assertThat(other.remark()).isNull();assertThat(other.sourceStoreNo()).isEqualTo("S1");
  assertThat(f.members.enroll("MAIN","E2","S2","P1","B",null).scopeMemberNo()).isEqualTo(member.scopeMemberNo());
 }
 @Test void crossBrandAndIndependentStoresAreIsolated() throws Exception {
  var f=new ScopeFixture();var m=f.members.enroll("MAIN","E1","S1","P1","A",null);
  assertThatThrownBy(()->f.members.require("MAIN","E1","S3",m.scopeMemberNo())).isInstanceOf(BizException.class);
  assertThatThrownBy(()->f.members.require("MAIN","E1","S4",m.scopeMemberNo())).isInstanceOf(BizException.class);
  assertThat(f.members.enroll("MAIN","E1","S4","P1","A",null).scopeMemberNo()).isNotEqualTo(m.scopeMemberNo());
 }
 @Test void concurrentEnrollmentHasOneMembershipAndTwoPrivateProfiles() throws Exception {
  var f=new ScopeFixture();var pool=Executors.newFixedThreadPool(2);try{var gate=new CountDownLatch(1);var a=pool.submit(()->{gate.await();return f.members.enroll("MAIN","E1","S1","P1","A",null);});var b=pool.submit(()->{gate.await();return f.members.enroll("MAIN","E2","S2","P1","B",null);});gate.countDown();assertThat(a.get(10,TimeUnit.SECONDS).scopeMemberNo()).isEqualTo(b.get(10,TimeUnit.SECONDS).scopeMemberNo());assertThat(f.scopeRows()).isEqualTo(1);assertThat(f.jdbc.queryForObject("SELECT COUNT(*) FROM mbr_store_profile",Long.class)).isEqualTo(2);}finally{pool.shutdownNow();}
 }
 @Test void legacyImportNeedsStoreProvenanceAndDoesNotShareEntityRemarks() throws Exception {
  var f=new ScopeFixture();f.entityMember("OLD1","P1","E1","S1","ACTIVE","私有");f.entityMember("UNKNOWN","P2","E1",null,"ACTIVE","未知");f.entityMember("OTHER","P3","E1","S3","ACTIVE","另一品牌");
  var page=f.query.search("MAIN","E2","S2","A","138",null,20);
  assertThat(page.items()).hasSize(1);assertThat(page.items().getFirst().remark()).isNull();
  assertThat(f.scopeRows()).isEqualTo(1);
  // 再搜一遍不重复导入
  assertThat(f.query.search("MAIN","E2","S2","A","138",null,20).items()).hasSize(1);assertThat(f.scopeRows()).isEqualTo(1);
 }
 @Test void entityRemarkWithoutStoreAuthorshipIsNeverCopiedIntoStoreProfile() throws Exception {var f=new ScopeFixture();f.entityMember("OLD1","P1","E1","S1","ACTIVE","主体备注可能由另一门店修改");var page=f.query.search("MAIN","E1","S1","A","138",null,20);assertThat(page.items()).hasSize(1);assertThat(page.items().getFirst().remark()).isNull();assertThat(f.jdbc.queryForObject("SELECT remark FROM mbr_member WHERE member_no='OLD1'",String.class)).isEqualTo("主体备注可能由另一门店修改");}
 @Test void scopeRowHasNoEntityAndNeverTouchesTheEntityRow() throws Exception {
  var f=new ScopeFixture();f.entityMember("OLD1","P1","E1","S1","ACTIVE","主体备注");
  var m=f.members.enroll("MAIN","E1","S1","P1","A",null);
  var row=f.jdbc.queryForMap("SELECT entity_no,scope_type,scope_no,joined_at FROM mbr_member WHERE member_no=?",m.scopeMemberNo());
  assertThat(row.get("entity_no")).isNull();assertThat(row.get("scope_type")).isEqualTo("BRAND");assertThat(row.get("scope_no")).isEqualTo("B1");assertThat(row.get("joined_at")).isNotNull();
  assertThat(f.jdbc.queryForObject("SELECT COUNT(*) FROM mbr_member WHERE entity_no='E1'",Long.class)).isEqualTo(1);
  // 主体会员号不是范围会员号，按号取人不能串
  assertThatThrownBy(()->f.members.require("MAIN","E1","S1","OLD1")).isInstanceOf(BizException.class);
 }
 @Test void samePersonInTwoEntitiesOfOneBrandIsImportedOnceWithBothStoreProfiles() throws Exception {
  var f=new ScopeFixture();f.entityMember("OLD1","P1","E1","S1","ACTIVE",null);f.entityMember("OLD2","P1","E2","S2","ACTIVE",null);
  assertThat(f.query.search("MAIN","E1","S1","A","138",null,20).items()).hasSize(1);
  assertThat(f.scopeRows()).isEqualTo(1);assertThat(f.jdbc.queryForObject("SELECT COUNT(*) FROM mbr_store_profile",Long.class)).isEqualTo(2);
 }
}
