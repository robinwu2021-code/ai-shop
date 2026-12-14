package ai.neargo.commerce.persistence;

import ai.neargo.commerce.api.access.AccessDenied;
import ai.neargo.commerce.api.common.*;
import ai.neargo.commerce.api.subscription.AccessSegment;
import ai.neargo.commerce.core.spi.Period;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.Set;
import ai.neargo.commerce.persistence.platform.JdbcPlatformEndGrantStore;
import ai.neargo.commerce.persistence.platform.JdbcPlatformEndGrantStore.Change;
import ai.neargo.commerce.persistence.platform.JdbcPlatformEndGrantStore.Task;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.FileSystemResource;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.transaction.support.TransactionTemplate;
import static org.junit.jupiter.api.Assertions.*;

class PlatformEndActivationMysqlTest {
    @Test void purchaseRollbackPlatformFailureRetryAndRevocationHaveSeparateCommitBoundaries() {
        try (var mall = new MysqlDatabase(); var platform = new MysqlDatabase()) {
            new ResourceDatabasePopulator(
                    new ClassPathResource("db/mall/subscription/V1__mall_subscription.sql"),
                    new ClassPathResource("db/mall/fulfillment/V1__mall_fulfillment.sql")).execute(mall.ds);
            platformSchema(platform);
            mall.jdbc.execute("""
                    CREATE TABLE mall_end_entitlement(tenant_no VARCHAR(32),end_code VARCHAR(64),
                    entitlement_code VARCHAR(64),scope VARCHAR(16),client_id VARCHAR(128),enabled INT,
                    deleted INT,release_status VARCHAR(16),allowed_business_types JSON)
                    """);
            mall.jdbc.update("""
                    INSERT INTO mall_end_entitlement VALUES ('T','POS','RIGHT','STORE','client',1,0,'GA','["RETAIL"]')
                    """);
            var store = new StoreRef("T","store");
            var mallTx = new TransactionTemplate(new DataSourceTransactionManager(mall.ds));
            var platformTx = new TransactionTemplate(new DataSourceTransactionManager(platform.ds));
            var activation = new JdbcEndActivation(mall.ds,platform.ds,n -> UUID.randomUUID().toString());
            var repo = new JdbcSubscriptionRepository(mall.ds,n -> UUID.randomUUID().toString(),activation);
            var access = new JdbcPlatformEndAccessRepository(platform.ds);
            var period = new Period("period","component","ORDER","plan","v1","PRO",100L,100L,500L,
                    Map.of("RIGHT","POS"),1,0,"TWD","p1",false);
            var segment = new AccessSegment(period.no(),"RIGHT",Instant.ofEpochMilli(100),Instant.ofEpochMilli(600));
            var command = new StoreSnapshot(store,"entity","RETAIL",StoreStatus.ACTIVE,CommerceModel.STORE_V1);
            mallTx.executeWithoutResult(tx -> {
                repo.ensureAccount(command,"actor");
                repo.revise(store,"RIGHT","rollback",100L,1,List.of(),List.of(segment),List.of(period),"actor");
                assertTrue(repo.segments(store,"RIGHT").contains(segment));
                tx.setRollbackOnly();
            });
            assertEquals(0,mall.jdbc.queryForObject("SELECT COUNT(*) FROM mall_fulfillment_task",Integer.class));

            // The missing platform store makes activation fail after the mall commits.
            mallTx.executeWithoutResult(tx -> {
                repo.ensureAccount(command,"actor");
                var account = repo.lock(store);
                repo.insert(account,period,1,"actor");
                repo.revise(store,"RIGHT","purchase",100L,1,List.of(),List.of(segment),List.of(period),"actor");
                repo.updateVersion(account,1,"actor");
                assertEquals(0,platform.jdbc.queryForObject("SELECT COUNT(*) FROM mch_store_end_grant",Integer.class));
            });
            assertEquals("PENDING",mall.jdbc.queryForObject("SELECT status FROM mall_fulfillment_task",String.class));
            assertEquals(1,mall.jdbc.queryForObject("SELECT COUNT(*) FROM mch_subscription_period",Integer.class));
            platform.jdbc.update("""
                    INSERT INTO mch_store(tenant_no,store_no,entity_no,business_type_code)
                    VALUES ('T','store','entity','RETAIL')
                    """);
            mall.jdbc.update("UPDATE mall_fulfillment_task SET next_retry_at=0");
            assertEquals(0,activation.retryPendingAll(10));
            var granted = platformTx.execute(tx -> access.lockAndRead(store,"POS","RIGHT","client"));
            assertEquals(List.of(segment),granted.segments());
            assertThrows(AccessDenied.class, () -> platformTx.execute(tx -> access.lockAndRead(store,"POS","RIGHT","wrong")));

            // Replay an activation whose platform commit outlived its mall acknowledgement.
            mall.jdbc.update("UPDATE mall_fulfillment_task SET status='PENDING'");
            assertEquals(0,activation.retryPendingAll(10));
            assertEquals(1,platform.jdbc.queryForObject("SELECT COUNT(*) FROM mch_store_end_grant",Integer.class));
            mallTx.executeWithoutResult(tx -> {
                mall.jdbc.update("""
                        UPDATE mch_subscription_period SET state='FROZEN',effective_end_at=100,revoked_duration_ms=500
                        WHERE tenant_no='T' AND period_no='period'
                        """);
                repo.revise(store,"RIGHT","refund",100L,2,List.of(segment),List.of(),repo.periods(store),"actor");
            });
            var revoked = platformTx.execute(tx -> access.lockAndRead(store,"POS","RIGHT","client"));
            assertTrue(revoked.revoked());
            assertTrue(revoked.segments().isEmpty());
            assertEquals(2,revoked.version());
        }
    }
    @Test void legacyServiceGrantRequiresMatchingPeriodAndNoNewerActivation() {
        try (var mall = new MysqlDatabase(); var platform = new MysqlDatabase()) {
            new ResourceDatabasePopulator(new ClassPathResource("db/mall/subscription/V1__mall_subscription.sql"))
                    .execute(mall.ds);
            platformSchema(platform);
            var id = (ai.neargo.commerce.api.port.CommerceIdGenerator) namespace -> UUID.randomUUID().toString();
            var repo = new JdbcSubscriptionRepository(mall.ds, id, new JdbcEndActivation(mall.ds, platform.ds, id));
            var transaction = new TransactionTemplate(new DataSourceTransactionManager(mall.ds));
            var store = new StoreRef("T", "beauty");
            var period = new Period("service-period", "gift", "GRANT", null, null, null, 100L, 100L, 500L,
                    Map.of("END_SERVICE", "END_SERVICE"), 0, 0, "TWD", "p1", true);
            transaction.executeWithoutResult(tx -> {
                repo.ensureAccount(new StoreSnapshot(store, "entity", "SERVICE", StoreStatus.ACTIVE,
                        CommerceModel.STORE_V1), "actor");
                repo.insert(repo.lock(store), period, 1, "actor");
            });
            platform.jdbc.update("""
                    INSERT INTO mch_store_end_grant(tenant_no,store_no,end_code,entitlement_code,
                        period_no,grant_no,entitlement_version,schedule_revision,segment_seq,start_at,end_at,state)
                    VALUES ('T','beauty','END_SERVICE','END_SERVICE','service-period','legacy',NULL,1,1,100,600,'NORMAL')
                    """);
            var expected = new AccessSegment("service-period", "END_SERVICE", Instant.ofEpochMilli(100),
                    Instant.ofEpochMilli(600));
            var result = transaction.execute(tx -> repo.activatedSegments(store, "END_SERVICE"));
            assertEquals(List.of(expected), result);
            assertTrue(transaction.execute(tx -> repo.activatedSegments(new StoreRef("other", "beauty"), "END_SERVICE")).isEmpty());

            mall.jdbc.update("UPDATE mch_subscription_period SET effective_end_at=599");
            assertTrue(transaction.execute(tx -> repo.activatedSegments(store, "END_SERVICE")).isEmpty());
            mall.jdbc.update("UPDATE mch_subscription_period SET effective_end_at=600");
            platform.jdbc.update("UPDATE mch_store_end_grant SET deleted=1 WHERE grant_no='legacy'");
            assertTrue(transaction.execute(tx -> repo.activatedSegments(store, "END_SERVICE")).isEmpty());
            platform.jdbc.update("UPDATE mch_store_end_grant SET deleted=0 WHERE grant_no='legacy'");
            platform.jdbc.update("""
                    INSERT INTO mch_store_end_grant(tenant_no,store_no,end_code,entitlement_code,
                        period_no,grant_no,entitlement_version,schedule_revision,segment_seq,start_at,end_at,state,deleted)
                    VALUES ('T','beauty','END_SERVICE','END_SERVICE','service-period','replacement',2,2,1,100,600,'REVOKED',1)
                    """);
            assertTrue(transaction.execute(tx -> repo.activatedSegments(store, "END_SERVICE")).isEmpty());
        }
    }

    /** 订阅旧模型写下的授权行（NORMAL / SUPERSEDED、client_id 空、end_code 即权益码）照样能开通端。 */
    @Test void legacySubscriptionGrantRowsOpenTheEnd() {
        try (var platform = new MysqlDatabase()) {
            platformSchema(platform);
            platform.jdbc.update("""
                    INSERT INTO mch_store(tenant_no,store_no,entity_no,business_type_code)
                    VALUES ('T','store','entity','RETAIL')
                    """);
            platform.jdbc.update("""
                    INSERT INTO mch_store_end_grant(tenant_no,store_no,end_code,entitlement_code,
                        period_no,grant_no,entitlement_version,schedule_revision,segment_seq,start_at,end_at,state)
                    VALUES ('T','store','END_BIZ_APP','END_BIZ_APP','p1','g1',NULL,3,1,100,NULL,'NORMAL'),
                           ('T','store','END_BIZ_APP','END_BIZ_APP','p0','g0',NULL,2,1,700,900,'SUPERSEDED')
                    """);
            var store = new StoreRef("T", "store");
            var tx = new TransactionTemplate(new DataSourceTransactionManager(platform.ds));
            var access = new JdbcPlatformEndAccessRepository(platform.ds);

            var state = tx.execute(t -> access.lockAndRead(store, "BIZ_APP", "END_BIZ_APP", "any-client"));
            assertEquals(List.of(new AccessSegment("p1", "END_BIZ_APP", Instant.ofEpochMilli(100), null)),
                    state.segments());
            assertEquals(3, state.version());
            assertFalse(state.revoked());
            // 别的端的权益不受这行影响
            assertTrue(tx.execute(t -> access.lockAndRead(store, "APP_POS", "END_APP_POS", "any-client"))
                    .segments().isEmpty());
            // 旧行的端码对不上权益，仍拒绝
            platform.jdbc.update("UPDATE mch_store_end_grant SET end_code='END_OTHER' WHERE grant_no='g1'");
            assertThrows(AccessDenied.class,
                    () -> tx.execute(t -> access.lockAndRead(store, "BIZ_APP", "END_BIZ_APP", "any-client")));
        }
    }

    /** 功能矩阵读 activatedSegments：旧模型的 NORMAL 行在订阅期仍是 NORMAL 时算授权段；有平台模型行后以平台为准。 */
    @Test void legacySubscriptionGrantRowsFeedTheFeatureSchedule() {
        try (var mall = new MysqlDatabase(); var platform = new MysqlDatabase()) {
            new ResourceDatabasePopulator(new ClassPathResource("db/mall/subscription/V1__mall_subscription.sql"))
                    .execute(mall.ds);
            platformSchema(platform);
            var id = (ai.neargo.commerce.api.port.CommerceIdGenerator) namespace -> UUID.randomUUID().toString();
            var repo = new JdbcSubscriptionRepository(mall.ds, id, new JdbcEndActivation(mall.ds, platform.ds, id));
            var transaction = new TransactionTemplate(new DataSourceTransactionManager(mall.ds));
            var store = new StoreRef("T", "retail");
            var period = new Period("p1", "plan", "GRANT", null, null, null, 100L, 100L, 500L,
                    Map.of("END_BIZ_APP", "END_BIZ_APP"), 0, 0, "TWD", "p1", true);
            transaction.executeWithoutResult(tx -> {
                repo.ensureAccount(new StoreSnapshot(store, "entity", "RETAIL", StoreStatus.ACTIVE,
                        CommerceModel.STORE_V1), "actor");
                repo.insert(repo.lock(store), period, 1, "actor");
            });
            platform.jdbc.update("""
                    INSERT INTO mch_store_end_grant(tenant_no,store_no,end_code,entitlement_code,
                        period_no,grant_no,entitlement_version,schedule_revision,segment_seq,start_at,end_at,state)
                    VALUES ('T','retail','END_BIZ_APP','END_BIZ_APP','p1','g1',NULL,1,1,100,NULL,'NORMAL'),
                           ('T','retail','END_BIZ_APP','END_BIZ_APP','gone','g2',NULL,1,2,50,90,'NORMAL'),
                           ('T','retail','END_BIZ_APP','END_BIZ_APP','p1','g3',NULL,1,3,700,900,'SUPERSEDED')
                    """);
            var legacy = new AccessSegment("p1", "END_BIZ_APP", Instant.ofEpochMilli(100), null);
            assertEquals(List.of(legacy), transaction.execute(tx -> repo.activatedSegments(store, "END_BIZ_APP")));
            assertTrue(transaction.execute(tx -> repo.activatedSegments(store, "END_APP_POS")).isEmpty());

            platform.jdbc.update("""
                    INSERT INTO mch_store_end_grant(tenant_no,store_no,end_code,entitlement_code,client_id,
                        period_no,grant_no,entitlement_version,schedule_revision,segment_seq,start_at,end_at,state)
                    VALUES ('T','retail','BIZ_APP','END_BIZ_APP','client','p2','g4',2,2,1,200,400,'ACTIVE')
                    """);
            assertEquals(List.of(new AccessSegment("p2", "END_BIZ_APP", Instant.ofEpochMilli(200), Instant.ofEpochMilli(400))),
                    transaction.execute(tx -> repo.activatedSegments(store, "END_BIZ_APP")));
        }
    }

    @Test void emptyFirstRevisionFencesOlderGrantWithoutCreatingAccess() {
        try (var platform = new MysqlDatabase()) {
            platformSchema(platform);
            platform.jdbc.update("""
                    INSERT INTO mch_store(tenant_no,store_no,entity_no,business_type_code)
                    VALUES ('T','store','entity','RETAIL')
                    """);
            var store = new StoreRef("T", "store");
            var grants = new JdbcPlatformEndGrantStore(platform.ds, n -> UUID.randomUUID().toString());
            var empty = new Task("cancel", new Change("store","RIGHT","POS","client","cancel",
                    100,2,"actor","REFUND",Set.of(),List.of()));
            var period = new AccessSegment("period","RIGHT",Instant.ofEpochMilli(100),Instant.ofEpochMilli(600));
            var stale = new Task("buy", new Change("store","RIGHT","POS","client","buy",
                    100,1,"actor","PURCHASE",Set.of(),List.of(period)));
            grants.applyAll(store, List.of(empty));
            grants.applyAll(store, List.of(stale));
            grants.applyAll(store, List.of(empty));
            assertEquals(0, platform.jdbc.queryForObject("SELECT COUNT(*) FROM mch_store_end_grant", Integer.class));
            assertEquals(2, JdbcPlatformEndGrantStore.access(platform.jdbc,store,"POS","RIGHT","client").version());
        }
    }

    static void platformSchema(MysqlDatabase platform) {
        var platformDir = Path.of("../../shop-app/src/test/resources/db/n_platform");
        new ResourceDatabasePopulator(
                new FileSystemResource(platformDir.resolve("V1__platform_design.sql")),
                new FileSystemResource(platformDir.resolve("V2__platform_supplement.sql")),
                new FileSystemResource("../../shop-app/src/main/resources/db/n_platform/V3__mall_end_activation.sql"),
                new FileSystemResource("../../shop-app/src/main/resources/db/n_platform/V4__store_end_grant_revision.sql")).execute(platform.ds);
    }
}
