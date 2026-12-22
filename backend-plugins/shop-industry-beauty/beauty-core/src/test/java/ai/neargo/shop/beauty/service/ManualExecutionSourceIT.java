package ai.neargo.shop.beauty.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.auth.DelegatedIdentityContext;
import ai.neargo.shop.beauty.booking.BeautyBooking;
import ai.neargo.shop.beauty.config.BeautyBookingConfiguration;
import ai.neargo.shop.beauty.config.BeautyPersistenceConfiguration;
import ai.neargo.shop.beauty.dto.CloseWorkOrderReq;
import ai.neargo.shop.beauty.dto.CompleteServiceStepReq;
import ai.neargo.shop.beauty.dto.ServiceTaskActionReq;
import ai.neargo.shop.beauty.policy.AppointmentAccess;
import ai.neargo.shop.beauty.service.impl.ServiceTaskWorkflowServiceImpl;
import ai.neargo.shop.beauty.service.impl.WorkOrderQuery;
import ai.neargo.shop.auth.BizPerms;
import ai.neargo.shop.spi.user.MerchantOperatorAccessPort;
import ai.neargo.shop.beauty.dto.AppointmentAssignmentVO;
import ai.neargo.shop.beauty.dto.AppointmentPlanItemVO;
import ai.neargo.shop.beauty.dto.WorkOrderRequirementVO;
import ai.neargo.shop.beauty.dto.WorkOrderTaskSnapshotVO;
import ai.neargo.shop.beauty.entity.BtyServiceTask;
import ai.neargo.shop.beauty.entity.BtySourceObservation;
import ai.neargo.shop.beauty.mapper.BeautyMappers;
import ai.neargo.shop.beauty.policy.ReceptionIdentity.VerifiedIdentity;
import ai.neargo.shop.beauty.policy.ServiceExecutionAccess;
import ai.neargo.shop.beauty.policy.ServiceExecutionSchemaVerifier;
import ai.neargo.shop.beauty.scenario.BeautyIndustryDatabaseIT;
import ai.neargo.shop.beauty.service.impl.AppointmentMatching;
import ai.neargo.shop.beauty.service.impl.AppointmentPersistence;
import ai.neargo.shop.beauty.service.impl.CurrentHold;
import ai.neargo.shop.beauty.service.impl.FrozenAppointmentScope;
import ai.neargo.shop.beauty.service.impl.ServiceExecutionFenceCoordinator;
import ai.neargo.shop.beauty.service.impl.ServiceSourceObservation;
import ai.neargo.shop.beauty.service.impl.ServiceSubmissionQuery;
import ai.neargo.shop.beauty.service.impl.ServiceTaskExecutionServiceImpl;
import ai.neargo.shop.beauty.service.impl.WorkOrderCoordinator;
import ai.neargo.shop.common.AuditMetaObjectHandler;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import org.springframework.security.core.context.SecurityContextHolder;
import ai.neargo.shop.common.config.PrimaryPersistenceConfiguration;
import ai.neargo.shop.beauty.scenario.BeautyModuleHandles;
import ai.neargo.shop.idem.IdempotencyScope;
import ai.neargo.shop.spi.personnel.PersonnelOperatorFactsPort;
import ai.neargo.shop.beauty.booking.policy.ResourcePlanContract;
import ai.neargo.shop.spi.security.DelegatedIdentity;
import ai.neargo.shop.spi.trade.CheckoutPort;
import ai.neargo.shop.spi.trade.ManualServiceAdmissionPort;
import ai.neargo.shop.spi.trade.ManualServiceAdmissionPort.CustomerParty;
import ai.neargo.shop.spi.trade.ManualServiceAdmissionPort.ManualSourceFacts;
import ai.neargo.shop.spi.trade.ServiceExecutionPort;
import ai.neargo.shop.spi.trade.ServiceExecutionPort.ExecutionScope;
import ai.neargo.shop.spi.trade.ServiceExecutionSourcePort.FreezeStart;
import ai.neargo.shop.spi.trade.ServiceExecutionSourcePort.StartIntent;
import ai.neargo.shop.spi.trade.ServiceExecutionSourcePort.StartIntentLookup;
import com.mysql.cj.jdbc.MysqlDataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.ApplicationContext;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.core.io.FileSystemResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.ObjectMapper;
import javax.sql.DataSource;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Collections;
import java.util.ArrayList;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

/**
 * 服务执行（开始冻结、观察、围栏）用真 Mapper、真协调器与真 MySQL 行业库；预约、修订与资源占用是行业库里的
 * 真实行（TDD-美业预约收口行业库 B3：bty_appointment* 与 rsv_booking）。
 * 人员账号关联由受控夹具 {@link SqlOperatorFacts} 按本库几张最小授权表回答（平台 shop-merchant 不在本模块测试类路径上）。
 * 美业本地原件是持久化的夹具，不代表 Core、库存或资源侧已成功。
 */
public class ManualExecutionSourceIT {
    private static final Instant AT = Instant.parse("2026-10-26T12:00:00.123Z");
    private static final Clock CLOCK = Clock.fixed(AT, ZoneOffset.UTC);
    private static final LocalDateTime T0 = LocalDateTime.ofInstant(AT, ZoneOffset.UTC);
    private static final String HASH = "a".repeat(64);
    private static final ExecutionScope SCOPE = new ExecutionScope("MAIN", "E", "S");
    private final ObjectMapper json = new ObjectMapper();
    private MysqlDataSource source;
    /** 本用例建的一次性库与建库用的管理连接，用完即删（原来不删，本机曾积满磁盘）。 */
    private String database;
    private MysqlDataSource admin;
    private JdbcTemplate sql;
    private String bookingPlan;
    private String executionSnapshot;

    @BeforeEach
    public void database() throws Exception {
        String adminUrl = System.getProperty("beauty.test.admin-url");
        assertNotNull(adminUrl, "beauty.test.admin-url is required for the disposable native database");
        assertThat(adminUrl).startsWith("jdbc:mysql://127.0.0.1:");
        admin = new MysqlDataSource();
        admin.setUrl(adminUrl); admin.setUser("root"); admin.setPassword(password());
        database = "execution_" + UUID.randomUUID().toString().replace("-", "");
        try (var connection = admin.getConnection(); var statement = connection.createStatement()) {
            statement.execute("CREATE DATABASE `" + database + "` CHARACTER SET utf8mb4 COLLATE utf8mb4_bin");
        }
        source = new MysqlDataSource();
        source.setUrl(adminUrl.replace("/mysql?", "/" + database + "?"));
        source.setUser("root"); source.setPassword(password());
        // 美业私有迁移已退役（TDD-美业域迁移新库第 15 项）：本用例所有句柄同库；预约、资源占用与服务执行都在行业库
        // （TDD-美业预约收口行业库 B3）
        try (var connection = source.getConnection(); var statement = connection.createStatement()) {
            for (String script : java.util.List.of(
                    "db/n_industry/V1__industry_design.sql", "db/n_industry/V2__beauty_supplement.sql"))
                for (String ddl : BeautyIndustryDatabaseIT.statements(script))
                    statement.execute(ddl);
        }
        assertThat(new ServiceExecutionSchemaVerifier(source).installation())
                .isEqualTo(ServiceExecutionSchemaVerifier.Installation.INSTALLED);
        sql = new JdbcTemplate(source);
        // 服务定义两张（商品域，TDD §2.8 P5）
        ai.neargo.shop.beauty.scenario.TestServiceDefinitionPort.tradeTables(sql);
        authFixture();
        localSourceFixture();
    }

    /** 服务定义摘要：与 ServiceDefinitions 同一个公式（SKU、时长、要求）。 */
    private String definitionHash() {
        return IdempotencyScope.requestHash("SKU",
                json.writeValueAsString(new ai.neargo.shop.beauty.dto.PublishServiceDefinitionVersionReq.Duration(20, 0,
                        0)),
                json.writeValueAsString(List.of(new ai.neargo.shop.beauty.dto.PublishServiceDefinitionVersionReq
                        .Requirement("MAIN", "STAFF", "G", 1, 0, 0, 20, "ANY_QUALIFIED"))));
    }

    private static String password() { return System.getenv().getOrDefault("BEAUTY_NATIVE_MYSQL_PASSWORD", ""); }
    private ApplicationContextRunner runner() {
        return new ApplicationContextRunner().withUserConfiguration(PrimaryPersistenceConfiguration.class, BeautyModuleHandles.class,
                BeautyPersistenceConfiguration.class, BeautyBookingConfiguration.class)
                .withBean(PersonnelOperatorFactsPort.class, () -> new SqlOperatorFacts(sql))
                .withBean(AuditMetaObjectHandler.class).withBean(ObjectMapper.class, () -> json)
                .withBean(ai.neargo.shop.spi.product.ServiceDefinitionPort.class,
                        () -> new ai.neargo.shop.beauty.scenario.TestServiceDefinitionPort(sql))
                .withBean(Clock.class, () -> CLOCK)
                .withPropertyValues("shop.beauty.enabled=true", "spring.datasource.url=" + source.getUrl(),
                        "spring.datasource.username=root", "spring.datasource.password=" + password());
    }

    private record Harness(ServiceTaskExecutionServiceImpl service, ServiceSourceObservation observations,
            ServiceExecutionFenceCoordinator coordinator, AppointmentPersistence db) {}

    private Harness harness(ApplicationContext c) {
        var db = new AppointmentPersistence(c.getBean(BeautyMappers.AppointmentMapper.class),
                c.getBean(BeautyMappers.AppointmentArrangementMapper.class),
                c.getBean(BeautyMappers.AppointmentItemMapper.class), c.getBean(BeautyBooking.class),
                json, c.getBean(PlatformTransactionManager.class));
        var observations = c.getBean(BeautyMappers.SourceObservationMapper.class);
        var guards = c.getBean(BeautyMappers.SourceAllocationGuardMapper.class);
        var orders = c.getBean(BeautyMappers.WorkOrderMapper.class);
        var tasks = c.getBean(BeautyMappers.ServiceTaskMapper.class);
        var starts = c.getBean(BeautyMappers.ServiceSubmissionMapper.class);
        var bindings = c.getBean(BeautyMappers.TradeBindingMapper.class);
        var fences = c.getBean(BeautyMappers.ServiceExecutionFenceMapper.class);
        var actualSchema = new ServiceExecutionSchemaVerifier(c.getBean("dataSource", DataSource.class));
        var coordinator = new ServiceExecutionFenceCoordinator(actualSchema, fences, observations, guards, orders,
                tasks, starts, bindings, json, CLOCK);
        var query = new ServiceSubmissionQuery(db, orders, c.getBean(BeautyMappers.WorkOrderMapper.class), tasks,
                c.getBean(BeautyMappers.ReceptionOperationMapper.class), starts,
                new ai.neargo.shop.beauty.service.impl.ServiceDefinitions(
                        c.getBeanProvider(ai.neargo.shop.spi.product.ServiceDefinitionPort.class), json));
        var service = new ServiceTaskExecutionServiceImpl(db, query,
                new ServiceExecutionAccess(c.getBeanProvider(PersonnelOperatorFactsPort.class), CLOCK), actualSchema,
                observations, guards, orders, tasks, bindings, fences, starts,
                c.getBean(BeautyMappers.GuestClaimReceiptMapper.class), c.getBeanProvider(ServiceExecutionPort.class), CLOCK);
        var observer = new ServiceSourceObservation(observations, c.getBeanProvider(CheckoutPort.class),
                c.getBeanProvider(ManualServiceAdmissionPort.class), c.getBean(PlatformTransactionManager.class),
                json, CLOCK, coordinator);
        return new Harness(service, observer, coordinator, db);
    }

    private <T> T human(String actor, String kind, Supplier<T> body) {
        return DelegatedIdentityContext.call(new DelegatedIdentity("MAIN", "MERCHANT", kind, actor), body);
    }
    private FreezeStart start(String key) { return new FreezeStart(SCOPE, "WO", "TASK", 0, 1, 1, key); }
    private StartIntent freeze(Harness h) { return human("100", "MCH", () -> h.service().freeze(start("START"))); }
    private int count(String table) { return sql.queryForObject("SELECT COUNT(*) FROM " + table, Integer.class); }

    @Test
    void backgroundRecoveryQueriesOnlyOriginalAndRetainsUnknownWithoutSavedEmployee() {
        var queries = new AtomicInteger();
        var before = SecurityContextHolder.getContext().getAuthentication();
        var owner = (ServiceExecutionPort) Proxy.newProxyInstance(ServiceExecutionPort.class.getClassLoader(),
                new Class<?>[] {ServiceExecutionPort.class}, (proxy, method, args) -> {
                    assertThat(method.getName()).isEqualTo("queryOriginal");
                    assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
                    assertThat(SecurityContextHolder.getContext()
                            .getAuthentication()).isSameAs(before);
                    queries.incrementAndGet();
                    throw BizException.of(ErrorCode.NOT_FOUND);
                });
        runner().withBean(ServiceExecutionPort.class, () -> owner).run(c -> {
            var h = harness(c);
            var original = freeze(h);
            assertThat(h.service().recoverPending(100)).isOne();
            assertThat(queries).hasValue(1);
            assertThat(h.service().recoverPending(100)).isZero();
            assertThat(queries).hasValue(1);
            var retained = h.service().inspectOriginal(new StartIntentLookup(original.binding()));
            assertThat(retained.binding()).isEqualTo(original.binding());
            assertThat(count("bty_service_execution_fence")).isOne();
            assertThat(sql.queryForObject("SELECT status FROM bty_service_task WHERE task_no='TASK'", String.class))
                    .isEqualTo("PENDING");
            assertThat(sql.queryForObject("SELECT observed_grant_no FROM bty_service_execution_fence", String.class))
                    .isNull();
        });
    }

    @Test
    void freezeCommitsBeforeCoreIo() {
        var calls = new AtomicInteger();
        var failure = (ServiceExecutionPort) Proxy.newProxyInstance(ServiceExecutionPort.class.getClassLoader(),
                new Class<?>[] {ServiceExecutionPort.class}, (proxy, method, args) -> {
                    assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
                    assertThat(count("bty_service_execution_fence")).isOne();
                    assertThat(sql.queryForObject("SELECT COUNT(*) FROM bty_service_submission WHERE action='START'",
                            Integer.class)).isOne();
                    calls.incrementAndGet();
                    throw new UncheckedIOException(new IOException("explicit lost owner response fixture"));
                });
        runner().withBean(ServiceExecutionPort.class, () -> failure).run(c -> {
            assertThat(c).hasNotFailed(); var h = harness(c);
            var result = human("100", "MCH", () -> h.service().prepareTask(start("START")));
            assertThat(result.grant()).isNull();
            assertThat(result.pendingReason()).isEqualTo("RESOURCE_EXECUTION_UNAVAILABLE");
            assertThat(calls).hasValue(1);
            assertThat(sql.queryForObject("SELECT intent_state FROM bty_service_execution_fence", String.class))
                    .isEqualTo("FROZEN");
            assertThat(sql.queryForObject("SELECT started_at FROM bty_service_task", LocalDateTime.class)).isNull();
        });
    }

    @Test
    void selfNeedsNoOrderView() {
        runner().run(c -> {
            var h = harness(c); var intent = freeze(h);
            assertThat(intent.personnel().personnelNo()).isEqualTo("P");
            assertThat(intent.personnel().assignmentNo()).isEqualTo("AS");
            assertThat(sql.queryForObject("SELECT GROUP_CONCAT(perm_code) FROM mch_role_point"
                            + " WHERE entity_no='E' AND role_code='TECH'", String.class))
                    .doesNotContain("order:view");
            assertThat(intent.binding().unitOrdinal()).isOne();
        });
    }

    @Test
    void integerOneLegacyBindingAdoptsOnce() {
        sql.update("UPDATE bty_service_task SET qty=1.000000");
        runner().run(c -> {
            var h = harness(c); var first = freeze(h); var second = freeze(h);
            assertThat(second.binding()).isEqualTo(first.binding());
            assertThat(count("bty_service_execution_fence")).isOne();
            assertThat(first.continuity().state()).isEqualTo("READY_UNCHANGED");
        });
    }

    @Test
    void legacyDecimalAndAggregatedTasksRemainClosed() {
        runner().run(c -> {
            var h = harness(c);
            for (String quantity : List.of("0.5", "1.5", "2")) {
                sql.update("UPDATE bty_service_task SET qty=?", new BigDecimal(quantity));
                assertThatThrownBy(() -> freeze(h)).isInstanceOf(BizException.class);
                assertThat(count("bty_service_execution_fence")).isZero();
            }
        });
    }

    @Test
    void wrongGroupOrSourceLineNeverFreezes() {
        sql.update("UPDATE bty_trade_binding SET source_line_ref='FOREIGN'");
        runner().run(c -> {
            assertThatThrownBy(() -> freeze(harness(c))).isInstanceOf(BizException.class);
            assertThat(count("bty_service_execution_fence")).isZero();
        });
    }

    @Test
    void foreignHoldAndAmbiguousGroupRejectBeforeFence() {
        // 人员安排在修订快照里（TDD §2.6 第 7 项）：改的是这一版修订的占用编号，核对照样在冻结前拒绝
        sql.update("UPDATE bty_appointment_revision SET hold_no='FOREIGN'");
        runner().run(c -> {
            assertThatThrownBy(() -> freeze(harness(c))).isInstanceOf(BizException.class);
            assertThat(count("bty_service_execution_fence")).isZero();
        });
    }

    @Test
    void frozenPlanRetainsBookingHashAndResourceOrdinal() {
        runner().run(c -> {
            var intent = freeze(harness(c));
            var plan = json.readValue(intent.frozenPlan(), ServiceTaskExecutionServiceImpl.ExecutionPlan.class);
            assertThat(plan.bookingPlan()).isEqualTo(bookingPlan);
            assertThat(plan.bookingPlanHash()).isEqualTo(ResourcePlanContract.hash(bookingPlan));
            var persistedSnapshot = sql.queryForObject("SELECT execution_snapshot FROM bty_service_task", String.class);
            assertThat(plan.taskSnapshotHash()).isEqualTo(IdempotencyScope.requestHash(persistedSnapshot));
            assertThat(ResourcePlanContract.decode(plan.taskPlan()).demands().getFirst().sourceLineRef())
                    .isEqualTo("ITEM:REQ:0");
            assertThat(intent.binding().unitOrdinal()).isOne();
        });
    }

    @Test
    void freezesAgainstCurrentLocalHoldConfirmedOrInUse() {
        // 占用在本库 rsv_booking（TDD-美业预约收口行业库 §2.2）：同单别的任务已开始（IN_USE）时照样可冻结
        sql.update("UPDATE rsv_booking SET status='IN_USE' WHERE hold_no='HOLD'");
        runner().run(c -> {
            var intent = freeze(harness(c));
            var plan = json.readValue(intent.frozenPlan(), ServiceTaskExecutionServiceImpl.ExecutionPlan.class);
            assertThat(plan.holdEvidence().hold().holdNo()).isEqualTo("HOLD");
            assertThat(plan.arrangementRevision()).isEqualTo(1L);
            assertThat(count("bty_service_execution_fence")).isOne();
        });
    }

    @Test
    void holdNoLongerCurrentRefusesStartBeforeFence() {
        runner().run(c -> {
            var h = harness(c);
            for (String change : List.of("status='RELEASED',termination_reason='RESCHEDULED'", "is_current=0",
                    "status='HELD'", "status='FINISHED'", "hold_no='GONE'")) {
                sql.update("UPDATE rsv_booking SET " + change);
                assertThatThrownBy(() -> freeze(h)).as(change).isInstanceOf(BizException.class);
                assertThat(count("bty_service_execution_fence")).isZero();
                sql.update("UPDATE rsv_booking SET hold_no='HOLD',status='CONFIRMED',is_current=1,"
                        + "termination_reason=NULL");
            }
            assertThat(freeze(h).binding().unitOrdinal()).isOne();
        });
    }

    @Test
    void revisionNoLongerMatchingFrozenHoldRefusesStart() {
        runner().run(c -> {
            var h = harness(c);
            // 修订快照字节变了（语义不变），摘要与开单时冻结的不符
            sql.update("UPDATE bty_appointment_revision SET snapshot=CONCAT(snapshot,' ') WHERE preview_no='PREVIEW'");
            assertThatThrownBy(() -> freeze(h)).isInstanceOf(BizException.class);
            sql.update("UPDATE bty_appointment_revision SET snapshot=TRIM(TRAILING ' ' FROM snapshot)");
            // 预约单已改约到新一版：当前修订号与冻结的不符
            sql.update("UPDATE bty_appointment SET current_revision=2 WHERE appointment_no='APPOINTMENT'");
            assertThatThrownBy(() -> freeze(h)).isInstanceOf(BizException.class);
            sql.update("UPDATE bty_appointment SET current_revision=1,hold_no='HOLD2' WHERE appointment_no='APPOINTMENT'");
            assertThatThrownBy(() -> freeze(h)).isInstanceOf(BizException.class);
            sql.update("UPDATE bty_appointment SET hold_no='HOLD',status='CONFIRMED' WHERE appointment_no='APPOINTMENT'");
            assertThatThrownBy(() -> freeze(h)).isInstanceOf(BizException.class);
            assertThat(count("bty_service_execution_fence")).isZero();
            sql.update("UPDATE bty_appointment SET status='ARRIVED' WHERE appointment_no='APPOINTMENT'");
            assertThat(freeze(h).binding().unitOrdinal()).isOne();
        });
    }

    @Test
    void revokedPermissionOrLinkCannotCreateNewStart() {
        runner().run(c -> {
            var h = harness(c);
            removeSelfPermission();
            assertThatThrownBy(() -> freeze(h)).isInstanceOf(BizException.class);
            grantSelfPermission();
            sql.update("UPDATE mch_personnel SET mch_account_no=NULL WHERE personnel_no='P'");
            assertThatThrownBy(() -> freeze(h)).isInstanceOf(BizException.class);
            assertThat(count("bty_service_execution_fence")).isZero();
        });
    }

    @Test
    void ownerWithoutPersonCannotActAsTechnician() {
        runner().run(c -> {
            var h = harness(c);
            assertThatThrownBy(() -> human("OWNER", "MCH", () -> h.service().freeze(start("OWNER"))))
                    .isInstanceOf(BizException.class);
            assertThat(count("bty_service_execution_fence")).isZero();
        });
    }

    @Test
    void equalActorNumbersKeepSeparateNamespaceAndForeignStoreClosed() {
        runner().run(c -> {
            var h = harness(c);
            assertThatThrownBy(() -> human("100", "USR", () -> h.service().freeze(start("USR"))))
                    .isInstanceOf(BizException.class);
            var foreign = new FreezeStart(new ExecutionScope("MAIN", "E", "OTHER"), "WO", "TASK", 0, 1, 1, "F");
            assertThatThrownBy(() -> human("100", "MCH", () -> h.service().freeze(foreign)))
                    .isInstanceOf(BizException.class);
            assertThat(count("bty_service_execution_fence")).isZero();
        });
    }

    @Test
    void changedKeyCannotReplacePermanentTaskOrRecycleTerminalOriginal() {
        runner().run(c -> {
            var h = harness(c); var first = freeze(h);
            assertThatThrownBy(() -> human("100", "MCH", () -> h.service().freeze(start("CHANGED"))))
                    .isInstanceOf(BizException.class);
            sql.update("UPDATE bty_service_execution_fence SET intent_state='REJECTED'");
            assertThat(freeze(h).binding()).isEqualTo(first.binding());
            assertThat(count("bty_service_execution_fence")).isOne();
            assertThatThrownBy(() -> sql.update("DELETE FROM bty_service_execution_fence"))
                    .isInstanceOf(RuntimeException.class);
        });
    }

    @Test
    void unitFenceSurvivesCancellationAndRecreation() {
        runner().run(c -> {
            var h = harness(c); var first = freeze(h);
            sql.update("UPDATE bty_service_task SET status='VOIDED',voided_qty=1");
            assertThat(h.service().inspectOriginal(new StartIntentLookup(first.binding())).binding())
                    .isEqualTo(first.binding());
            assertThatThrownBy(() -> sql.update("UPDATE bty_service_execution_fence SET task_no='RECREATED'"))
                    .isInstanceOf(RuntimeException.class);
            assertThat(count("bty_service_execution_fence")).isOne();
        });
    }

    @Test
    void providerAbsenceRetainsOriginalWithoutInventingGrant() {
        runner().run(c -> {
            var h = harness(c);
            var result = human("100", "MCH", () -> h.service().prepareTask(start("START")));
            assertThat(result.grant()).isNull();
            assertThat(result.pendingReason()).isEqualTo("RESOURCE_EXECUTION_UNAVAILABLE");
            assertThat(sql.queryForObject("SELECT observed_grant_no FROM bty_service_execution_fence", String.class))
                    .isNull();
        });
    }

    @Test
    void currentAuthorizationIsRepeatedAfterSlowPreflight() {
        var observations = new AtomicInteger();
        runner().withInitializer(application -> application.getBeanFactory().addBeanPostProcessor(
                new BeanPostProcessor() {
                    @Override public Object postProcessAfterInitialization(Object bean, String name) {
                        if (!(bean instanceof PersonnelOperatorFactsPort delegate)) return bean;
                        return (PersonnelOperatorFactsPort) query -> {
                            var result = delegate.current(query);
                            if (observations.incrementAndGet() == 1) removeSelfPermission();
                            return result;
                        };
                    }
                })).run(c -> {
                    assertThatThrownBy(() -> freeze(harness(c))).isInstanceOf(BizException.class);
                    assertThat(count("bty_service_execution_fence")).isZero();
                });
    }

    @Test
    void staleExecutionEpochCannotApplyOldObservation() {
        runner().run(c -> {
            var h = harness(c); var intent = freeze(h);
            var mapper = c.getBean(BeautyMappers.ServiceExecutionFenceMapper.class);
            h.db().tx(() -> {
                var row = mapper.lockOriginal("E", "S", intent.binding().executionNo());
                long oldVersion = row.getVersion(), oldEpoch = row.getObservationEpoch();
                assertThat(mapper.claimExecutionObservation(row, T0.plusSeconds(30), T0, "READ")).isOne();
                row.setUpdatedAt(T0); row.setUpdatedBy("READ"); row.setNextRetryAt(T0.plusSeconds(30));
                assertThat(mapper.applyExecutionObservation(row, oldVersion, row.getSourceFenceRevision(), oldEpoch))
                        .isZero();
                return null;
            });
            assertThat(sql.queryForObject("SELECT observed_grant_no FROM bty_service_execution_fence", String.class))
                    .isNull();
        });
    }

    @Test
    void installedDamageBlocksLocalGuardsEvenWithProviderAbsent() {
        runner().run(c -> {
            var h = harness(c); freeze(h);
            sql.execute("DROP TRIGGER trg_bsef_no_delete");
            assertThatThrownBy(() -> h.db().tx(() -> {
                h.coordinator().beforeScopeMutationLocked("E", "S", "WO"); return null;
            })).isInstanceOf(BizException.class);
            assertThat(count("bty_service_execution_fence")).isOne();
        });
    }

    @Test
    void originalInspectionNeedsNoStoredHumanReplay() {
        runner().run(c -> {
            var h = harness(c); var original = freeze(h);
            removeSelfPermission();
            var inspected = h.service().inspectOriginal(new StartIntentLookup(original.binding()));
            assertThat(inspected.binding()).isEqualTo(original.binding());
            assertThatThrownBy(() -> human("100", "MCH", () -> h.service().inspect(new StartIntentLookup(original.binding()))))
                    .isInstanceOf(BizException.class);
        });
    }

    @Test
    void twoTasksSerializeLowestUnusedOrdinalsAcrossCompleteHistory() {
        secondTaskFixture();
        runner().run(c -> {
            var h = harness(c);
            var entered = new CountDownLatch(1);
            try (var pool = Executors.newFixedThreadPool(2)) {
                var one = pool.submit(() -> {
                    entered.await();
                    return human("100", "MCH", () -> h.service().freeze(start("FIRST")));
                });
                var two = pool.submit(() -> {
                    entered.await();
                    return human("100", "MCH", () -> h.service().freeze(
                            new FreezeStart(SCOPE, "WO", "TASK2", 0, 1, 1, "SECOND")));
                });
                entered.countDown();
                try {
                    var originals = List.of(one.get(8, TimeUnit.SECONDS), two.get(8, TimeUnit.SECONDS));
                    assertThat(originals.stream().map(i -> i.binding().unitOrdinal()).collect(Collectors.toSet()))
                            .isEqualTo(Set.of(1, 2));
                    assertThat(count("bty_service_execution_fence")).isEqualTo(2);
                } catch (Exception failed) { throw new AssertionError(failed); }
            }
        });
    }

    @Test
    void terminalOriginalDoesNotDonateItsOrdinalToAnotherTask() {
        secondTaskFixture();
        runner().run(c -> {
            var h = harness(c); var first = freeze(h);
            sql.update("UPDATE bty_service_execution_fence SET intent_state='REJECTED'");
            var second = human("100", "MCH", () -> h.service().freeze(
                    new FreezeStart(SCOPE, "WO", "TASK2", 0, 1, 1, "SECOND")));
            assertThat(first.binding().unitOrdinal()).isOne();
            assertThat(second.binding().unitOrdinal()).isEqualTo(2);
            assertThat(count("bty_service_execution_fence")).isEqualTo(2);
        });
    }

    @Test
    void unsupportedDirectPlanAndStartedTaskRemainClosed() {
        runner().run(c -> {
            var h = harness(c);
            sql.update("UPDATE bty_service_task SET started_at=?,status='IN_SERVICE'", T0);
            assertThatThrownBy(() -> freeze(h)).isInstanceOf(BizException.class);
            sql.update("UPDATE bty_service_task SET started_at=NULL,status='PENDING'");
            var original = json.readValue(executionSnapshot, WorkOrderCoordinator.TaskExecutionSnapshot.class);
            var direct = new WorkOrderCoordinator.TaskExecutionSnapshot(1, "UNASSIGNED", original.taskSnapshot(),
                    List.of(), null, null);
            sql.update("UPDATE bty_service_task SET execution_snapshot=?", json.writeValueAsString(direct));
            assertThatThrownBy(() -> freeze(h)).isInstanceOf(BizException.class);
            assertThat(count("bty_service_execution_fence")).isZero();
        });
    }

    @Test
    void cancelledOwnerReceiptSuspendsFrozenOriginal() {
        observationScenario("CANCELLED");
    }

    @Test
    void awaitingReceiptOwnerResultSuspendsPreviouslyAdmittedOriginal() {
        observationScenario(ManualServiceAdmissionPort.AWAITING_RECEIPT);
    }

    /** Called by the exact observation test methods; only returned owner facts may create a suspension. */
    public void observationScenario(String scenario) {
        try { database(); }
        catch (Exception failed) { throw new AssertionError(failed); }
        runner().withBean(ManualServiceAdmissionPort.class, () -> sourceOwner(scenario)).run(c -> {
            var h = harness(c); var original = freeze(h);
            var canonical = new ServiceSourceObservation.ManualCanonical("E", "S",
                    new CustomerParty("USER", "BUYER", null, null), "OP", "ORDER", "SOURCE");
            h.observations().invalidateManual(canonical, "READ");
            var pending = h.service().inspectOriginal(new StartIntentLookup(original.binding()));
            assertThat(pending.continuity().state()).isEqualTo("PENDING");
            assertThat(pending.suspension()).isNull();
            if ("CAS_FAIL".equals(scenario)) {
                sql.update("UPDATE bty_service_submission SET status='RECEIVED' WHERE action='START'");
                assertThatThrownBy(() -> h.observations().observeManual(canonical, "READ"))
                        .isInstanceOf(BizException.class);
                assertThat(sql.queryForObject("SELECT intent_state FROM bty_service_execution_fence", String.class))
                        .isEqualTo("FROZEN");
                assertThat(sql.queryForObject("SELECT suspension_proof_hash FROM bty_service_execution_fence", String.class))
                        .isNull();
                assertThat(sql.queryForObject("SELECT manual_revision FROM bty_source_observation", Long.class))
                        .isEqualTo(1L);
                return;
            }
            h.observations().observeManual(canonical, "READ");
            if (ManualServiceAdmissionPort.AWAITING_RECEIPT.equals(scenario)) {
                assertThat(sql.queryForObject(
                                "SELECT manual_admission_state FROM bty_source_observation", String.class))
                        .isEqualTo(BtySourceObservation.ADMISSION_AWAIT_RCPT);
                assertThat(sql.queryForObject("SELECT manual_failure_code FROM bty_source_observation", String.class))
                        .isEqualTo(BtySourceObservation.FAILURE_OWNER_PREFIX
                                + ManualServiceAdmissionPort.AWAITING_RECEIPT);
            }
            var observed = h.service().inspectOriginal(new StartIntentLookup(original.binding()));
            if (List.of("CONTRADICTION", BtySourceObservation.ADMISSION_CANCELLED,
                    ManualServiceAdmissionPort.AWAITING_RECEIPT).contains(scenario)) {
                assertThat(observed.continuity().state()).isEqualTo("SUSPENDED");
                assertThat(observed.suspension()).isNotNull();
                assertThat(sql.queryForObject("SELECT status FROM bty_service_submission WHERE action='START'",
                        String.class)).isEqualTo("SUSPENDED");
                var cause = observed.suspension();
                // A subsequent unchanged completion cannot erase the first genuine contradiction.
                h.observations().observeManual(canonical, "READ");
                assertThat(h.service().inspectOriginal(new StartIntentLookup(original.binding())).suspension())
                        .isEqualTo(cause);
            } else {
                assertThat(observed.suspension()).isNull();
                assertThat(observed.continuity().state()).isEqualTo("UNKNOWN".equals(scenario)
                        ? "PENDING" : "READY_UNCHANGED");
                assertThat(observed.binding()).isEqualTo(original.binding());
                assertThat(sql.queryForObject("SELECT intent_state FROM bty_service_execution_fence", String.class))
                        .isEqualTo("FROZEN");
            }
        });
    }

    /**
     * 开工、暂停、完成步骤、完工、关单（TDD-美业服务执行开工完工 AC1–AC8）：沿用上面的真行业库夹具（已付款、已绑定、
     * 技师 P 被安排的任务），开工前准备走真实的 {@code prepareTask}（许可方返回 PREPARED）。资源引擎的开始与结束
     * 在 BeautyBookingIT 里测；这里换成记录调用的引擎，只看工作流在什么时候调它、被拒时是否整笔回滚。
     */
    @org.junit.jupiter.api.Nested
    class TaskWorkflow {
        private final List<String> bookingCalls = new ArrayList<>();
        private String startRejection;

        private ServiceExecutionPort preparedOwner() {
            return (ServiceExecutionPort) Proxy.newProxyInstance(ServiceExecutionPort.class.getClassLoader(),
                    new Class<?>[] {ServiceExecutionPort.class}, (proxy, method, args) -> {
                        assertThat(method.getName()).isEqualTo("prepare");
                        var request = (ServiceExecutionPort.PrepareExecution) args[0];
                        return new ServiceExecutionPort.Grant(request.binding(), "GRANT", 1,
                                ServiceExecutionPort.GrantState.PREPARED, 0,
                                new ServiceExecutionPort.QuantityFacts(1, 1, 0, 0), null);
                    });
        }

        private BeautyBooking recording(BeautyBooking real) {
            return (BeautyBooking) Proxy.newProxyInstance(BeautyBooking.class.getClassLoader(),
                    new Class<?>[] {BeautyBooking.class}, (proxy, method, args) -> {
                        if (!List.of("start", "end", "finish").contains(method.getName())) {
                            try { return method.invoke(real, args); }
                            catch (java.lang.reflect.InvocationTargetException e) { throw e.getCause(); }
                        }
                        assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isTrue();
                        if ("start".equals(method.getName()) && startRejection != null) {
                            return BeautyBooking.Outcome.rejected(startRejection);
                        }
                        bookingCalls.add(method.getName());
                        return new BeautyBooking.Outcome(new BeautyBooking.Hold("HOLD",
                                BeautyBooking.SOURCE_APPOINTMENT, "APPOINTMENT", "IN_USE", 1, true, null, null,
                                null), null);
                    });
        }

        private ServiceTaskWorkflowService workflow(ApplicationContext c) {
            var db = new AppointmentPersistence(c.getBean(BeautyMappers.AppointmentMapper.class),
                    c.getBean(BeautyMappers.AppointmentArrangementMapper.class),
                    c.getBean(BeautyMappers.AppointmentItemMapper.class), recording(c.getBean(BeautyBooking.class)),
                    json, c.getBean(PlatformTransactionManager.class));
            var orders = c.getBean(BeautyMappers.WorkOrderMapper.class);
            var tasks = c.getBean(BeautyMappers.ServiceTaskMapper.class);
            var steps = c.getBean(BeautyMappers.ServiceStepMapper.class);
            var participations = c.getBean(BeautyMappers.ServiceParticipationMapper.class);
            var query = new WorkOrderQuery(db, orders, tasks, steps, participations,
                    c.getBean(BeautyMappers.ServiceSubmissionMapper.class),
                    c.getBean(BeautyMappers.ReceptionOperationMapper.class),
                    c.getBean(BeautyMappers.TradeBindingMapper.class),
                    c.getBean(BeautyMappers.SourceObservationMapper.class),
                    c.getBean(BeautyMappers.SourceAllocationGuardMapper.class));
            MerchantOperatorAccessPort manager = q -> "MCH".equals(q.subjectKind()) && "100".equals(q.operatorNo())
                    && BizPerms.BOOKING_MANAGE.equals(q.permission());
            var access = new AppointmentAccess(new org.springframework.beans.factory.support.StaticListableBeanFactory(
                    java.util.Map.of("manager", manager)).getBeanProvider(MerchantOperatorAccessPort.class), null);
            return new ServiceTaskWorkflowServiceImpl(db,
                    new ServiceExecutionAccess(c.getBeanProvider(PersonnelOperatorFactsPort.class), CLOCK), access,
                    orders, tasks, steps, participations, c.getBean(BeautyMappers.ServiceExecutionFenceMapper.class),
                    query, new ai.neargo.shop.beauty.service.impl.TaskTradeAdmission(db, tasks,
                            c.getBean(BeautyMappers.TradeBindingMapper.class),
                            c.getBean(BeautyMappers.ServiceSubmissionMapper.class)),
                    null, CLOCK); // 这里只有旧准入绑定，开工不向零售查（零售门店订单分支见 ServiceTaskStartGateIT）
        }

        private void prepare(Harness h) {
            var prepared = human("100", "MCH", () -> h.service().prepareTask(start("START")));
            assertThat(prepared.pendingReason()).isNull();
        }

        private long taskVersion() {
            return sql.queryForObject("SELECT version FROM bty_service_task WHERE task_no='TASK'", Long.class);
        }

        private String one(String query) { return sql.queryForObject(query, String.class); }

        private <T> T as(String actor, Supplier<T> body) { return human(actor, "MCH", body); }

        private ErrorCode code(Runnable call) {
            try { call.run(); }
            catch (BizException e) { return e.errorCode(); }
            throw new AssertionError("expected BizException");
        }

        @Test
        void unpreparedTaskCannotStart() {
            runner().withBean(ServiceExecutionPort.class, this::preparedOwner).run(c -> {
                var flow = workflow(c);
                var refused = org.junit.jupiter.api.Assertions.assertThrows(BizException.class, () -> as("100",
                        () -> flow.startTask("E", "S", "100", "WO", "TASK", new ServiceTaskActionReq(taskVersion()), "K1")));
                assertThat(refused.errorCode()).isEqualTo(ErrorCode.CONFLICT);
                assertThat(refused.args()).containsExactly("EXECUTION_NOT_PREPARED");
                assertThat(one("SELECT status FROM bty_service_task WHERE task_no='TASK'")).isEqualTo("PENDING");
                assertThat(count("bty_service_step")).isZero();
            });
        }

        @Test
        void startPauseStepCompleteAndClose() {
            runner().withBean(ServiceExecutionPort.class, this::preparedOwner).run(c -> {
                var h = harness(c); prepare(h); var flow = workflow(c);
                // 顾客在预约项目上指定了 P，开工的正是 P：参与段记为指定（提成依据）
                sql.update("UPDATE bty_appointment_item SET requested_personnel_no='P' WHERE appointment_item_no='ITEM'");
                var started = as("100", () -> flow.startTask("E", "S", "100", "WO", "TASK",
                        new ServiceTaskActionReq(taskVersion()), "K-START"));
                assertThat(started.workOrder().status()).isEqualTo("IN_SERVICE");
                assertThat(sql.queryForMap("SELECT tenant_no, store_no, designated FROM ind_assignment"))
                        .containsEntry("tenant_no", "MAIN").containsEntry("store_no", "S")
                        .containsEntry("designated", 1);
                var task = started.tasks().getFirst();
                assertThat(task.status()).isEqualTo("IN_SERVICE");
                assertThat(task.steps()).singleElement().satisfies(s -> {
                    assertThat(s.stepCode()).isEqualTo("SERVICE");
                    assertThat(s.status()).isEqualTo("DOING");
                });
                assertThat(task.participations()).singleElement().satisfies(p -> {
                    assertThat(p.personnelNo()).isEqualTo("P");
                    assertThat(p.endedAt()).isNull();
                });
                assertThat(one("SELECT status FROM bty_appointment")).isEqualTo("IN_SERVICE");
                assertThat(bookingCalls).containsExactly("start");

                as("100", () -> flow.pauseTask("E", "S", "100", "WO", "TASK", new ServiceTaskActionReq(taskVersion()),
                        "K-PAUSE"));
                assertThat(one("SELECT status FROM bty_service_task WHERE task_no='TASK'")).isEqualTo("PAUSED");
                assertThat(bookingCalls).containsExactly("start");
                as("100", () -> flow.startTask("E", "S", "100", "WO", "TASK", new ServiceTaskActionReq(taskVersion()),
                        "K-RESUME"));
                assertThat(one("SELECT status FROM bty_service_task WHERE task_no='TASK'")).isEqualTo("IN_SERVICE");
                assertThat(count("bty_service_step")).isOne();

                var early = org.junit.jupiter.api.Assertions.assertThrows(BizException.class, () -> as("100",
                        () -> flow.completeTask("E", "S", "100", "WO", "TASK", new ServiceTaskActionReq(taskVersion()),
                                "K-EARLY")));
                assertThat(early.args()).containsExactly("STEPS_UNFINISHED");

                String stepNo = one("SELECT step_no FROM bty_service_step");
                as("100", () -> flow.completeStep("E", "S", "100", "WO", "TASK",
                        new CompleteServiceStepReq(stepNo, taskVersion(), java.util.Map.of("minutes", 18)), "K-STEP"));
                assertThat(one("SELECT status FROM bty_service_step")).isEqualTo("DONE");
                assertThat(one("SELECT JSON_EXTRACT(result_snapshot,'$.minutes') FROM bty_service_step")).isEqualTo("18");

                var finished = as("100", () -> flow.completeTask("E", "S", "100", "WO", "TASK",
                        new ServiceTaskActionReq(taskVersion()), "K-DONE"));
                assertThat(finished.workOrder().status()).isEqualTo("FINISHED");
                assertThat(finished.tasks().getFirst().status()).isEqualTo("DONE");
                assertThat(finished.tasks().getFirst().doneQty()).isEqualByComparingTo(BigDecimal.ONE);
                assertThat(finished.tasks().getFirst().participations().getFirst().endedAt()).isNotNull();
                assertThat(sql.queryForObject("SELECT scope_frozen FROM bty_work_order", Integer.class)).isOne();
                assertThat(bookingCalls).containsExactly("start", "end", "finish");

                long orderVersion = finished.workOrder().revision();
                assertThat(code(() -> as("300", () -> flow.closeWorkOrder("E", "S", "300", "WO",
                        new CloseWorkOrderReq(orderVersion), "K-CLOSE")))).isEqualTo(ErrorCode.FORBIDDEN);
                var closed = as("100", () -> flow.closeWorkOrder("E", "S", "100", "WO",
                        new CloseWorkOrderReq(orderVersion), "K-CLOSE"));
                assertThat(closed.workOrder().status()).isEqualTo("CLOSED");
                assertThat(one("SELECT status FROM bty_appointment")).isEqualTo("COMPLETED");
                // 关单回应丢了：同键同参重放回同一结果，不再推进
                var replay = as("100", () -> flow.closeWorkOrder("E", "S", "100", "WO",
                        new CloseWorkOrderReq(orderVersion), "K-CLOSE"));
                assertThat(replay.workOrder().revision()).isEqualTo(closed.workOrder().revision());
            });
        }

        @Test
        void sameKeyReplaysDifferentRequestOrStaleVersionConflicts() {
            runner().withBean(ServiceExecutionPort.class, this::preparedOwner).run(c -> {
                var h = harness(c); prepare(h); var flow = workflow(c);
                long before = taskVersion();
                var first = as("100", () -> flow.startTask("E", "S", "100", "WO", "TASK",
                        new ServiceTaskActionReq(before), "K1"));
                var again = as("100", () -> flow.startTask("E", "S", "100", "WO", "TASK",
                        new ServiceTaskActionReq(before), "K1"));
                assertThat(again.tasks().getFirst().taskRevision()).isEqualTo(first.tasks().getFirst().taskRevision());
                assertThat(bookingCalls).containsExactly("start");
                assertThat(count("bty_service_step")).isOne();
                assertThat(count("ind_assignment")).isOne();
                // 没有顾客指定：轮排
                assertThat(sql.queryForObject("SELECT designated FROM ind_assignment", Integer.class)).isZero();
                assertThat(code(() -> as("100", () -> flow.pauseTask("E", "S", "100", "WO", "TASK",
                        new ServiceTaskActionReq(taskVersion()), "K1")))).isEqualTo(ErrorCode.CONFLICT);
                assertThat(code(() -> as("100", () -> flow.pauseTask("E", "S", "100", "WO", "TASK",
                        new ServiceTaskActionReq(before), "K2")))).isEqualTo(ErrorCode.CONFLICT);
                assertThat(one("SELECT status FROM bty_service_task WHERE task_no='TASK'")).isEqualTo("IN_SERVICE");
            });
        }

        @Test
        void bookingRefusalRollsBackTheWholeStart() {
            runner().withBean(ServiceExecutionPort.class, this::preparedOwner).run(c -> {
                var h = harness(c); prepare(h); var flow = workflow(c);
                startRejection = "ACTUAL_OUTSIDE_BOOKING";
                var refused = org.junit.jupiter.api.Assertions.assertThrows(BizException.class, () -> as("100",
                        () -> flow.startTask("E", "S", "100", "WO", "TASK", new ServiceTaskActionReq(taskVersion()),
                                "K1")));
                assertThat(refused.args()).containsExactly("ACTUAL_OUTSIDE_BOOKING");
                assertThat(one("SELECT status FROM bty_service_task WHERE task_no='TASK'")).isEqualTo("PENDING");
                assertThat(one("SELECT status FROM bty_work_order")).isEqualTo("OPEN");
                assertThat(one("SELECT status FROM bty_appointment")).isEqualTo("ARRIVED");
                assertThat(count("bty_service_step")).isZero();
                assertThat(count("ind_assignment")).isZero();
            });
        }

        @Test
        void unassignedTechnicianCannotStart() {
            runner().withBean(ServiceExecutionPort.class, this::preparedOwner).run(c -> {
                var h = harness(c); prepare(h); var flow = workflow(c);
                assertThat(code(() -> as("300", () -> flow.startTask("E", "S", "300", "WO", "TASK",
                        new ServiceTaskActionReq(taskVersion()), "K1")))).isEqualTo(ErrorCode.FORBIDDEN);
                assertThat(one("SELECT status FROM bty_service_task WHERE task_no='TASK'")).isEqualTo("PENDING");
            });
        }
    }

    /** Two actual observation tickets ensure a late unchanged reply cannot clear a newer durable cause. */
    public void staleCompletionScenario() {
        try { database(); } catch (Exception failed) { throw new AssertionError(failed); }
        var entered = new CountDownLatch(1); var release = new CountDownLatch(1); var calls = new AtomicInteger();
        var owner = (ManualServiceAdmissionPort) Proxy.newProxyInstance(ManualServiceAdmissionPort.class.getClassLoader(),
                new Class<?>[] {ManualServiceAdmissionPort.class}, (proxy, method, args) -> {
                    if (!"source".equals(method.getName())) throw new AssertionError("No source mutation");
                    assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
                    int call = calls.incrementAndGet();
                    if (call == 1) {
                        entered.countDown();
                        assertThat(release.await(5, TimeUnit.SECONDS)).isTrue();
                    }
                    return facts(call == 1 ? 1 : 2, call == 1 ? "SKU" : "CHANGED", call == 1 ? HASH : "b".repeat(64));
                });
        runner().withBean(ManualServiceAdmissionPort.class, () -> owner).run(c -> {
            var h = harness(c); var original = freeze(h);
            var canonical = new ServiceSourceObservation.ManualCanonical("E", "S",
                    new CustomerParty("USER", "BUYER", null, null), "OP", "ORDER", "SOURCE");
            try (var pool = Executors.newSingleThreadExecutor()) {
                var old = pool.submit(() -> h.observations().observeManual(canonical, "OLD_READ"));
                try {
                    assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();
                    h.observations().observeManual(canonical, "NEW_READ");
                    var cause = h.service().inspectOriginal(new StartIntentLookup(original.binding())).suspension();
                    assertThat(cause).isNotNull();
                    release.countDown(); old.get(5, TimeUnit.SECONDS);
                    assertThat(h.service().inspectOriginal(new StartIntentLookup(original.binding())).suspension())
                            .isEqualTo(cause);
                } catch (Exception failed) { throw new AssertionError(failed); }
                finally { release.countDown(); }
            }
        });
    }

    private ManualSourceFacts facts(long revision, String sku, String hash) {
        return new ManualSourceFacts(new CheckoutPort.OperationRef("BEAUTY", "OP"), "ORDER", "SOURCE",
                new CustomerParty("USER", "BUYER", null, null), "E", "S", "MANUAL_OFFLINE", revision, hash,
                1, 1, "ADMITTED", List.of(new ManualServiceAdmissionPort.ManualSourceLine("LINE", "CLIENT", "G",
                        sku, 1, 1, "COUNT")), AT, null, null, null, "CONSUMER_SESSION");
    }

    private ManualServiceAdmissionPort sourceOwner(String scenario) {
        var calls = new AtomicInteger();
        return (ManualServiceAdmissionPort) Proxy.newProxyInstance(ManualServiceAdmissionPort.class.getClassLoader(),
                new Class<?>[] {ManualServiceAdmissionPort.class}, (proxy, method, args) -> {
                    assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
                    if (!"source".equals(method.getName())) throw new AssertionError("No source-owner mutation");
                    int call = calls.incrementAndGet();
                    boolean unknown = "UNKNOWN".equals(scenario);
                    boolean withdrawn = call == 1
                            && List.of(BtySourceObservation.ADMISSION_CANCELLED,
                                    ManualServiceAdmissionPort.AWAITING_RECEIPT)
                                    .contains(scenario);
                    boolean changed = List.of("CONTRADICTION", "CAS_FAIL").contains(scenario) && call == 1;
                    return new ManualSourceFacts(new CheckoutPort.OperationRef("BEAUTY", "OP"), "ORDER", "SOURCE",
                            new CustomerParty("USER", "BUYER", null, null), "E", "S", "MANUAL_OFFLINE",
                            unknown ? 0 : changed ? 2 : 1, unknown ? null : changed ? "b".repeat(64) : HASH,
                            1, 1, unknown ? "UNKNOWN" : withdrawn ? scenario : "ADMITTED",
                            unknown || withdrawn ? List.of() : List.of(
                                    new ManualServiceAdmissionPort.ManualSourceLine("LINE", "CLIENT", "G",
                                            changed ? "OTHER_SKU" : "SKU", 1, 1, "COUNT")), AT,
                            null, null, null, "CONSUMER_SESSION");
                });
    }

    private void authFixture() throws Exception {
        // 最小授权结构（受控夹具）：角色权限点、门店授权、人员与门店任职；SqlOperatorFacts 按它们回答
        sql.execute("CREATE TABLE mch_role_point(tenant_no VARCHAR(32),entity_no VARCHAR(32),role_code VARCHAR(32),"
                + "perm_code VARCHAR(64))");
        sql.execute("CREATE TABLE mch_grant(tenant_no VARCHAR(32),actor_no VARCHAR(64),resource_type VARCHAR(16),"
                + "resource_no VARCHAR(32),role_code VARCHAR(32),status VARCHAR(16))");
        sql.execute("CREATE TABLE mch_personnel(id BIGINT AUTO_INCREMENT PRIMARY KEY,tenant_no VARCHAR(32),"
                + "entity_no VARCHAR(32),personnel_no VARCHAR(32),name VARCHAR(64),status VARCHAR(16),"
                + "mch_account_no VARCHAR(32),created_at DATETIME(3),updated_at DATETIME(3),version BIGINT,deleted INT)");
        sql.execute("CREATE TABLE mch_personnel_store(id BIGINT AUTO_INCREMENT PRIMARY KEY,tenant_no VARCHAR(32),"
                + "entity_no VARCHAR(32),assignment_no VARCHAR(32),personnel_no VARCHAR(32),store_no VARCHAR(32),"
                + "valid_from DATETIME(3),valid_to DATETIME(3),status VARCHAR(16),public_visible INT,sort_order INT,"
                + "created_at DATETIME(3),updated_at DATETIME(3),version BIGINT,deleted INT)");
        sql.execute("INSERT INTO mch_grant VALUES ('MAIN','MCH:100','STORE','S','TECH','ACTIVE'),"
                + "('MAIN','MCH:300','STORE','S','TECH','ACTIVE'),('MAIN','MCH:OWNER','STORE','S','TECH','ACTIVE')");
        grantSelfPermission();
        seed("mch_personnel", "personnel_no", "P", "name", "Technician", "status", "ACTIVE", "mch_account_no", "100");
        seed("mch_personnel", "personnel_no", "Q", "name", "Other", "status", "ACTIVE", "mch_account_no", "300");
        seed("mch_personnel_store", "assignment_no", "AS", "personnel_no", "P", "store_no", "S",
                "valid_from", T0.minusDays(1), "valid_to", T0.plusDays(1), "status", "ACTIVE", "public_visible", 0,
                "sort_order", 0);
        seed("mch_personnel_store", "assignment_no", "OTHER_AS", "personnel_no", "Q", "store_no", "S",
                "valid_from", T0.minusDays(1), "valid_to", T0.plusDays(1), "status", "ACTIVE", "public_visible", 0,
                "sort_order", 0);
    }

    /**
     * 受控的人员账号关联：商家员工在该店有授权角色且角色含所查权限点才可观察，否则 FORBIDDEN；账号未关联人员或
     * 在该店没有有效任职为 UNLINKED。每次调用都现读，权限撤销与解绑立即生效。
     */
    static final class SqlOperatorFacts implements PersonnelOperatorFactsPort {
        private final JdbcTemplate sql;

        SqlOperatorFacts(JdbcTemplate sql) { this.sql = sql; }

        @Override
        public Observation current(Query query) {
            var access = query.access();
            if (!"MCH".equals(access.subjectKind())) throw BizException.of(ErrorCode.FORBIDDEN);
            Integer permitted = sql.queryForObject("""
                    SELECT COUNT(*) FROM mch_grant g JOIN mch_role_point r
                      ON r.tenant_no=g.tenant_no AND r.role_code=g.role_code
                    WHERE g.tenant_no='MAIN' AND g.actor_no=? AND g.resource_type='STORE' AND g.resource_no=?
                      AND g.status='ACTIVE' AND r.entity_no=? AND r.perm_code=?
                    """, Integer.class, "MCH:" + access.operatorNo(), access.storeNo(), access.entityNo(),
                    access.permission());
            if (permitted == null || permitted == 0) throw BizException.of(ErrorCode.FORBIDDEN);
            var links = sql.query("""
                    SELECT p.personnel_no, s.assignment_no, s.valid_from, s.valid_to FROM mch_personnel p
                    JOIN mch_personnel_store s ON s.tenant_no=p.tenant_no AND s.entity_no=p.entity_no
                      AND s.personnel_no=p.personnel_no
                    WHERE p.tenant_no='MAIN' AND p.entity_no=? AND p.mch_account_no=? AND p.status='ACTIVE'
                      AND p.deleted=0 AND s.store_no=? AND s.status='ACTIVE' AND s.deleted=0
                    """, (row, n) -> new OperatorPersonnelFact(row.getString(1), row.getString(2), 1, 1, 1,
                    row.getTimestamp(3).toLocalDateTime().toInstant(ZoneOffset.UTC),
                    row.getTimestamp(4) == null ? null
                            : row.getTimestamp(4).toLocalDateTime().toInstant(ZoneOffset.UTC)),
                    access.entityNo(), access.operatorNo(), access.storeNo());
            return links.size() == 1 ? new Observation(LinkState.LINKED, AT, links.getFirst())
                    : new Observation(LinkState.UNLINKED, AT, null);
        }
    }

    private void grantSelfPermission() {
        sql.update("INSERT INTO mch_role_point (tenant_no, entity_no, role_code, perm_code)"
                + " VALUES ('MAIN','E','TECH','biz:service:task:self')");
    }

    private void removeSelfPermission() {
        sql.update("DELETE FROM mch_role_point WHERE tenant_no='MAIN' AND entity_no='E'"
                + " AND role_code='TECH' AND perm_code='biz:service:task:self'");
    }

    private void localSourceFixture() {
        var start = AT.atOffset(ZoneOffset.UTC).plusDays(1);
        var end = start.plusMinutes(20);
        var assignment = new AppointmentAssignmentVO("ITEM", "REQ", "P", "RESOURCE", start, end);
        var definition = new WorkOrderTaskSnapshotVO(1, "G", "SKU", "1", definitionHash(), 20, 0, 0,
                List.of(new WorkOrderRequirementVO("REQ", "MAIN", "STAFF", "G", 1, 0, 0, 20, "ANY_QUALIFIED")),
                ai.neargo.shop.beauty.service.impl.ServiceDefinitions.STEPS, List.of());
        var item = new AppointmentPlanItemVO("ITEM", "SKU", "G", "1", 1, 0, 20, start, end, 1L, 1L);
        bookingPlan = ResourcePlanContract.encode(List.of(new ResourcePlanContract.Demand("RESOURCE", "ITEM:REQ:0", 1,
                List.of(new ResourcePlanContract.Interval(start.toInstant(), end.toInstant())))),
                List.of(new ResourcePlanContract.Qualification("RESOURCE", "ITEM:REQ:0", "G", "SKU", true)));
        String snapshot = json.writeValueAsString(new AppointmentMatching.Snapshot(List.of(item), List.of(assignment),
                0, null));
        var evidence = currentHold(snapshot);
        var frozen = new FrozenAppointmentScope(List.of(item), List.of(definition), "PV", null, List.of(), evidence);
        var reference = new WorkOrderCoordinator.TaskReference("TASK", "SKU", "1", BigDecimal.ONE, "COUNT");
        var scope = new WorkOrderCoordinator.WorkOrderScopeSnapshot(1, 1, HASH, "PV", null, frozen,
                List.of(assignment), List.of(reference));
        var open = new WorkOrderCoordinator.OpenSubmissionDraft(1, 1, HASH, new VerifiedIdentity("USER", "BUYER"),
                List.of(reference));
        executionSnapshot = json.writeValueAsString(new WorkOrderCoordinator.TaskExecutionSnapshot(1, "ASSIGNED",
                definition, List.of(assignment), start, end));
        ai.neargo.shop.beauty.scenario.TestServiceDefinitionPort.seed(sql, "E", "S", "G", 20, 0, 0, List.of(),
                List.of(new ai.neargo.shop.spi.product.ServiceDefinitionPort.Requirement("REQ", "MAIN", "STAFF", "G", 1,
                        0, 0, 20, "ANY_QUALIFIED")), AT.minusSeconds(3600));
        // 预约在行业库（TDD-美业预约收口行业库 B3）：已到店、当前生效第 1 版、占用 HOLD 在本库 rsv_booking 已确认
        seed("bty_appointment", "appointment_no", "APPOINTMENT", "store_no", "S", "source", "PHONE",
                "status", "ARRIVED", "start_at", start.toLocalDateTime(), "end_at", end.toLocalDateTime(),
                "timezone", "UTC", "hold_no", "HOLD", "policy_version_no", "PV", "customer_ref", "BUYER",
                "current_revision", 1, "work_order_no", "WO");
        seed("bty_appointment_item", "appointment_item_no", "ITEM", "appointment_no", "APPOINTMENT", "sku_no",
                "SKU", "definition_version_no", "1", "qty", 1, "uom", "COUNT", "sequence_no", 0,
                "execution_snapshot", "{}");
        // 预览即修订：确认后的那一版就是当时的预览行，变更号即操作号
        seed("bty_appointment_revision", "preview_no", "PREVIEW", "store_no", "S", "actor_no", "100",
                "actor_realm", "MERCHANT", "actor_kind", "MCH", "based_on_revision", 0, "policy_version_no", "PV",
                "start_at", start.toLocalDateTime(), "end_at", end.toLocalDateTime(), "timezone", "UTC",
                "frozen_plan", bookingPlan, "plan_hash", ResourcePlanContract.hash(bookingPlan), "snapshot", snapshot,
                "expires_at", end.toLocalDateTime(), "appointment_no", "APPOINTMENT", "arrangement_revision", 1,
                "hold_no", "HOLD", "status", "CONFIRMED", "action", "CREATE", "change_no", "BTOPC1",
                "request_key_hash", HASH, "request_hash", HASH);
        seed("rsv_booking", "hold_no", "HOLD", "store_no", "S", "source_type", BeautyBooking.SOURCE_APPOINTMENT,
                "source_no", "APPOINTMENT", "is_current", 1, "status", "CONFIRMED", "expiration_policy", "LOCAL_TTL",
                "expires_at", T0.plusMinutes(15), "sharing_mode", "EXCLUSIVE");
        seed("bty_work_order", "work_order_no", "WO", "store_no", "S", "appointment_no", "APPOINTMENT",
                "customer_ref", "USER:BUYER", "status", "OPEN", "scope_revision", 1, "scope_frozen", 0);
        seed("bty_service_task", "task_no", "TASK", "work_order_no", "WO", "scope_revision", 1, "sku_no", "SKU",
                "definition_version_no", "1", "appointment_item_no", "ITEM", "qty", 1, "done_qty", 0,
                "voided_qty", 0, "uom", "COUNT", "status", "PENDING", "binding_revision", 1,
                "execution_snapshot", executionSnapshot);
        // 工单上下文在工单行上（B-3）
        sql.update("UPDATE bty_work_order SET identity_kind='USER',identity_ref='BUYER',"
                + "source_reception_operation_no='RECEPTION',appointment_arrangement_revision=1,frozen_scope=? "
                + "WHERE work_order_no='WO'", json.writeValueAsString(scope));
        seed("bty_reception_operation", "store_no", "S", "operation_no", "RECEPTION", "actor_no", "100",
                "actor_realm", "MERCHANT", "actor_kind", "MCH", "endpoint", "BAPI-054", "action", "OPEN_WORK_ORDER",
                "key_hash", HASH, "request_hash", HASH, "work_order_no", "WO", "identity_kind", "USER",
                "identity_ref", "BUYER", "phase", "SUCCEEDED", "frozen_payload", "{}");
        seed("bty_service_submission", "store_no", "S", "submission_no", "OPEN", "work_order_no", "WO",
                "action", "OPEN", "request_key_hash", HASH,
                "payload_hash", IdempotencyScope.requestHash(json.writeValueAsString(open)), "status", "RECEIVED",
                "frozen_command", json.writeValueAsString(open));
        seed("bty_service_submission", "store_no", "S", "submission_no", "BIND", "work_order_no", "WO",
                "action", "BIND", "request_key_hash", "b".repeat(64), "payload_hash", HASH, "status", "BOUND",
                "frozen_command", "{}");
        String lines = json.writeValueAsString(List.of(new ServiceSourceObservation.ManualQuantityLine("LINE", "CLIENT",
                "G", "SKU", 1, 1, "COUNT")));
        seed("bty_source_observation", "store_no", "S", "source_kind", "STORE_ORDER", "source_no", "SOURCE",
                "checkout_caller", "BEAUTY", "checkout_operation_no", "OP", "order_no", "ORDER", "buyer_no", "BUYER",
                "state", "UNKNOWN", "failure_code", "MANUAL_OBSERVATION", "admission_kind", "MANUAL_OFFLINE",
                "customer_kind", "USER", "manual_epoch", 1, "manual_state", "READY", "manual_revision", 1,
                "manual_hash", HASH, "manual_verified_revision", 1, "manual_verified_hash", HASH,
                "manual_verified_lines", lines, "manual_verified_at", T0, "manual_observed_at", T0,
                "manual_admission_revision", 1, "manual_admission_state", "ADMITTED");
        seed("bty_source_allocation_guard", "guard_no", "GUARD", "source_kind", "STORE_ORDER", "source_no", "SOURCE",
                "source_line_ref", "LINE", "source_qty", 1, "allocated_qty", 1, "uom", "COUNT",
                "admission_kind", "MANUAL_OFFLINE", "customer_kind", "USER", "buyer_no", "BUYER",
                "manual_source_revision", 1, "manual_source_hash", HASH);
        seed("bty_trade_binding", "binding_no", "BINDING", "submission_no", "BIND", "task_no", "TASK",
                "binding_revision", 1, "source_kind", "STORE_ORDER", "source_no", "SOURCE", "source_line_ref", "LINE",
                "qty", 1, "uom", "COUNT", "guard_no", "GUARD", "admission_kind", "MANUAL_OFFLINE", "customer_kind",
                "USER", "buyer_no", "BUYER", "manual_source_revision", 1, "manual_source_hash", HASH);
    }

    /** Two distinct qty1 appointment items share one genuine source line with Q2; no synthetic grant is used. */
    private void secondTaskFixture() {
        var original = json.readValue(sql.queryForObject("SELECT frozen_scope FROM bty_work_order", String.class),
                WorkOrderCoordinator.WorkOrderScopeSnapshot.class);
        var item = original.frozen().items().getFirst();
        var second = new AppointmentPlanItemVO("ITEM2", item.skuNo(), item.goodsNo(), item.definitionVersionNo(), 1,
                0, item.durationMin(), item.serviceEndAt(), item.serviceEndAt().plusMinutes(20), 1L, 1L);
        var assignment = new AppointmentAssignmentVO("ITEM2", "REQ", "P", "RESOURCE", second.serviceStartAt(),
                second.serviceEndAt());
        var items = new ArrayList<>(original.frozen().items()); items.add(second);
        var assignments = new ArrayList<>(original.assignments()); assignments.add(assignment);
        var oldPlan = ResourcePlanContract.decode(bookingPlan);
        var demands = new ArrayList<>(oldPlan.demands());
        demands.add(new ResourcePlanContract.Demand("RESOURCE", "ITEM2:REQ:0", 1,
                List.of(new ResourcePlanContract.Interval(assignment.startAt().toInstant(), assignment.endAt().toInstant()))));
        var qualifications = new ArrayList<>(oldPlan.qualifications());
        qualifications.add(new ResourcePlanContract.Qualification("RESOURCE", "ITEM2:REQ:0", "G", "SKU", true));
        bookingPlan = ResourcePlanContract.encode(demands, qualifications);
        String planHash = ResourcePlanContract.hash(bookingPlan);
        String snapshot = json.writeValueAsString(new AppointmentMatching.Snapshot(items, assignments, 0, null));
        var evidence = currentHold(snapshot);
        var definitions = new ArrayList<>(original.frozen().definitions()); definitions.add(definitions.getFirst());
        var frozen = new FrozenAppointmentScope(items, definitions, "PV", null, List.of(), evidence);
        var refs = new ArrayList<>(original.taskRefs());
        refs.add(new WorkOrderCoordinator.TaskReference("TASK2", "SKU", "1", BigDecimal.ONE, "COUNT"));
        var scope = new WorkOrderCoordinator.WorkOrderScopeSnapshot(1, 1, HASH, "PV", null, frozen, assignments, refs);
        var draft = new WorkOrderCoordinator.OpenSubmissionDraft(1, 1, HASH, new VerifiedIdentity("USER", "BUYER"), refs);
        sql.update("UPDATE bty_work_order SET frozen_scope=?", json.writeValueAsString(scope));
        sql.update("UPDATE bty_service_submission SET frozen_command=?,payload_hash=? WHERE action='OPEN'",
                json.writeValueAsString(draft), IdempotencyScope.requestHash(json.writeValueAsString(draft)));
        sql.update("UPDATE bty_appointment_revision SET frozen_plan=?,plan_hash=?,snapshot=?,end_at=?",
                bookingPlan, planHash, snapshot, second.serviceEndAt().toLocalDateTime());
        seed("bty_appointment_item", "appointment_item_no", "ITEM2", "appointment_no", "APPOINTMENT", "sku_no",
                "SKU", "definition_version_no", "1", "qty", 1, "uom", "COUNT", "sequence_no", 1,
                "execution_snapshot", "{}");
        seed("bty_service_task", "task_no", "TASK2", "work_order_no", "WO", "scope_revision", 1, "sku_no", "SKU",
                "definition_version_no", "1", "appointment_item_no", "ITEM2", "qty", 1, "done_qty", 0,
                "voided_qty", 0, "uom", "COUNT", "status", "PENDING", "binding_revision", 1,
                "execution_snapshot", json.writeValueAsString(new WorkOrderCoordinator.TaskExecutionSnapshot(1, "ASSIGNED",
                        definitions.getFirst(), List.of(assignment), assignment.startAt(), assignment.endAt())));
        seed("bty_trade_binding", "binding_no", "BINDING2", "submission_no", "BIND", "task_no", "TASK2",
                "binding_revision", 1, "source_kind", "STORE_ORDER", "source_no", "SOURCE", "source_line_ref", "LINE",
                "qty", 1, "uom", "COUNT", "guard_no", "GUARD", "admission_kind", "MANUAL_OFFLINE", "customer_kind",
                "USER", "buyer_no", "BUYER", "manual_source_revision", 1, "manual_source_hash", HASH);
        sql.update("UPDATE bty_source_allocation_guard SET source_qty=2,allocated_qty=2");
        sql.update("UPDATE bty_source_observation SET manual_verified_lines=?", json.writeValueAsString(List.of(
                new ServiceSourceObservation.ManualQuantityLine("LINE", "CLIENT", "G", "SKU", 2, 2, "COUNT"))));
    }

    /** 开单时冻结的当前占用：本库 HOLD 的第 1 版修订，摘要覆盖预览号、占用号与快照（与 WorkOrderPreparation 同一公式）。 */
    private CurrentHold currentHold(String snapshot) {
        var hold = new BeautyBooking.Hold("HOLD", BeautyBooking.SOURCE_APPOINTMENT, "APPOINTMENT", "CONFIRMED", 0,
                true, null, null, null);
        return new CurrentHold(new BeautyBooking.Scope("MAIN", "E", "S"), hold, 1,
                IdempotencyScope.requestHash("PREVIEW", "HOLD", snapshot));
    }

    private void seed(String table, Object... fields) {
        var values = new LinkedHashMap<String, Object>();
        values.put("tenant_no", "MAIN"); values.put("entity_no", "E"); values.put("created_at", T0);
        values.put("updated_at", T0); values.put("version", 0); values.put("deleted", 0);
        for (int i = 0; i < fields.length; i += 2) values.put((String) fields[i], fields[i + 1]);
        sql.update("INSERT INTO " + table + " (" + String.join(",", values.keySet()) + ") VALUES ("
                + String.join(",", Collections.nCopies(values.size(), "?")) + ")", values.values().toArray());
    }

    @AfterEach
    public void clear() throws Exception {
        DataScopeContext.clear();
        if (admin != null && database != null) {
            try (var connection = admin.getConnection(); var statement = connection.createStatement()) {
                statement.execute("DROP DATABASE IF EXISTS `" + database + "`");
            }
        }
    }
}
