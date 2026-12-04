package ai.neargo.shop.scenario;

import org.springframework.boot.test.context.TestConfiguration;

import ai.neargo.shop.infra.ResourceOccupationNativeFixture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.doReturn;

import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.auth.TokenStore;
import ai.neargo.shop.auth.TokenStores;
import ai.neargo.shop.auth.store.MemoryTokenStore;
import ai.neargo.shop.common.OtpStore;
import ai.neargo.shop.merchant.mapper.MerchantMappers;
import ai.neargo.shop.merchant.entity.MchAccount;
import ai.neargo.shop.merchant.service.impl.MerchantStaffServiceImpl;
import ai.neargo.shop.merchant.service.impl.StaffAuditLogger;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.IntStream;
import org.apache.ibatis.executor.Executor;
import org.apache.ibatis.mapping.MappedStatement;
import org.apache.ibatis.plugin.Interceptor;
import org.apache.ibatis.plugin.Intercepts;
import org.apache.ibatis.plugin.Invocation;
import org.apache.ibatis.plugin.Signature;
import org.springframework.context.annotation.Primary;
import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.common.AuditMetaObjectHandler;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.config.PrimaryPersistenceConfiguration;
import ai.neargo.shop.idem.port.RequestIdempotencyPortImpl;
import ai.neargo.shop.idem.SysIdempotentMapper;
import ai.neargo.shop.merchant.service.MerchantStaffService;
import ai.neargo.shop.merchant.port.PersonnelFactsPortImpl;
import ai.neargo.shop.spi.personnel.PersonnelFactsPort;
import java.time.Instant;
import java.lang.reflect.InvocationTargetException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.apache.ibatis.session.SqlSessionFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Actual MySQL rows/transactions; product and legacy staff collaborators are explicit controlled boundaries. */
class PersonnelMaintenanceIT {
    private final ObjectMapper json = new ObjectMapper();
    private String database;
    private String url;
    private JdbcTemplate sql;
    private static final String ASSIGN = "{\"expectedRevision\":0,\"storeNo\":\"S\","
            + "\"validFrom\":\"2026-01-01T00:00:00Z\",\"validTo\":null,\"publicVisible\":true,"
            + "\"sortOrder\":0,\"positions\":[\"TECHNICIAN\"]}";
    private Class<?> required(String name) {
        return assertDoesNotThrow(() -> Class.forName("ai.neargo.shop.merchant." + name));
    }
    @BeforeEach
    void database() throws Exception {
        required("service.impl.PersonnelServiceImpl");
        String admin = System.getProperty("personnel-maintenance.test.admin-url");
        database = "personnel_maintenance_" + UUID.randomUUID().toString().replace("-", "");
        new JdbcTemplate(new DriverManagerDataSource(admin, "root", ""))
                .execute("CREATE DATABASE " + database + " CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci");
        url = admin.replace("/mysql?", "/" + database + "?");
        var source = new DriverManagerDataSource(url, "root", "");
        sql = new JdbcTemplate(source);
        String schema = Files.readString(Path.of(System.getProperty("personnel-maintenance.test.root"),
                "backend/shop-app/src/test/resources/schema-test.sql"));
        schema = ResourceOccupationNativeFixture.beforeNativeUpgrade(schema);
        schema = ResourceOccupationNativeFixture.forMysql(schema);
        new ResourceDatabasePopulator(new ByteArrayResource(schema.getBytes(java.nio.charset.StandardCharsets.UTF_8)))
                .execute(source);
        ResourceOccupationNativeFixture.install(source);
        sql.update("INSERT INTO mch_entity(entity_no,name,owner_user_no,status,created_at,updated_at) "
                + "VALUES('E','entity','OWNER','ACTIVE',NOW(),NOW())");
        sql.update("INSERT INTO mch_store(store_no,entity_no,name,is_default,status,created_at,updated_at) "
                + "VALUES('S','E','store',1,'ACTIVE',NOW(),NOW()),('B','E','branch',0,'ACTIVE',NOW(),NOW())");
        sql.update("INSERT INTO mch_account(mch_account_no,entity_no,user_no,is_owner,is_primary,status,"
                + "created_at,updated_at) VALUES('A','E','USER',0,0,'ACTIVE',NOW(),NOW())");
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                LoginUser.merchant("OWNER", "owner"), null, List.of()));
        BizContext.set(new BizContext("E", Set.of(), Set.of(), Set.of("S", "B"), "S", true));
    }
    @AfterEach
    void clean() {
        BizContext.clear();
        SecurityContextHolder.clearContext();
        if (sql != null) { sql.execute("DROP DATABASE " + database); }
    }
    private ApplicationContextRunner runner() {
        return new ApplicationContextRunner().withUserConfiguration(PrimaryPersistenceConfiguration.class,
                required("service.impl.PersonnelServiceImpl"), PersonnelFactsPortImpl.class, Mappers.class)
                .withBean(ObjectMapper.class, () -> json).withBean(AuditMetaObjectHandler.class)
                .withBean(MerchantStaffService.class, () -> mock(MerchantStaffService.class))
                .withPropertyValues("spring.datasource.url=" + url, "spring.datasource.username=root",
                        "spring.datasource.password=");
    }
    private Object req(String type, String value) { return json.readValue(value, required("dto." + type)); }
    private Object call(ApplicationContext context, String name, Object... args) {
        Object target = context.getBean(required("service.PersonnelService"));
        var method = Arrays.stream(target.getClass().getMethods()).filter(m -> m.getName().equals(name))
                .findFirst().orElseThrow();
        try { return method.invoke(target, args); }
        catch (InvocationTargetException failure) {
            if (failure.getCause() instanceof RuntimeException cause) { throw cause; }
            throw new AssertionError(failure.getCause());
        } catch (ReflectiveOperationException failure) { throw new AssertionError(failure); }
    }
    private JsonNode tree(Object value) { return json.readTree(json.writeValueAsString(value)); }
    private JsonNode create(ApplicationContext context, String key) {
        return tree(call(context, "createPersonnel", "E", "S", "OWNER", req("CreatePersonnelReq",
                "{\"displayName\":\"技师\",\"assignment\":" + ASSIGN + "}"), key));
    }
    private Object assign(ApplicationContext context, JsonNode person, long revision, String definition, String key) {
        return call(context, "assignPersonnel", "E", "S", "OWNER", person.get("personnelNo").asText(),
                req("AssignPersonnelReq", definition.replace("\"expectedRevision\":0",
                        "\"expectedRevision\":" + revision)), key);
    }
    @Test
    void createsNoLoginPersonWithOneCanonicalStaffAndDurableReplay() {
        runner().run(context -> {
            var person = create(context, "CREATE");
            assertThat(create(context, "CREATE")).isEqualTo(person);
            assertThat(person.get("revision").asLong()).isEqualTo(1);
            var facts = context.getBean(PersonnelFactsPort.class).getBatch(new PersonnelFactsPort.Query(
                    "MAIN", "E", "S", Set.of(person.get("personnelNo").asText()),
                    Instant.parse("2026-10-22T00:00:00Z")));
            assertThat(facts).hasSize(1);
            assertThat(facts.getFirst().positionCodes()).containsExactly("TECHNICIAN");
            var page = tree(call(context, "listPersonnel", "E", "S", "OWNER", req("PersonnelQuery", "{}")));
            assertThat(page.get("total").asLong()).isOne();
            assertThatThrownBy(() -> call(context, "listPersonnel", "E", "S", "OWNER",
                    req("PersonnelQuery", "{\"storeNo\":\"B\"}"))).isInstanceOf(BizException.class);
            assertThat(person.toString()).contains("TECHNICIAN").doesNotContain("contactRef", "\"id\"");
            // G5: personnel no longer creates booking resources; the industry DB owns them.
            assertThat(sql.queryForObject("SELECT COUNT(*) FROM mch_resource WHERE entity_no='E'", Integer.class))
                    .isZero();
            assertThat(sql.queryForObject("SELECT COUNT(*) FROM mch_personnel_account WHERE entity_no='E'",
                    Integer.class)).isZero();
        });
    }
    @Test
    void overlappingEmploymentAndStaleParentRevisionDoNotWriteChildren() {
        runner().run(context -> {
            var person = create(context, "P");
            assertThatThrownBy(() -> assign(context, person, 1, ASSIGN, "OVERLAP"))
                    .isInstanceOf(BizException.class);
            assertThatThrownBy(() -> assign(context, person, 0, ASSIGN, "STALE"))
                    .isInstanceOf(BizException.class);
            assertThat(sql.queryForObject("SELECT COUNT(*) FROM mch_personnel_store WHERE entity_no='E'",
                    Integer.class)).isOne();
        });
    }
    @Test
    void linkedAccountCannotBelongToTwoPeopleAndUnlinkWritesActualNull() {
        runner().run(context -> {
            var a = create(context, "P1");
            var b = create(context, "P2");
            Object link = req("LinkPersonnelAccountReq", "{\"expectedRevision\":1,\"accountNo\":\"A\"}");
            call(context, "linkPersonnelAccount", "E", "S", "OWNER", a.get("personnelNo").asText(), link, "LINK1");
            assertThatThrownBy(() -> call(context, "linkPersonnelAccount", "E", "S", "OWNER",
                    b.get("personnelNo").asText(), link, "LINK2")).isInstanceOf(BizException.class);
            call(context, "linkPersonnelAccount", "E", "S", "OWNER", a.get("personnelNo").asText(),
                    req("LinkPersonnelAccountReq", "{\"expectedRevision\":2,\"accountNo\":null}"), "UNLINK");
            assertThat(sql.queryForObject("SELECT COUNT(*) FROM mch_personnel_account "
                    + "WHERE entity_no='E' AND mch_account_no IS NOT NULL", Integer.class)).isZero();
            var last = json.readTree(sql.queryForList("SELECT detail FROM mch_staff_log WHERE entity_no='E' "
                    + "AND action='PERSONNEL_ACCOUNT_LINKED' ORDER BY id", String.class).getLast());
            assertThat(last.has("previousAccountNo")).isTrue();
            assertThat(last.get("previousAccountNo").asText()).isEqualTo("A");
            assertThat(last.get("accountNo").isNull()).isTrue();
        });
    }
    @Test
    void replacementPreservesOldEmploymentWithoutTouchingSkills() {
        runner().run(context -> {
            var person = create(context, "P");
            String previous = person.get("assignments").get(0).get("assignmentNo").asText();
            String replacement = ASSIGN.replace("TECHNICIAN", "WAITER")
                    .replace("{\"expectedRevision\":0",
                            "{\"assignmentNo\":\"" + previous + "\",\"expectedRevision\":0");
            assign(context, person, 1, replacement, "REPLACE");
            assertThat(sql.queryForObject("SELECT COUNT(*) FROM mch_personnel_store "
                    + "WHERE entity_no='E' AND status='INACTIVE'", Integer.class)).isOne();
            assertThat(sql.queryForObject("SELECT COUNT(*) FROM mch_personnel_skill WHERE entity_no='E'",
                    Integer.class)).isZero();
        });
    }
    @Test
    void suspensionDelegatesAccountDisableAndRetainsFullReasonInStrictAudit() {
        runner().withUserConfiguration(ActualStaff.class).run(context -> {
            var person = create(context, "P");
            String no = person.get("personnelNo").asText();
            call(context, "linkPersonnelAccount", "E", "S", "OWNER", no,
                    req("LinkPersonnelAccountReq", "{\"expectedRevision\":1,\"accountNo\":\"A\"}"), "LINK");
            String reason = "停".repeat(500);
            var result = tree(call(context, "changePersonnelStatus", "E", "S", "OWNER", no,
                    req("ChangePersonnelStatusReq", "{\"expectedRevision\":2,\"status\":\"SUSPENDED\",\"reason\":\""
                            + reason + "\"}"), "STOP"));
            assertThat(sql.queryForObject("SELECT status FROM mch_account WHERE mch_account_no='A'", String.class))
                    .isEqualTo("DISABLED");
            assertThat(result.get("accountDisabled").asBoolean()).isTrue();
            assertThat(sql.queryForObject("SELECT detail FROM mch_staff_log WHERE entity_no='E' "
                    + "AND action='PERSONNEL_STATUS_REASON'", String.class)).isEqualTo(reason);
        });
    }
    @Test
    void samePersonWorksInTwoStoresWithoutDuplicatingStaffIdentity() {
        runner().run(context -> {
            var person = create(context, "P");
            String branch = "{\"expectedRevision\":1,\"storeNo\":\"B\",\"validFrom\":\"2026-01-01T00:00:00Z\","
                    + "\"publicVisible\":false,\"sortOrder\":0,\"positions\":[\"WAITER\"]}";
            call(context, "assignPersonnel", "E", "B", "OWNER", person.get("personnelNo").asText(),
                    req("AssignPersonnelReq", branch), "BRANCH");
            var facts = context.getBean(PersonnelFactsPort.class).getBatch(new PersonnelFactsPort.Query(
                    "MAIN", "E", "B", Set.of(person.get("personnelNo").asText()),
                    Instant.parse("2026-10-22T00:00:00Z")));
            assertThat(facts.getFirst().positionCodes()).containsExactly("WAITER");
            assertThat(sql.queryForObject("SELECT COUNT(*) FROM mch_resource WHERE entity_no='E'", Integer.class))
                    .isZero();
        });
    }
    @Test
    void realAccountDisableCannotBeLostToConcurrentMemberRename() {
        runner().withUserConfiguration(ActualStaff.class).run(context -> {
            var person = create(context, "P");
            String no = person.get("personnelNo").asText();
            call(context, "linkPersonnelAccount", "E", "S", "OWNER", no,
                    req("LinkPersonnelAccountReq", "{\"expectedRevision\":1,\"accountNo\":\"A\"}"), "LINK");
            var staff = context.getBean(MerchantStaffService.class);
            var race = new AccountRace(staff);
            context.getBean(SqlSessionFactory.class).getConfiguration().addInterceptor(race);
            var tokens = context.getBean(MemoryTokenStore.class);
            String token = tokens.issue(TokenStore.SessionData.of(LoginUser.merchant("A", "staff")));
            try {
                call(context, "changePersonnelStatus", "E", "S", "OWNER", no, req("ChangePersonnelStatusReq",
                        "{\"expectedRevision\":2,\"status\":\"SUSPENDED\",\"reason\":\"停用\"}"), "STOP");
            } finally {
                if (race.rename != null) { race.rename.get(10, TimeUnit.SECONDS); }
            }
            assertThat(race.started.get()).isTrue();
            assertThat(sql.queryForObject("SELECT status FROM mch_account WHERE mch_account_no='A'", String.class))
                    .isEqualTo("DISABLED");
            assertThat(tokens.get(token)).isEmpty();
        });
    }
    @Intercepts(@Signature(type = Executor.class, method = "update", args = {MappedStatement.class, Object.class}))
    static class AccountRace implements Interceptor {
        private final MerchantStaffService staff;
        final AtomicBoolean started = new AtomicBoolean();
        CompletableFuture<Void> rename;
        AccountRace(MerchantStaffService staff) { this.staff = staff; }
        @Override
        public Object intercept(Invocation invocation) throws Throwable {
            if (!((MappedStatement) invocation.getArgs()[0]).getId().endsWith("MchAccountMapper.updateById")) {
                return invocation.proceed();
            }
            Object parameter = invocation.getArgs()[1];
            Object entity = parameter instanceof Map<?, ?> map && map.containsKey("et") ? map.get("et") : parameter;
            if (entity instanceof MchAccount account && "DISABLED".equals(account.getStatus())
                    && started.compareAndSet(false, true)) {
                rename = CompletableFuture.runAsync(() -> staff.renameSelf("A", "renamed"));
                try { rename.get(3, TimeUnit.SECONDS); }
                catch (TimeoutException locked) { /* Disable owns the account root; rename must wait for commit. */ }
            }
            return invocation.proceed();
        }
    }
    @TestConfiguration(proxyBeanMethods = false)
    static class ActualStaff {
        @Bean
        MemoryTokenStore tokens() { return new MemoryTokenStore(Duration.ofMinutes(5)); }
        @Bean
        @Primary
        MerchantStaffService actualStaff(MerchantMappers.MchAccountMapper accounts,
                MerchantMappers.MchStoreMapper stores, ai.neargo.shop.merchant.service.impl.StoreRoleGrants roles,
                MerchantMappers.MchRoleMapper definitions, StaffAuditLogger staffLog,
                MemoryTokenStore tokens) {
            return new MerchantStaffServiceImpl(accounts, TokenStores.single(tokens), stores, roles,
                    definitions, staffLog, tokens, mock(OtpStore.class));
        }
    }
    @TestConfiguration(proxyBeanMethods = false)
    @org.springframework.context.annotation.Import({ai.neargo.shop.common.config.ModuleDataSourceRegistrar.class,
            ai.neargo.shop.common.config.PlatformJdbcConfiguration.class})
    @MapperScan("ai.neargo.shop.merchant.mapper")
    static class Mappers {
        @Bean
        RequestIdempotencyPortImpl idempotency(SqlSessionFactory factory, ObjectMapper json) {
            if (!factory.getConfiguration().hasMapper(SysIdempotentMapper.class)) {
                factory.getConfiguration().addMapper(SysIdempotentMapper.class);
            }
            return new RequestIdempotencyPortImpl(new SqlSessionTemplate(factory).getMapper(SysIdempotentMapper.class), json);
        }
    }
}
