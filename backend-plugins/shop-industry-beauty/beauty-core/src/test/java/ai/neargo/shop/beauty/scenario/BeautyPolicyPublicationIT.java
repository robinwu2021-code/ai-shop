package ai.neargo.shop.beauty.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;

import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.common.AuditMetaObjectHandler;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.spi.idempotency.RequestIdempotencyPort;
import ai.neargo.shop.common.config.PrimaryPersistenceConfiguration;
import com.zaxxer.hikari.HikariDataSource;
import java.lang.reflect.InvocationTargetException;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.ApplicationContext;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/** Uses only a disposable database from the existing runner; no application DB settings are consumed. */
class BeautyPolicyPublicationIT {
    private BeautySchemaMigrationIT fixture;
    private JdbcTemplate sql;
    private final ObjectMapper json = new ObjectMapper();

    private Class<?> required(String name) {
        return assertDoesNotThrow(() -> Class.forName("ai.neargo.shop.beauty." + name));
    }

    @BeforeEach
    void database() throws Exception {
        required("service.StorePolicyService");
        fixture = new BeautySchemaMigrationIT();
        fixture.isolatedDatabase();
        fixture.initialize("migrate");
        new ResourceDatabasePopulator(new ClassPathResource("platform-write-fixture.sql")).execute(fixture.source);
        sql = fixture.sql();
        login("ACTOR");
    }

    private static void login(String actor) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                LoginUser.merchant(actor, "operator"), null, List.of()));
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
        fixture.dropDatabases();
    }

    private ApplicationContextRunner runner() {
        return new ApplicationContextRunner().withUserConfiguration(PrimaryPersistenceConfiguration.class, BeautyModuleHandles.class,
                required("config.BeautyPersistenceConfiguration"), required("config.BeautyWriteGuardConfiguration"),
                required("config.BeautyPolicyConfiguration"))
                .withBean(ObjectMapper.class, () -> json).withBean(AuditMetaObjectHandler.class)
                .withPropertyValues(fixture.dataSourceProperties()).withPropertyValues("shop.beauty.enabled=true");
    }

    private Object publish(ApplicationContext context, String key, long revision, int days) {
        return publish(context, "ACTOR", key, revision, days);
    }

    private Object publish(ApplicationContext context, String actor, String key, long revision, int days) {
        Class<?> requestType = required("dto.PublishStorePolicyVersionReq");
        String input = "{\"expectedRevision\":" + revision + ",\"validFrom\":\"2026-10-20T10:00:00Z\","
                + "\"policy\":{\"bookingAheadDays\":" + days + ",\"cancelRule\":{"
                + "\"freeCancelBeforeMinutes\":60,\"allowCustomerCancel\":true},"
                + "\"allowedModes\":[\"PREPAID_SINGLE\"]}}";
        Object request = json.readValue(input, requestType);
        try {
            return required("service.StorePolicyService").getMethod("publishPolicyVersion", String.class,
                    String.class, String.class, requestType, String.class)
                    .invoke(context.getBean(required("service.StorePolicyService")), "E", "S", actor, request, key);
        } catch (InvocationTargetException ex) {
            if (ex.getCause() instanceof RuntimeException cause) { throw cause; }
            throw new AssertionError(ex.getCause());
        } catch (ReflectiveOperationException ex) { throw new AssertionError(ex); }
    }

    private int count(String table) {
        return sql.queryForObject("SELECT COUNT(*) FROM " + table, Integer.class);
    }

    private void emptyBusiness() {
        for (String table : List.of("ind_store_policy", "ind_config_revision", "sys_idempotent")) {
            assertThat(count(table)).as(table).isZero();
        }
    }

    @Test
    void publicationReusesTransactionConnectionWithSingleConnectionPool() {
        runner().run(context -> {
            HikariDataSource pool = context.getBean(DataSource.class).unwrap(HikariDataSource.class);
            pool.setMaximumPoolSize(1);
            pool.setMinimumIdle(0);
            pool.setConnectionTimeout(500);
            pool.getHikariPoolMXBean().softEvictConnections();
            publish(context, "ONE_CONNECTION", 0, 7);
            assertThat(count("ind_config_revision")).isOne();
        });
    }

    @Test
    void commitsOneImmutableVersionAndAuditAndReplaysOriginalResult() {
        runner().run(context -> {
            assertThat(context).hasNotFailed();
            Object first = publish(context, "K", 0, 7);
            assertThat(json.writeValueAsString(publish(context, "K", 0, 7)))
                    .isEqualTo(json.writeValueAsString(first));
            for (String table : List.of("ind_store_policy", "ind_config_revision")) {
                assertThat(count(table)).as(table).isOne();
            }
            assertThat(sql.queryForObject("SELECT created_by FROM ind_config_revision", String.class))
                    .isEqualTo("ACTOR");
            // 共用表的发布人列与餐饮同义（TDD-美业预约收口行业库 §2.11 M5）
            assertThat(sql.queryForObject("SELECT actor_no FROM ind_config_revision", String.class))
                    .isEqualTo("ACTOR");
            // 修订行即回执（TDD-美业预约收口行业库 Q8）：不再写平台库 sys_idempotent
            assertThat(sql.queryForObject("SELECT COUNT(*) FROM ind_config_revision "
                    + "WHERE request_key_hash IS NOT NULL AND request_hash IS NOT NULL", Integer.class)).isOne();
            assertThat(count("sys_idempotent")).isZero();
        });
    }

    @Test
    void rejectsChangedPayloadAndStaleRevisionWithoutChangingHistory() {
        runner().run(context -> {
            publish(context, "K", 0, 7);
            assertThatThrownBy(() -> publish(context, "K", 0, 8)).isInstanceOf(BizException.class);
            assertThatThrownBy(() -> publish(context, "OTHER", 0, 8)).isInstanceOf(BizException.class);
            publish(context, "NEW", 1, 8);
            assertThat(count("ind_config_revision")).isEqualTo(2);
            assertThat(sql.queryForObject("SELECT booking_ahead_days FROM ind_config_revision "
                    + "WHERE revision_index=1", Integer.class)).isEqualTo(7);
            assertThat(sql.queryForObject("SELECT version FROM ind_store_policy", Long.class)).isEqualTo(2L);
        });
    }

    /** 能力跟着发布一起改；不带 = 不改，明确给空 = 关掉。 */
    @Test
    void capabilitiesChangeOnlyWhenSent() {
        runner().run(context -> {
            var service = context.getBean(ai.neargo.shop.beauty.service.StorePolicyService.class);
            var on = java.util.Set.of("CHECKOUT_BENEFIT", "CUSTOMER_PAY");
            publishWith(service, "A", 0, on);
            assertThat(service.getPolicy("E", "S", "ACTOR",
                    new ai.neargo.shop.beauty.dto.StorePolicyQuery(null, null)).policy().capabilities()).isEqualTo(on);
            publishWith(service, "B", 1, null);
            assertThat(service.getPolicy("E", "S", "ACTOR",
                    new ai.neargo.shop.beauty.dto.StorePolicyQuery(null, null)).policy().capabilities()).isEqualTo(on);
            assertThatThrownBy(() -> publishWith(service, "X", 2, java.util.Set.of("CUSTOMER_PAYS")))
                    .isInstanceOf(BizException.class);
            publishWith(service, "C", 2, java.util.Set.of());
            assertThat(service.getPolicy("E", "S", "ACTOR",
                    new ai.neargo.shop.beauty.dto.StorePolicyQuery(null, null)).policy().capabilities()).isEmpty();
        });
    }

    private static void publishWith(ai.neargo.shop.beauty.service.StorePolicyService service, String key, long revision,
            java.util.Set<String> capabilities) {
        service.publishPolicyVersion("E", "S", "ACTOR",
                new ai.neargo.shop.beauty.dto.PublishStorePolicyVersionReq(revision,
                        java.time.OffsetDateTime.parse("2026-10-20T10:00:00Z"),
                        new ai.neargo.shop.beauty.dto.PublishStorePolicyVersionReq.Policy(7,
                                new ai.neargo.shop.beauty.dto.PublishStorePolicyVersionReq.CancellationRule(60, true),
                                java.util.Set.of("PREPAID_SINGLE"), capabilities)), key);
    }

    /** 门店策略在行业共用表：同店的餐饮行不干扰美业的头与修订（TDD-美业域迁移新库 B-2、§4 风险一）。 */
    @Test
    void sharesIndustryPolicyTablesWithFoodInTheSameStore() {
        sql.update("INSERT INTO ind_store_policy(tenant_no,entity_no,policy_no,store_no,industry_code,timezone,"
                + "cutover_minute,pay_policy,current_policy_version_no,status) "
                + "VALUES('MAIN','E','FNBP','S','FNB','UTC',240,'PREPAY','FNBR','ACTIVE')");
        sql.update("INSERT INTO ind_config_revision(tenant_no,entity_no,policy_version_no,config_kind,policy_no,"
                + "store_no,revision_index,effective_at) VALUES('MAIN','E','FNBR','STATION','FNBP','S',1,"
                + "'2020-01-01 00:00:00')");
        runner().run(context -> {
            publish(context, "K1", 0, 7);
            publish(context, "K2", 1, 9);
            assertThat(sql.queryForList("SELECT CONCAT(industry_code,':',status,':',version) FROM ind_store_policy "
                    + "WHERE store_no='S' ORDER BY industry_code", String.class))
                    .containsExactly("BEAUTY:ACTIVE:2", "FNB:ACTIVE:0");
            assertThat(sql.queryForList("SELECT CONCAT(config_kind,':',store_no,':',revision_index,':',"
                    + "booking_ahead_days) FROM ind_config_revision WHERE config_kind='STORE_POLICY' "
                    + "ORDER BY revision_index", String.class))
                    .containsExactly("STORE_POLICY:S:1:7", "STORE_POLICY:S:2:9");
            Class<?> query = required("dto.StorePolicyQuery");
            Object view = invoke(context, "getPolicy", query, json.readValue("{}", query));
            assertThat(json.writeValueAsString(view)).contains("\"bookingAheadDays\":9");
        });
    }

    private Object invoke(ApplicationContext context, String method, Class<?> type, Object argument) {
        try {
            return required("service.StorePolicyService").getMethod(method, String.class, String.class, String.class,
                    type).invoke(context.getBean(required("service.StorePolicyService")), "E", "S", "ACTOR", argument);
        } catch (InvocationTargetException ex) {
            if (ex.getCause() instanceof RuntimeException cause) { throw cause; }
            throw new AssertionError(ex.getCause());
        } catch (ReflectiveOperationException ex) { throw new AssertionError(ex); }
    }

    @Test
    void failureBeforeOuterCommitRollsBackAllRows() {
        runner().run(context -> {
            // 门店策略在行业库（B-2）：外层是行业句柄的事务
            var tx = new TransactionTemplate(context.getBean(ai.neargo.shop.common.config.ModuleDataSources.INDUSTRY_TX_MANAGER, PlatformTransactionManager.class));
            assertThatThrownBy(() -> tx.execute(status -> {
                publish(context, "K", 0, 7);
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                    @Override
                    public void beforeCommit(boolean readOnly) {
                        // 门店策略在行业库：在行业句柄的同一事务里看得到本次写入
                        JdbcTemplate transactionSql = new JdbcTemplate(context.getBean(
                                ai.neargo.shop.common.config.ModuleDataSources.INDUSTRY_DATA_SOURCE, DataSource.class));
                        assertThat(transactionSql.queryForObject("SELECT COUNT(*) FROM ind_config_revision",
                                Integer.class)).isOne();
                        throw new IllegalStateException("before-outer-commit");
                    }
                });
                return null;
            })).hasMessage("before-outer-commit");
            emptyBusiness();
            // 回滚后同键重试不被残留占位挡住
            publish(context, "K", 0, 7);
            assertThat(count("ind_config_revision")).isOne();
        });
    }

    @Test
    void sameKeyCannotRevealResultToAnotherActor() {
        runner().run(context -> {
            publish(context, "K", 0, 7);
            login("OTHER");
            assertThatThrownBy(() -> publish(context, "OTHER", "K", 0, 7)).isInstanceOf(BizException.class);
            assertThat(count("ind_config_revision")).isOne();
            assertThat(count("sys_idempotent")).isZero();
        });
    }

    @Test
    void strictKeysRejectBypassButRetailLegacyExecutorRemainsCompatible() {
        runner().run(context -> {
            assertThatThrownBy(() -> publish(context, " ", 0, 7)).isInstanceOf(BizException.class);
            emptyBusiness();
            var idem = context.getBean(RequestIdempotencyPort.class);
            assertThat(idem.execute(null, "POST /mp/order", "ACTOR", String.class, () -> "retail-compatible"))
                    .isEqualTo("retail-compatible");
            assertThat(count("sys_idempotent")).isZero();
        });
    }

    @Test
    void concurrentInitialPublicationHasOneWinnerAndNoOrphans() {
        runner().run(context -> {
            CountDownLatch start = new CountDownLatch(1);
            try (var pool = Executors.newFixedThreadPool(2)) {
                var first = pool.submit(() -> race(context, start, "A"));
                var second = pool.submit(() -> race(context, start, "B"));
                start.countDown();
                assertThat(first.get(15, TimeUnit.SECONDS) + second.get(15, TimeUnit.SECONDS)).isEqualTo(1);
            }
            for (String table : List.of("ind_store_policy", "ind_config_revision")) {
                assertThat(count(table)).as(table).isOne();
            }
            assertThat(count("sys_idempotent")).isZero();
        });
    }

    private int race(ApplicationContext context, CountDownLatch start, String key) throws Exception {
        login("ACTOR");
        try {
            if (!start.await(5, TimeUnit.SECONDS)) { throw new IllegalStateException("start timeout"); }
            publish(context, key, 0, 7);
            return 1;
        } catch (BizException conflict) { return 0; }
        finally { SecurityContextHolder.clearContext(); }
    }
}
