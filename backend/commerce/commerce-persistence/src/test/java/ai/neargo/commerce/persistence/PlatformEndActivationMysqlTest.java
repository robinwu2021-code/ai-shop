package ai.neargo.commerce.persistence;

import ai.neargo.commerce.api.access.AccessDenied;
import ai.neargo.commerce.api.common.*;
import ai.neargo.commerce.api.subscription.AccessSegment;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import ai.neargo.commerce.persistence.platform.JdbcPlatformEndGrantStore;
import ai.neargo.commerce.persistence.platform.JdbcPlatformEndGrantStore.Change;
import ai.neargo.commerce.persistence.platform.JdbcPlatformEndGrantStore.Task;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.FileSystemResource;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.transaction.support.TransactionTemplate;
import static org.junit.jupiter.api.Assertions.*;

class PlatformEndActivationMysqlTest {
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

    @Test void emptyFirstRevisionFencesOlderGrantWithoutCreatingAccess() {
        try (var platform = new MysqlDatabase()) {
            platformSchema(platform);
            platform.jdbc.update("""
                    INSERT INTO mch_store(tenant_no,store_no,entity_no,business_type_code)
                    VALUES ('T','store','entity','RETAIL')
                    """);
            var store = new StoreRef("T", "store");
            var grants = new JdbcPlatformEndGrantStore(platform.ds);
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
