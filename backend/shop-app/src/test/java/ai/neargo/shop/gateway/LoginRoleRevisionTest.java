package ai.neargo.shop.gateway;

import ai.neargo.shop.merchant.service.impl.RolePointStore;
import ai.neargo.shop.merchant.service.impl.StoreRoleGrants;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;

class LoginRoleRevisionTest {
    @Test
    void liveBindingsInvalidateTwoCachesAndNeverPublishRolledBackPermissions() {
        var ds = new DriverManagerDataSource("jdbc:h2:mem:loginroles;MODE=MySQL;DB_CLOSE_DELAY=-1");
        var db = new JdbcTemplate(ds);
        db.execute("create table mch_group(tenant_no varchar, management_no varchar,status varchar,deleted int)");
        db.execute("create table mch_store(tenant_no varchar,store_no varchar,entity_no varchar,deleted int)");
        db.execute("create table mch_entity(tenant_no varchar,entity_no varchar,management_no varchar,deleted int)");
        db.execute("create table mch_role(id bigint,tenant_no varchar,entity_no varchar,role_code varchar,version bigint,deleted int)");
        db.execute("create table mch_role_point(id bigint,tenant_no varchar,entity_no varchar,role_code varchar,perm_code varchar)");
        db.execute("""
                create table mch_grant(id int,tenant_no varchar,management_no varchar,actor_no varchar,
                resource_type varchar,resource_no varchar,grant_kind varchar,role_code varchar,status varchar,
                deleted int,valid_from timestamp,valid_to timestamp)
                """);
        db.update("insert into mch_group values('MAIN','M','ACTIVE',0)");
        db.update("insert into mch_store values('MAIN','S','E',0)");
        db.update("insert into mch_entity values('MAIN','E','M',0)");
        db.update("insert into mch_role values(1,'MAIN','*','R',1,0),(2,'MAIN','E','R',1,0)");
        db.update("insert into mch_role_point values(1,'MAIN','*','R','all'),(2,'MAIN','E','R','cash')");
        db.update("insert into mch_grant values(1,'MAIN','M','MCH:A','STORE','S','ROLE','R','ACTIVE',0,'2020-01-01',null)");
        db.execute("CREATE TABLE mch_role_local(tenant_no varchar,entity_no varchar)");
        var grants = new StoreRoleGrants(db);
        var first = new RolePointStore(db);
        var second = new RolePointStore(db);
        var key = new RolePointStore.Key("E", "R");
        var old = grants.loginRoles("A","E").getFirst().definition();
        assertThat(old.getId()).isEqualTo(2);
        assertThat(grants.loginRoles("A","F")).isEmpty();
        assertThat(grants.loginRoles("B","E")).isEmpty();
        for (var cache : List.of(first, second)) {
            assertThat(cache.effectivePoints(List.of(old)).get(key)).containsExactly("cash");
        }
        var tx = new TransactionTemplate(new DataSourceTransactionManager(ds));
        tx.executeWithoutResult(status -> {
            db.update("update mch_role_point set perm_code='temporary' where entity_no='E'");
            db.update("update mch_role set version=2 where entity_no='E'");
            var inside = grants.loginRoles("A","E").getFirst().definition();
            assertThat(first.effectivePoints(List.of(inside)).get(key)).containsExactly("temporary");
            status.setRollbackOnly();
        });
        tx.executeWithoutResult(status -> {
            db.update("update mch_role_point set perm_code='view' where entity_no='E'");
            db.update("update mch_role set version=2 where entity_no='E'");
        });
        for (var cache : List.of(first, second)) {
            var current = grants.loginRoles("A","E").getFirst().definition();
            assertThat(cache.effectivePoints(List.of(current)).get(key)).containsExactly("view");
        }
        // 并发读取已提交的版本，两份进程内缓存不能命中旧授权。
        java.util.stream.IntStream.range(0, 32).parallel().forEach(i -> {
            var current = grants.loginRoles("A","E").getFirst().definition();
            var cache = i % 2 == 0 ? first : second;
            assertThat(cache.effectivePoints(List.of(current)).get(key)).containsExactly("view");
        });
        db.update("update mch_grant set valid_to='2021-01-01'");
        assertThat(grants.loginRoles("A","E")).isEmpty();
        db.update("insert into mch_role_local values('MAIN','E')");
        db.update("update mch_grant set valid_to=null");
        db.update("update mch_role set deleted=1 where entity_no='E'");
        assertThat(grants.loginRoles("A","E")).isEmpty();
        db.update("insert into mch_role values(3,'MAIN','@SYSTEM','SYS_CLERK',1,0)");
        db.update("update mch_grant set role_code='SYS_CLERK'");
        assertThat(grants.loginRoles("A","E")).extracting(StoreRoleGrants.LoginRole::role).containsExactly("SYS_CLERK");
        db.update("update mch_grant set valid_to=null,status='REVOKED'");
        assertThat(grants.loginRoles("A","E")).isEmpty();
    }
}
