package ai.neargo.shop.food.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.event.outbox.OutboxPublisher;
import ai.neargo.shop.event.outbox.runtime.JdbcOutboxStore;
import ai.neargo.shop.event.outbox.runtime.UnifiedOutboxFacade;
import ai.neargo.shop.event.outbox.DeliveryResult;
import ai.neargo.shop.event.outbox.OutboxEnvelope;
import ai.neargo.shop.event.outbox.OutboxHandler;
import ai.neargo.shop.food.dto.GetPolicyQuery;
import ai.neargo.shop.food.dto.SaveTradingOptionsReq;
import ai.neargo.shop.food.dto.StoreSeatingOptions;
import ai.neargo.shop.food.dto.StoreTradingOptionsVO;
import ai.neargo.shop.spi.food.FoodOutboxRouting;
import ai.neargo.shop.food.dto.CreatePolicyReq;
import ai.neargo.shop.food.dto.OperationVO;
import ai.neargo.shop.food.mapper.FoodMappers.OperationReceiptMapper;
import ai.neargo.shop.food.mapper.FoodMappers.ServiceCalendarMapper;
import ai.neargo.shop.food.mapper.FoodMappers.StorePolicyMapper;
import ai.neargo.shop.food.service.StoreOperationService;
import ai.neargo.shop.food.service.impl.StoreOperationServiceImpl;
import ai.neargo.shop.food.service.support.ConfigReceipts;
import ai.neargo.shop.spi.idempotency.RequestIdempotencyPort;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.sql.DataSource;
import org.apache.ibatis.executor.Executor;
import org.apache.ibatis.mapping.MappedStatement;
import org.apache.ibatis.plugin.Interceptor;
import org.apache.ibatis.plugin.Intercepts;
import org.apache.ibatis.plugin.Invocation;
import org.apache.ibatis.plugin.Signature;
import org.apache.ibatis.session.ResultHandler;
import org.apache.ibatis.session.RowBounds;
import org.apache.ibatis.session.SqlSessionFactory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.mybatis.spring.SqlSessionTemplate;
import org.mybatis.spring.mapper.MapperFactoryBean;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.test.context.assertj.AssertableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.ObjectMapper;

class StorePolicyPublicationTest extends FoodWriteGuardFixture {
    private static final Instant FIRST = Instant.parse("2026-10-20T12:00:00Z");
    private Fixture fixture(AssertableApplicationContext context) {
        var f = prepare(context);
        createPolicyTables(f);
        return f;
    }
    static void createPolicyTables(Fixture f) {
        IndustrySchema.create(f.sql().getDataSource(), "ind_store_policy");
        ReceiptTable.create(f.sql());
    }
    @Test void seatingOptionsAreTheOnlyCapabilitiesAStoreMaySetItself() {
        runner().withUserConfiguration(Publication.class).run(c -> {
            fixture(c);
            var service = c.getBean(StoreOperationService.class);
            service.createPolicy("E", "A", "actor", new CreatePolicyReq("Asia/Shanghai", 240, FIRST, "POSTPAY",
                    List.of(StoreSeatingOptions.GUEST_AUTO_JOIN, StoreSeatingOptions.GUEST_OPEN_CHECK), null, 0L), "seating");
            assertThat(service.getPolicy("E", "A", new GetPolicyQuery(null)).capabilities())
                    .containsExactlyInAnyOrder(StoreSeatingOptions.GUEST_AUTO_JOIN, StoreSeatingOptions.GUEST_OPEN_CHECK);
        });
    }

    /** 预约前留桌多久由商家自己设；不认识这一项的端存设定时不冲掉，写错的不收 */
    @Test void storesSetHowLongBeforeAReservationTheTableIsHeld() {
        runner().withUserConfiguration(Publication.class).run(c -> {
            fixture(c);
            var service = c.getBean(StoreOperationService.class);
            var latest = new GetPolicyQuery(null);
            service.createPolicy("E", "A", "actor", seating(List.of(), 0), "a");
            assertThat(hold(service)).isEqualTo(120);
            service.createPolicy("E", "A", "actor", seating(List.of("RESERVATION_HOLD_MINUTES:45"), 1), "b");
            assertThat(hold(service)).isEqualTo(45);
            service.createPolicy("E", "A", "actor", seating(List.of(StoreSeatingOptions.GUEST_AUTO_JOIN), 2), "c");
            assertThat(service.getPolicy("E", "A", latest).capabilities()).containsExactlyInAnyOrder(
                    StoreSeatingOptions.GUEST_AUTO_JOIN, "RESERVATION_HOLD_MINUTES:45");
            service.saveTradingOptions("E", "A", "ops", trading(true, 90, false, 3), "ops");
            assertThat(hold(service)).as("平台改它的开关不影响").isEqualTo(45);
            service.createPolicy("E", "A", "actor", seating(List.of("RESERVATION_HOLD_MINUTES:0"), 4), "d");
            assertThat(hold(service)).isZero();
            for (var wrong : List.of(List.of("RESERVATION_HOLD_MINUTES:1441"), List.of("RESERVATION_HOLD_MINUTES:"),
                    List.of("RESERVATION_HOLD_MINUTES:-1"),
                    List.of("RESERVATION_HOLD_MINUTES:30", "RESERVATION_HOLD_MINUTES:60")))
                assertCode(() -> service.createPolicy("E", "A", "actor", seating(wrong, 5), "e"), ErrorCode.BAD_REQUEST);
            assertThat(hold(service)).isZero();
        });
    }

    private static int hold(StoreOperationService service) {
        return StoreSeatingOptions.reservationHoldMinutes(
                service.getPolicy("E", "A", new GetPolicyQuery(null)).capabilities());
    }

    private static SaveTradingOptionsReq trading(boolean prepay, int minutes, boolean defer, long version) {
        return new SaveTradingOptionsReq(prepay, minutes, defer, version);
    }
    private static CreatePolicyReq seating(List<String> capabilities, long version) {
        return new CreatePolicyReq("Asia/Shanghai", 240, FIRST, "PREPAY", capabilities, null, version);
    }
    @Test void platformSwitchesOneStoreAndTheMerchantCanNeitherDropNorOpenThem() {
        runner().withUserConfiguration(Publication.class).run(c -> {
            var f = fixture(c);
            var service = c.getBean(StoreOperationService.class);
            var latest = new GetPolicyQuery(null);
            assertCode(() -> service.saveTradingOptions("E", "A", "ops", trading(true, 120, false, 0), "early"),
                    ErrorCode.NOT_FOUND);
            service.createPolicy("E", "A", "actor", seating(List.of(StoreSeatingOptions.GUEST_AUTO_JOIN), 0), "a");
            service.createPolicy("E", "B", "actor", seating(List.of(), 0), "b");

            var opened = service.saveTradingOptions("E", "A", "ops", trading(true, 120, false, 1), "open");
            assertThat(opened.version()).isEqualTo(2);
            assertThat(service.saveTradingOptions("E", "A", "ops", trading(true, 120, false, 1), "open"))
                    .isEqualTo(opened);
            assertThat(StoreTradingOptionsVO.of("E", "A", service.getPolicy("E", "A", latest)))
                    .isEqualTo(new StoreTradingOptionsVO("E", "A", "PREPAY", true, 120, false, 2));
            assertThat(service.getPolicy("E", "B", latest).capabilities()).isEmpty();
            assertThat(f.sql().queryForObject("SELECT COUNT(*) FROM fnb_operation_receipt WHERE action='TRADING_OPTIONS' "
                    + "AND operator_no='ops'", Integer.class)).isOne();

            // 商家改自己的设定：不带也不会清掉；带回已打开的可以；自己打开不行
            service.createPolicy("E", "A", "actor", seating(List.of(StoreSeatingOptions.GUEST_OPEN_CHECK), 2), "c");
            assertThat(service.getPolicy("E", "A", latest).capabilities()).containsExactlyInAnyOrder(
                    StoreSeatingOptions.GUEST_OPEN_CHECK, "PREPAY_DINE_IN", "PREPAY_DINING_MINUTES:120");
            service.createPolicy("E", "A", "actor",
                    seating(List.of("PREPAY_DINE_IN", "PREPAY_DINING_MINUTES:120"), 3), "d");
            assertThat(service.getPolicy("E", "A", latest).capabilities())
                    .containsExactlyInAnyOrder("PREPAY_DINE_IN", "PREPAY_DINING_MINUTES:120");
            assertCode(() -> service.createPolicy("E", "A", "actor",
                    seating(List.of("POSTPAY_DEFER_RETAIL_ORDER"), 4), "e"), ErrorCode.FORBIDDEN);
            assertCode(() -> service.createPolicy("E", "B", "actor", seating(List.of("PREPAY_DINE_IN"), 1), "f"),
                    ErrorCode.FORBIDDEN);

            // 关掉；旧版本号冲突；时长超界拒绝
            assertCode(() -> service.saveTradingOptions("E", "A", "ops", trading(false, 90, false, 2), "stale"),
                    ErrorCode.CONFLICT);
            assertCode(() -> service.saveTradingOptions("E", "A", "ops", trading(false, 1441, false, 4), "long"),
                    ErrorCode.BAD_REQUEST);
            service.saveTradingOptions("E", "A", "ops", trading(false, 90, false, 4), "close");
            assertThat(service.getPolicy("E", "A", latest).capabilities()).isEmpty();
        });
    }
    private static CreatePolicyReq request(long version, Instant time) {
        return new CreatePolicyReq("Asia/Shanghai", 240, time, "POSTPAY", List.of(), null, version);
    }
    private void empty(Fixture f) {
        for (String table : List.of("ind_store_policy", "fnb_operation_receipt", "sys_idempotent", "sys_outbox")) {
            assertThat(f.sql().queryForObject("SELECT COUNT(*) FROM " + table, Integer.class)).as(table).isZero();
        }
    }
    @Test void publishesAndReplaysExactlyOneDurableCommand() {
        runner().withUserConfiguration(Publication.class).run(context -> {
            var f = fixture(context);
            var service = context.getBean(StoreOperationService.class);
            var first = service.createPolicy("E", "A", "actor", request(0, FIRST), "key");
            assertThat(first).isNotNull();
            assertThat(first.status()).isEqualTo("SUCCEEDED");
            assertThat(first.version()).isEqualTo(1);
            assertThat(service.createPolicy("E", "A", "actor", request(0, FIRST), "key")).isEqualTo(first);
            for (String table : List.of("ind_store_policy", "fnb_operation_receipt", "sys_idempotent", "sys_outbox")) {
                assertThat(f.sql().queryForObject("SELECT COUNT(*) FROM " + table, Integer.class)).as(table).isOne();
            }
            assertThat(f.sql().queryForObject("SELECT operator_no FROM fnb_operation_receipt", String.class))
                    .isEqualTo("actor");
            assertThat(f.sql().queryForObject("SELECT policy_no FROM ind_store_policy", String.class))
                    .isEqualTo(first.resultRef());
        });
    }
    @Test void rejectsChangedPayloadOrActorUnderTheOriginalKey() {
        runner().withUserConfiguration(Publication.class).run(context -> {
            fixture(context);
            var service = context.getBean(StoreOperationService.class);
            assertThat(service.createPolicy("E", "A", "actor", request(0, FIRST), "key")).isNotNull();
            assertCode(() -> service.createPolicy("E", "A", "actor", request(0, FIRST.plusSeconds(1)), "key"),
                    ErrorCode.CONFLICT);
            assertCode(() -> service.createPolicy("E", "A", "other", request(0, FIRST), "key"), ErrorCode.NOT_FOUND);
            for (CreatePolicyReq changed : List.of(
                    new CreatePolicyReq("UTC", 240, FIRST, "POSTPAY", List.of(), null, 0L),
                    new CreatePolicyReq("Asia/Shanghai", 300, FIRST, "POSTPAY", List.of(), null, 0L),
                    new CreatePolicyReq("Asia/Shanghai", 240, FIRST, "PREPAY", List.of(), null, 0L),
                    request(1, FIRST))) {
                assertCode(() -> service.createPolicy("E", "A", "actor", changed, "key"), ErrorCode.CONFLICT);
            }
            var replay = service.createPolicy("E", "A", "actor",
                    new CreatePolicyReq("Asia/Shanghai", 240, FIRST, "POSTPAY", List.of(), " ", 0L), "key");
            assertThat(replay).isNotNull();
            assertThat(replay.version()).isEqualTo(1);
        });
    }
    /** 每店每行业一行，改策略原地更新、立即生效；旧版本号冲突，未来生效时间拒绝（TDD §2.5）。 */
    @Test void updatesTheSingleRowInPlaceAndRejectsStaleVersionOrFutureTime() {
        runner().withUserConfiguration(Publication.class).run(context -> {
            var f = fixture(context);
            var service = context.getBean(StoreOperationService.class);
            var first = service.createPolicy("E", "A", "actor", request(0, FIRST), "one");
            assertThat(first).isNotNull();
            var next = service.createPolicy("E", "A", "actor", request(1, FIRST.plusSeconds(60)), "two");
            assertThat(next).isNotNull();
            assertThat(next.version()).isEqualTo(2);
            assertThat(next.resultRef()).isEqualTo(first.resultRef());
            assertCode(() -> service.createPolicy("E", "A", "actor", request(1, FIRST), "old"),
                    ErrorCode.CONFLICT);
            // 时钟固定在 2026-10-20T15:30Z：晚于它的生效时间是「未来」，不再登记待生效版本。
            assertCode(() -> service.createPolicy("E", "A", "actor", request(2, FIRST.plusSeconds(86400)), "future"),
                    ErrorCode.BAD_REQUEST);
            assertThat(f.sql().queryForList("SELECT version FROM ind_store_policy", Long.class)).containsExactly(2L);
            assertThat(f.sql().queryForObject("SELECT industry_code FROM ind_store_policy", String.class))
                    .isEqualTo("FNB");
            assertThat(f.sql().queryForObject("SELECT COUNT(*) FROM sys_idempotent", Integer.class)).isEqualTo(2);
        });
    }
    @Test void sameKeyCanBeUsedIndependentlyInAnotherStore() {
        runner().withUserConfiguration(Publication.class).run(context -> {
            var f = fixture(context);
            var service = context.getBean(StoreOperationService.class);
            assertThat(service.createPolicy("E", "A", "actor", request(0, FIRST), "same")).isNotNull();
            assertThat(service.createPolicy("E", "B", "actor", request(0, FIRST), "same")).isNotNull();
            assertThat(f.sql().queryForObject("SELECT COUNT(*) FROM sys_idempotent", Integer.class)).isEqualTo(2);
        });
    }
    @Test void rejectsInvalidInputAndUnverifiedCapabilitiesWithoutWrites() {
        runner().withUserConfiguration(Publication.class).run(context -> {
            var f = fixture(context);
            var service = context.getBean(StoreOperationService.class);
            assertCode(() -> service.createPolicy("E", "A", "actor", request(0, FIRST), " "), ErrorCode.BAD_REQUEST);
            assertCode(() -> service.createPolicy("E", "A", " ", request(0, FIRST), "key"), ErrorCode.FORBIDDEN);
            for (CreatePolicyReq req : List.of(
                    new CreatePolicyReq("Invalid/Zone", 240, FIRST, "PREPAY", List.of(), null, 0L),
                    new CreatePolicyReq("Asia/Shanghai", 1440, FIRST, "PREPAY", List.of(), null, 0L),
                    request(0, FIRST.plusNanos(1)))) {
                assertCode(() -> service.createPolicy("E", "A", "actor", req, "key"), ErrorCode.BAD_REQUEST);
            }
            assertCode(() -> service.createPolicy("E", "A", "actor",
                    new CreatePolicyReq("Asia/Shanghai", 240, FIRST, "PREPAY", List.of("CASHIER"), null, 0L), "key"),
                    ErrorCode.FORBIDDEN);
            // 入桌的门店设定和别的能力混在一起也不放行
            assertCode(() -> service.createPolicy("E", "A", "actor",
                    new CreatePolicyReq("Asia/Shanghai", 240, FIRST, "PREPAY",
                            List.of(StoreSeatingOptions.GUEST_AUTO_JOIN, "CASHIER"), null, 0L), "key"),
                    ErrorCode.FORBIDDEN);
            assertCode(() -> service.createPolicy("E", "A", "actor",
                    new CreatePolicyReq("Asia/Shanghai", 240, FIRST, "PREPAY", List.of(), "unverified", 0L), "key"),
                    ErrorCode.FORBIDDEN);
            empty(f);
        });
    }
    @Test void missingUnifiedSourceStillPublishesPolicyWithoutAnOutboxEvent() {
        // 866e3870f：归档类事实（FoodOutboxRouting.ARCHIVE_ONLY）不依赖发件箱，业务照常写入、不产生事件；
        // 与 FoodOutboxWiringTest#ordinaryMaintenanceDoesNotNeedOrWriteAnOutbox 同一规则。
        runner().withUserConfiguration(Publication.class)
                .withPropertyValues("test.policy.source=false").run(context -> {
            var f = fixture(context);
            assertThat(context.getBean(StoreOperationService.class)
                    .createPolicy("E", "A", "actor", request(0, FIRST), "key")).isNotNull();
            assertThat(f.sql().queryForObject("SELECT COUNT(*) FROM ind_store_policy", Integer.class)).isOne();
            assertThat(f.sql().queryForObject("SELECT COUNT(*) FROM sys_outbox", Integer.class)).isZero();
        });
    }
    @Test void noConsumerPublishesPolicyWithoutAnOutboxEvent() {
        // 866e3870f：归档类事实（FoodOutboxRouting.ARCHIVE_ONLY）不依赖发件箱，业务照常写入、不产生事件；
        // 与 FoodOutboxWiringTest#ordinaryMaintenanceDoesNotNeedOrWriteAnOutbox 同一规则。
        runner().withUserConfiguration(Publication.class)
                .withPropertyValues("test.policy.subscriber=false", "test.policy.archive=false").run(context -> {
            var f = fixture(context);
            assertThat(context.getBean(StoreOperationService.class)
                    .createPolicy("E", "A", "actor", request(0, FIRST), "key")).isNotNull();
            assertThat(f.sql().queryForObject("SELECT COUNT(*) FROM ind_store_policy", Integer.class)).isOne();
            assertThat(f.sql().queryForObject("SELECT COUNT(*) FROM sys_outbox", Integer.class)).isZero();
        });
    }
    @Test void rollbackAfterActualOutboxFlushAlsoRemovesPolicyAndAudit() {
        runner().withUserConfiguration(Publication.class).run(context -> {
            var f = fixture(context);
            context.getBean(Signals.class).afterFlush.set(true);
            assertThatThrownBy(() -> context.getBean(StoreOperationService.class)
                    .createPolicy("E", "A", "actor", request(0, FIRST), "key"))
                    .isInstanceOf(IllegalStateException.class).hasMessage("after-policy-event-flush");
            empty(f);
            assertThat(f.sql().queryForObject("SELECT COUNT(*) FROM sys_outbox_stream", Integer.class)).isZero();
        });
    }
    @Test void rejectsPublicationInsideAnExistingUnknownIsolationTransaction() {
        runner().withUserConfiguration(Publication.class).run(context -> {
            var f = fixture(context);
            assertThatThrownBy(() -> f.tx().execute(status -> context.getBean(StoreOperationService.class)
                    .createPolicy("E", "A", "actor", request(0, FIRST), "key")))
                    .isInstanceOf(IllegalStateException.class);
            empty(f);
        });
    }
    @Test
    @EnabledIfEnvironmentVariable(named = "FOOD_TEST_DISPOSABLE", matches = "true")
    void concurrentFirstPublicationsAtDifferentTimesHaveExactlyOneWinner() {
        runner().withUserConfiguration(Publication.class).run(context -> {
            var f = fixture(context);
            var barrier = new CyclicBarrier(2);
            context.getBean(SqlSessionFactory.class).getConfiguration().addInterceptor(new EmptyReadBarrier(barrier));
            var service = context.getBean(StoreOperationService.class);
            try (var workers = Executors.newFixedThreadPool(2)) {
                var left = workers.submit(() -> concurrent(service, FIRST, "left"));
                var right = workers.submit(() -> concurrent(service, FIRST.plusSeconds(1), "right"));
                var results = List.of(left.get(30, TimeUnit.SECONDS), right.get(30, TimeUnit.SECONDS));
                assertThat(results.stream().filter(OperationVO.class::isInstance).count()).isEqualTo(1);
                assertThat(results).contains(ErrorCode.CONFLICT);
            }
            for (String table : List.of("ind_store_policy", "fnb_operation_receipt", "sys_idempotent", "sys_outbox")) {
                assertThat(f.sql().queryForObject("SELECT COUNT(*) FROM " + table, Integer.class)).as(table).isOne();
            }
        });
    }
    private static Object concurrent(StoreOperationService service, Instant at, String key) {
        try { return service.createPolicy("E", "A", "actor", request(0, at), key); }
        catch (BizException failure) { return failure.errorCode(); }
    }
    @Intercepts(@Signature(type = Executor.class, method = "query",
            args = {MappedStatement.class, Object.class, RowBounds.class, ResultHandler.class}))
    static class EmptyReadBarrier implements Interceptor {
        private final CyclicBarrier barrier;
        EmptyReadBarrier(CyclicBarrier barrier) { this.barrier = barrier; }
        @Override public Object intercept(Invocation invocation) throws Throwable {
            Object result = invocation.proceed();
            var statement = (MappedStatement) invocation.getArgs()[0];
            if (statement.getId().endsWith("StorePolicyMapper.selectList") && result instanceof List<?> list
                    && list.isEmpty()) barrier.await(20, TimeUnit.SECONDS);
            return result;
        }
    }
    static class Signals { final AtomicBoolean afterFlush = new AtomicBoolean(); }
    private static void assertCode(Runnable command, ErrorCode code) {
        assertThatThrownBy(command::run).isInstanceOfSatisfying(BizException.class,
                e -> assertThat(e.errorCode()).isEqualTo(code));
    }
    @Configuration(proxyBeanMethods = false)
    static class Publication {
        @Bean MapperFactoryBean<StorePolicyMapper> policies(
                @Qualifier("foodSqlSessionTemplate") SqlSessionTemplate template) {
            var factory = new MapperFactoryBean<>(StorePolicyMapper.class);
            factory.setSqlSessionTemplate(template);
            return factory;
        }
        @Bean MapperFactoryBean<ServiceCalendarMapper> calendars(
                @Qualifier("foodSqlSessionTemplate") SqlSessionTemplate template) {
            var factory = new MapperFactoryBean<>(ServiceCalendarMapper.class);
            factory.setSqlSessionTemplate(template);
            return factory;
        }
        @Bean MapperFactoryBean<OperationReceiptMapper> actions(
                @Qualifier("foodSqlSessionTemplate") SqlSessionTemplate template) {
            var factory = new MapperFactoryBean<>(OperationReceiptMapper.class);
            factory.setSqlSessionTemplate(template);
            return factory;
        }
        @Bean ConfigReceipts configReceipts(OperationReceiptMapper receipts, PlatformTransactionManager manager) {
            return new ConfigReceipts(receipts, manager);
        }
        @Bean StoreOperationService publication(StorePolicyMapper policies, OperationReceiptMapper actions,
            ServiceCalendarMapper calendars,
                RequestIdempotencyPort idem, @Qualifier("foodOutboxPublisher") OutboxPublisher publisher,
                ObjectMapper json, PlatformTransactionManager manager, Signals signals, DataSource source) {
            OutboxPublisher checked = (event, options) -> {
                var receipt = publisher.publish(event, options);
                if (signals.afterFlush.get()) TransactionSynchronizationManager.registerSynchronization(
                        new TransactionSynchronization() {
                            @Override public void beforeCommit(boolean readOnly) {
                                assertThat(new JdbcTemplate(source).queryForObject(
                                        "SELECT COUNT(*) FROM sys_outbox", Integer.class)).isOne();
                                throw new IllegalStateException("after-policy-event-flush");
                            }
                        });
                return receipt;
            };
            return new StoreOperationServiceImpl(policies, actions, calendars, idem, checked, json, manager,
                    Clock.fixed(Instant.parse("2026-10-20T15:30:00Z"), ZoneOffset.UTC));
        }
        @Bean Signals signals() { return new Signals(); }
        @Bean
        @ConditionalOnProperty(name = "test.policy.source", havingValue = "true", matchIfMissing = true)
        UnifiedOutboxFacade facade(DataSource source, PlatformTransactionManager manager,
                ObjectMapper json, Environment env) {
            var facade = new UnifiedOutboxFacade(json);
            // 866e3870f 起，归档类事件（FoodOutboxRouting.ARCHIVE_ONLY）没有真实订阅者就不写发件箱。
            // 这里默认登记一个订阅者，让场景测试继续验证「有下游时事件与业务写入同事务、失败整笔回滚」；
            // 「无订阅者不写发件箱」由 FoodOutboxWiringTest#ordinaryMaintenanceDoesNotNeedOrWriteAnOutbox 覆盖。
            boolean subscribed = env.getProperty("test.policy.subscriber", Boolean.class, true);
            facade.register(new JdbcOutboxStore(JdbcOutboxStore.Source.PLATFORM, source, manager, json),
                    subscribed ? List.of(new ArchivedFactSubscriber()) : List.of());
            // 门面不允许同一类型既「仅归档」又有消费者，有订阅者时不登记仅归档路由
            if (!subscribed && env.getProperty("test.policy.archive", Boolean.class, true)) {
                facade.setArchiveOnly(Set.of("PLATFORM:FOOD_STORE_POLICY_PUBLISHED",
                    "PLATFORM:FOOD_SERVICE_CALENDAR_SAVED", "PLATFORM:FOOD_CHECK_CHANGED"));
            }
            return facade;
        }
    }

    /** 测试用订阅者：接收全部归档类事件，代表「这类事实有了下游」。 */
    static final class ArchivedFactSubscriber implements OutboxHandler {
        @Override public String handlerId() { return "test-archived-fact-subscriber"; }
        @Override public boolean supports(String type) {
            return FoodOutboxRouting.ARCHIVE_ONLY.contains("PLATFORM:" + type);
        }
        @Override public DeliveryResult handle(OutboxEnvelope event) { return DeliveryResult.sent(); }
    }
}
