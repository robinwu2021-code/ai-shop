package ai.neargo.shop.merchant.port;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.geo.ReachGeoProps;
import ai.neargo.shop.merchant.mapper.MerchantMappers.OperatorAccessMapper;
import ai.neargo.shop.merchant.mapper.MerchantMappers.PersonnelMapper;
import ai.neargo.shop.merchant.mapper.MerchantMappers.PersonnelStoreMapper;
import ai.neargo.shop.merchant.mapper.ReachMatchMapper;
import ai.neargo.shop.merchant.reach.ReachSnapshot;
import ai.neargo.shop.merchant.reach.ReachSnapshotCache;
import ai.neargo.shop.merchant.reach.ReachSnapshotLoader;
import ai.neargo.shop.merchant.service.impl.StoreRoleGrants;
import ai.neargo.shop.spi.user.MerchantOperatorAccessPort.Query;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import java.sql.Connection;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.apache.ibatis.executor.statement.StatementHandler;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.plugin.Interceptor;
import org.apache.ibatis.plugin.Intercepts;
import org.apache.ibatis.plugin.Invocation;
import org.apache.ibatis.plugin.Signature;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.mybatis.spring.transaction.SpringManagedTransactionFactory;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.support.TransactionTemplate;

class MerchantSnapshotQueryTest {
    private final DriverManagerDataSource source = new DriverManagerDataSource(
            "jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1;QUERY_STATISTICS=TRUE");
    private final JdbcTemplate db = new JdbcTemplate(source);

    private <T> T mapper(Class<T> type, Interceptor... observers) {
        var config = new MybatisConfiguration();
        config.setEnvironment(new Environment("test", new SpringManagedTransactionFactory(), source));
        for (var observer : observers) config.addInterceptor(observer);
        config.addMapper(type);
        return new SqlSessionTemplate(new SqlSessionFactoryBuilder().build(config)).getMapper(type);
    }

    @BeforeEach
    void seed() {
        db.execute("CREATE TABLE mch_entity(tenant_no varchar,entity_no varchar,management_no varchar,"
                + "status varchar,archived_at timestamp,deleted int,version int)");
        db.execute("CREATE TABLE mch_store(tenant_no varchar,entity_no varchar,store_no varchar,"
                + "name varchar,accepting_orders int,deleted int,version int)");
        db.update("INSERT INTO mch_entity VALUES('MAIN','E','M','ACTIVE',NULL,0,8)");
        db.update("INSERT INTO mch_store VALUES('MAIN','E','S','shop',1,0,1)");
    }

    private void roles() {
        db.execute("CREATE TABLE mch_account(tenant_no varchar,entity_no varchar,mch_account_no varchar,"
                + "login_no varchar,is_owner int,status varchar,deleted int)");
        db.execute("CREATE TABLE mch_group(tenant_no varchar,management_no varchar,status varchar,deleted int)");
        db.execute("CREATE TABLE mch_grant(id int,tenant_no varchar,management_no varchar,actor_no varchar,"
                + "resource_type varchar,resource_no varchar,grant_kind varchar,role_code varchar,status varchar,"
                + "deleted int,valid_from timestamp,valid_to timestamp)");
        db.execute("CREATE TABLE mch_role_local(tenant_no varchar,entity_no varchar)");
        db.execute("CREATE TABLE mch_role(id bigint,tenant_no varchar,entity_no varchar,"
                + "role_code varchar,version bigint,deleted int)");
        db.execute("CREATE TABLE mch_role_point(tenant_no varchar,entity_no varchar,"
                + "role_code varchar,perm_code varchar)");
        db.update("INSERT INTO mch_account VALUES('MAIN','E','A','U',0,'ACTIVE',0)");
        db.update("INSERT INTO mch_group VALUES('MAIN','M','ACTIVE',0)");
        db.update("INSERT INTO mch_grant VALUES(1,'MAIN','M','MCH:A','STORE','S','ROLE','R','ACTIVE',0,"
                + "'2020-01-01',NULL)");
        db.update("INSERT INTO mch_role VALUES(1,'MAIN','*','R',7,0)");
        db.update("INSERT INTO mch_role_point VALUES('MAIN','*','R','biz:read')");
    }

    @EnableTransactionManagement
    static class Transactions {}

    @Intercepts(@Signature(type = StatementHandler.class, method = "prepare", args = {Connection.class, Integer.class}))
    static class SnapshotTrace implements Interceptor {
        final List<Connection> connections = new ArrayList<>();

        @Override
        public Object intercept(Invocation invocation) throws Throwable {
            var connection = (Connection) invocation.getArgs()[0];
            assertThat(connection.getAutoCommit()).isFalse();
            assertThat(connection.getTransactionIsolation()).isEqualTo(Connection.TRANSACTION_REPEATABLE_READ);
            connections.add(connection);
            return invocation.proceed();
        }
    }

    @Test
    void operatorDecisionUsesOneRepeatableReadConnection() {
        roles();
        var trace = new SnapshotTrace();
        try (var context = new AnnotationConfigApplicationContext()) {
            context.register(Transactions.class);
            context.registerBean(ModuleDataSources.PLATFORM_TX_MANAGER, DataSourceTransactionManager.class,
                    () -> new DataSourceTransactionManager(source));
            context.registerBean(OperatorAccessMapper.class, () -> mapper(OperatorAccessMapper.class, trace));
            context.refresh();
            var access = new MerchantOperatorAccessPortImpl(context.getBean(OperatorAccessMapper.class));
            assertThat(access.allowed(new Query("MAIN", "E", "S", "A", "MERCHANT", "MCH", "biz:read"))).isTrue();
            assertThat(trace.connections).hasSize(3).allMatch(c -> c == trace.connections.getFirst());
        }
    }

    @Test
    void operatorRejectsShadowedOrForeignPointsAndAmbiguousLogins() {
        roles();
        var access = mapper(OperatorAccessMapper.class);
        var query = new Query("MAIN", "E", "S", "U", "MERCHANT", "USR", "biz:read");
        var now = Timestamp.from(Instant.now());
        assertThat(access.selectAccess(query, now)).singleElement().matches(row -> row.allowed());
        budget(3);
        db.update("INSERT INTO mch_role VALUES(2,'MAIN','E','R',2,0)");
        db.update("INSERT INTO mch_role_point VALUES('OTHER','E','R','biz:read')");
        assertThat(access.selectAccess(query, now)).noneMatch(row -> row.allowed());
        db.update("INSERT INTO mch_role_point VALUES('MAIN','E','R','*')");
        assertThat(access.selectAccess(query, now)).singleElement().matches(row -> row.allowed());
        db.update("UPDATE mch_group SET status='DISABLED'");
        assertThat(access.selectAccess(query, now)).noneMatch(row -> row.allowed());
        db.update("INSERT INTO mch_account VALUES('MAIN','E','B','U',1,'ACTIVE',0)");
        assertThat(access.selectAccess(query, now)).noneMatch(row -> row.allowed());
    }

    @Test
    void ownerShortcutRequiresTheExplicitOwnerFlag() {
        roles();
        var access = mapper(OperatorAccessMapper.class);
        var query = new Query("MAIN", "E", "S", "A", "MERCHANT", "MCH", "biz:manage");
        var now = Timestamp.from(Instant.now());
        db.update("UPDATE mch_account SET is_owner=2");
        assertThat(access.selectAccess(query, now)).noneMatch(row -> row.allowed());
        db.update("UPDATE mch_account SET is_owner=1");
        assertThat(access.selectAccess(query, now)).singleElement().matches(row -> row.allowed());
        db.update("UPDATE mch_store SET accepting_orders=0");
        assertThat(access.selectAccess(query, now)).isEmpty();
    }

    @Test
    void manyStoreGrantsKeepGrantOrderAndExcludeMovedStores() {
        roles();
        db.update("INSERT INTO mch_store SELECT 'MAIN','E',CONCAT('S',X),'shop',1,0,1 FROM SYSTEM_RANGE(2,65)");
        db.update("INSERT INTO mch_grant SELECT X,'MAIN','M','MCH:A','STORE',CONCAT('S',X),'ROLE','R',"
                + "'ACTIVE',0,'2020-01-01',NULL FROM SYSTEM_RANGE(2,65)");
        db.update("UPDATE mch_store SET entity_no='OTHER' WHERE store_no='S5'");
        var grants = new StoreRoleGrants(db);
        var login = grants.loginRoles("A", "E");
        var accounts = grants.ofAccounts(List.of("A"));
        assertThat(login).hasSize(64);
        assertThat(login.getLast().definition().getVersion()).isEqualTo(7);
        assertThat(accounts).extracting(StoreRoleGrants.StoreRole::storeNo)
                .containsExactlyElementsOf(login.stream().map(StoreRoleGrants.LoginRole::storeNo).toList())
                .doesNotContain("S5").endsWith("S64", "S65");
        budget(4);
        db.update("UPDATE mch_group SET deleted=1");
        assertThat(grants.loginRoles("A", "E")).isEmpty();
        assertThat(grants.has("A", "S", "R")).isFalse();
    }

    @Test
    void assignmentsPreserveAmbiguityAndRejectArchivedParents() {
        db.execute("CREATE TABLE mch_personnel(tenant_no varchar,entity_no varchar,personnel_no varchar,"
                + "name varchar,mch_account_no varchar,status varchar,version bigint,deleted int)");
        db.execute("CREATE TABLE mch_personnel_store(tenant_no varchar,entity_no varchar,store_no varchar,"
                + "personnel_no varchar,assignment_no varchar,level_code varchar,public_visible int,sort_order int,"
                + "valid_from timestamp,valid_to timestamp,status varchar,version bigint,deleted int)");
        db.update("INSERT INTO mch_personnel VALUES('MAIN','E','P','name','A','ACTIVE',2,0)");
        db.update("INSERT INTO mch_personnel_store SELECT 'MAIN','E','S','P',CONCAT('A',X),'L',1,X,"
                + "'2021-01-01',NULL,'ACTIVE',3,0 FROM SYSTEM_RANGE(1,2)");
        var links = mapper(PersonnelMapper.class);
        var assignments = mapper(PersonnelStoreMapper.class);
        var at = LocalDateTime.of(2021, 1, 1, 0, 0);
        assertThat(links.selectCurrentOperatorPersonnel("MAIN", "E", "S", "A", at)).hasSize(2);
        assertThat(assignments.selectEffectiveAssignments("MAIN", "E", "S", Set.of("P"), at)).hasSize(2);
        budget(4);
        db.update("UPDATE mch_entity SET archived_at=CURRENT_TIMESTAMP");
        assertThat(links.selectCurrentOperatorPersonnel("MAIN", "E", "S", "A", at)).isEmpty();
        assertThat(assignments.selectEffectiveAssignments("MAIN", "E", "S", Set.of("P"), at)).isEmpty();
    }

    @Test
    void chainStoresAvoidPerStoreQueriesAndRejectPreparingBindings() {
        db.execute("CREATE TABLE mch_chain(tenant_no varchar,chain_no varchar,status varchar,"
                + "scope_revision bigint,deleted int)");
        db.execute("CREATE TABLE mch_chain_store(binding_no varchar,tenant_no varchar,store_no varchar,"
                + "chain_no varchar,status varchar,deleted int)");
        db.update("INSERT INTO mch_chain VALUES('MAIN','B','ACTIVE',3,0)");
        db.update("INSERT INTO mch_store SELECT 'MAIN','E',CONCAT('S',X),'shop',1,0,1 FROM SYSTEM_RANGE(2,64)");
        db.update("INSERT INTO mch_chain_store SELECT store_no,'MAIN',store_no,'B','ACTIVE',0 FROM mch_store");
        var scope = new MemberOperatingScopePortImpl(db);
        var current = scope.resolve("MAIN", "E", "S");
        assertThat(scope.stores(current)).hasSize(64).allMatch(s -> s.revision() == 3 && s.scopeNo().equals("B"));
        budget(5);
        db.update("INSERT INTO mch_chain_store VALUES('BS','MAIN','S2','NEW','PREPARING',0)");
        assertThatThrownBy(() -> scope.stores(current)).isInstanceOf(BizException.class);
        db.update("UPDATE mch_chain_store SET status='ACTIVE' WHERE binding_no='BS'");
        assertThatThrownBy(() -> scope.stores(current)).isInstanceOf(BizException.class);
    }

    @Test
    void reachProbePreservesTableOrderAndDetectsOffsettingChanges() {
        db.execute("CREATE TABLE mch_store_service_area(version int)");
        db.execute("CREATE TABLE mch_store_fulfillment(version int)");
        db.update("INSERT INTO mch_store_service_area VALUES(3),(2)");
        var reach = mapper(ReachMatchMapper.class);
        assertThat(reach.snapshotVersion()).isEqualTo("1/8/1/1/2/5/0/0");
        budget(2);
        db.update("DELETE FROM mch_store_service_area WHERE version=3");
        db.update("INSERT INTO mch_store_fulfillment VALUES(3)");
        assertThat(reach.snapshotVersion()).isEqualTo("1/8/1/1/1/2/1/3");
    }

    @Test
    void rolledBackReachConfigurationDoesNotEnterTheSharedSkipWindow() {
        db.execute("CREATE TABLE mch_store_service_area(version int)");
        db.execute("CREATE TABLE mch_store_fulfillment(version int)");
        var loader = mock(ReachSnapshotLoader.class);
        when(loader.load()).thenReturn(new ReachSnapshot(Map.of(), Set.of("uncommitted")),
                new ReachSnapshot(Map.of(), Set.of("S")));
        var props = new ReachGeoProps();
        props.setSnapshotProbeSkipMs(60000);
        var manager = new DataSourceTransactionManager(source);
        var cache = new ReachSnapshotCache(loader, mapper(ReachMatchMapper.class), props, manager);
        new TransactionTemplate(manager).executeWithoutResult(status -> {
            db.update("INSERT INTO mch_store_service_area VALUES(3)");
            assertThat(cache.get().unlimitedStores()).containsOnly("uncommitted");
            status.setRollbackOnly();
        });
        var committed = cache.get();
        assertThat(committed.unlimitedStores()).containsOnly("S");
        assertThat(cache.get()).isSameAs(committed);
        budget(4);
    }

    private void budget(int maxQueries) {
        var tables = Pattern.compile("(?i)\\b(?:from|join)\\s+(mch_\\w+)");
        var counts = db.query("""
                SELECT sql_statement, execution_count FROM information_schema.query_statistics
                WHERE UPPER(TRIM(sql_statement)) LIKE 'SELECT%' AND LOWER(sql_statement) LIKE '%mch_%'
                """, (rs, n) -> {
            String sql = rs.getString(1);
            assertThat(tables.matcher(sql).results().map(m -> m.group(1)).distinct().count())
                    .as(sql).isBetween(1L, 3L);
            return rs.getInt(2);
        });
        assertThat(counts.stream().mapToInt(Integer::intValue).sum()).isBetween(1, maxQueries);
    }
}
