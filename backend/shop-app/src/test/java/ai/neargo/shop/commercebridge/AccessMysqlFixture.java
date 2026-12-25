package ai.neargo.shop.commercebridge;

import static org.junit.jupiter.api.Assertions.*;

import ai.neargo.auth.store.*;
import ai.neargo.shop.auth.*;
import ai.neargo.shop.auth.store.DbTokenStore;
import ai.neargo.shop.common.AuditMetaObjectHandler;
import ai.neargo.shop.community.mapper.CommunityMappers.*;
import ai.neargo.shop.config.SessionProfiles;
import ai.neargo.shop.merchant.auth.MerchantIdentityLoader;
import ai.neargo.shop.merchant.mapper.MerchantMappers.*;
import ai.neargo.shop.merchant.paymerchant.mapper.PayMerchantMappers.MchPaymentMapper;
import ai.neargo.shop.merchant.plan.mapper.PlanMappers.EntityPlanMapper;
import ai.neargo.shop.merchant.plan.mapper.PlanMappers.PlanDefMapper;
import ai.neargo.shop.user.mapper.UserMappers.UserMapper;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.config.GlobalConfig;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;

import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.*;

import java.nio.charset.StandardCharsets;
import java.time.*;
import ai.neargo.shop.support.MysqlStoreRoleFixture;
import java.util.*;
import java.util.regex.Pattern;

final class AccessMysqlFixture implements AutoCloseable {
    final String schema;
    private final boolean preserveSchema;
    final javax.sql.DataSource ds;
    final JdbcTemplate admin, jdbc;
    final DataSourceTransactionManager manager;
    final SessionDao dao;
    final LoginLogWriter audit;
    final CompositeIdentityLoader<LoginUser> loader;
    /** 商家登录人（TDD-商家端独立登录与员工帐号）：老板 U 是全局登录人 {@code login_no='U'}，不是会员帐号 */
    final ai.neargo.shop.merchant.service.MerchantLoginService logins;
    final SqlSessionTemplate mybatis;
    final AuthCache<String, DbTokenStore.CachedSession> sc;
    final AuthCache<String, LoginUser> ic;
    final Clock clock;
    final DbTokenStore store;

    AccessMysqlFixture() throws Exception {
        this(Clock.fixed(Instant.parse("2026-10-01T00:00:00Z"), ZoneId.of("Asia/Shanghai")));
    }

    AccessMysqlFixture(Clock clock) throws Exception { this(clock, java.util.function.UnaryOperator.identity()); }

    AccessMysqlFixture(Clock clock, java.util.function.UnaryOperator<javax.sql.DataSource> wrapper) throws Exception {
        this(clock, wrapper, null, false);
    }

    /** Test launchers may reopen only their explicitly named disposable schema after process restart. */
    AccessMysqlFixture(Clock clock, java.util.function.UnaryOperator<javax.sql.DataSource> wrapper,
            String existingSchema, boolean preserveSchema) throws Exception {
        this.clock = clock;
        if (existingSchema != null && !existingSchema.matches("commerce_test_[0-9a-f]{32}"))
            throw new IllegalArgumentException("Only a disposable commerce_test schema may be reopened");
        this.schema = existingSchema == null ? "commerce_test_" + UUID.randomUUID().toString().replace("-", "") : existingSchema;
        this.preserveSchema = preserveSchema;
        String url = System.getenv("COMMERCE_MYSQL_URL"),
                user = System.getenv("COMMERCE_MYSQL_USER"),
                password = System.getenv("COMMERCE_MYSQL_PASSWORD");
        assertTrue(url.matches("jdbc:mysql://127\\.0\\.0\\.1:[0-9]+/\\?.*"));
        admin = new JdbcTemplate(new DriverManagerDataSource(url, user, password));
        if (existingSchema == null) admin.execute("CREATE DATABASE " + schema);
        ds = wrapper.apply(new DriverManagerDataSource(url.replace("/?", "/" + schema + "?"), user, password));
        jdbc = new JdbcTemplate(ds);
        manager = new DataSourceTransactionManager(ds);
        if (existingSchema == null) {
            var ddl =
                    new ClassPathResource("schema-test.sql").getContentAsString(StandardCharsets.UTF_8);
            for (String table :
                    List.of(
                            "cmt_community",
                            "cmt_pickup_point",
                            "mch_session",
                            "mch_login_log",
                            "mch_account",
                            "usr_account",
                            "mch_entity",
                            "mch_qualification",
                            "mch_payment_merchant",
                            "sys_audit_log",
                            "mch_entity_apply",
                            "mch_entity_plan",
                            "sys_merchant_plan_def",
                            "mch_store",
                            "mch_store_role",
                            "mch_role", "ops_session", "sys_ops_staff", "sys_role", "sys_role_point", "sys_function_point",
                            "sys_role_member")) {
                var m =
                        Pattern.compile("(?s)CREATE TABLE IF NOT EXISTS " + table + "\\s*\\(.*?\n\\);")
                                .matcher(ddl);
                assertTrue(m.find(), table);
                // Start the two ownership columns at their pre-V647 shape, then exercise
                // the real migration below, including its generated unique claim fences.
                jdbc.execute(m.group().replaceAll("(?m)^.*ownership_change_no[^\\n]*\\n", ""));
            }
            new org.springframework.jdbc.datasource.init.ResourceDatabasePopulator(
                    new ClassPathResource("db/migration/V647__store_entity_claim.sql")).execute(ds);
            businessState(jdbc);
            MysqlStoreRoleFixture.install(jdbc);
            // The legacy schema snapshot predates the login binding in n_base.
            if (!ddl.contains("owner_login_no")) {
                jdbc.execute("ALTER TABLE mch_entity ADD COLUMN owner_login_no VARCHAR(64) DEFAULT NULL");
            }
            MysqlStoreRoleFixture.installTables(jdbc, "ops_staff");   // 运营账号（原 sys_ops_staff，平台换表 I）
            MysqlStoreRoleFixture.installTables(jdbc, "mch_login", "mch_login_credential");
            // 端权益授权（平台商城写入）与建分店防重
            MysqlStoreRoleFixture.installTables(jdbc, "commerce_event_inbox");
            grantTables(jdbc);
            jdbc.update("INSERT INTO mch_login(login_no,origin,status) VALUES ('U','SIGNUP','ACTIVE')");
            jdbc.update(
                    "INSERT INTO usr_account(user_no,created_at,updated_at) VALUES ('U',NOW(),NOW())");
            jdbc.update(
                    "INSERT INTO"
                        + " mch_account(mch_account_no,login_no,entity_no,is_owner,created_at,updated_at)"
                        + " VALUES ('MA','U','M',1,NOW(),NOW())");
            jdbc.update(
                    "INSERT INTO mch_entity(entity_no,name,created_at,updated_at) VALUES"
                            + " ('M','merchant',NOW(),NOW())");
            jdbc.update(
                    "INSERT INTO"
                        + " mch_store(entity_no,store_no,name,commerce_model,business_type_code,created_at,updated_at)"
                        + " VALUES ('M','S','store','STORE_V1','RETAIL',NOW(),NOW())");
        }
        var cfg = new MybatisConfiguration();
        var factory = new MybatisSqlSessionFactoryBean();
        factory.setConfiguration(cfg);
        var plugin = new com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor();
        plugin.addInnerInterceptor(
                new com.baomidou.mybatisplus.extension.plugins.inner
                        .OptimisticLockerInnerInterceptor());
        factory.setPlugins(plugin);
        factory.setGlobalConfig(
                new GlobalConfig().setMetaObjectHandler(new AuditMetaObjectHandler()));
        factory.setDataSource(ds);
        mybatis = new SqlSessionTemplate(factory.getObject());
        for (var type :
                List.of(
                        CommunityMapper.class,
                        PickupPointMapper.class,
                        UserMapper.class,
                        MchAccountMapper.class,
                        MchLoginMapper.class,
                        MchLoginCredentialMapper.class,
                        MchEntityMapper.class,
                        QualificationMapper.class,
                        MchPaymentMapper.class,
                        ai.neargo.shop.platform.mapper.PlatformMappers.AuditLogMapper.class,
                        EntityPlanMapper.class,
                        PlanDefMapper.class,
                        ai.neargo.shop.platform.mapper.PlatformMappers.MerchantApplyMapper.class,
                        MchStoreMapper.class,
                        MchRoleMapper.class,
                        ai.neargo.shop.platform.mapper.PlatformMappers.StaffMapper.class,
                        ai.neargo.shop.platform.perm.mapper.PermMappers.RoleMapper.class,
                        ai.neargo.shop.platform.perm.mapper.PermMappers.RolePointMapper.class,
                        ai.neargo.shop.platform.perm.mapper.PermMappers.FunctionPointMapper.class,
                        ai.neargo.shop.platform.perm.mapper.PermMappers.RoleMemberMapper.class)) cfg.addMapper(type);
        logins = new ai.neargo.shop.merchant.service.impl.MerchantLoginServiceImpl(mybatis.getMapper(MchLoginMapper.class),
                mybatis.getMapper(MchLoginCredentialMapper.class), new ai.neargo.shop.auth.PasswordHasher());
        loader =
                new CompositeIdentityLoader<>(
                        new MerchantIdentityLoader(mybatis.getMapper(MchAccountMapper.class)),
                        new ai.neargo.shop.merchant.auth.MerchantOwnerIdentityLoader(logins));
        var profile = SessionProfiles.MERCHANT;
        dao = new SessionDao(JdbcClient.create(ds), profile);
        sc =
                new AuthCache<>(
                        schema + "s",
                        String.class,
                        DbTokenStore.CachedSession.class,
                        Duration.ofMinutes(10),
                        100);
        ic =
                new AuthCache<>(
                        schema + "i", String.class, LoginUser.class, Duration.ofMinutes(10), 100);
        audit = new LoginLogWriter(new LoginLogDao(JdbcClient.create(ds), profile), profile);
        store = new DbTokenStore(Realm.MERCHANT, profile, dao, loader, sc, ic, audit, clock);
    }

    /** The grant tables as production has them: the design, then both later migrations. */
    static void grantTables(JdbcTemplate jdbc) throws java.io.IOException {
        var grants = java.util.regex.Pattern.compile("(?s)CREATE TABLE[^;]*?mch_store_end_grant.*?;").matcher(
                new ClassPathResource("db/n_base/V1__platform_design.sql")
                        .getContentAsString(java.nio.charset.StandardCharsets.UTF_8));
        if (!grants.find()) throw new IllegalStateException("Missing design of mch_store_end_grant");
        jdbc.execute(grants.group());
        new org.springframework.jdbc.datasource.init.ResourceDatabasePopulator(
                new ClassPathResource("db/n_base/V3__mall_end_activation.sql"),
                new ClassPathResource("db/n_base/V4__store_end_grant_revision.sql")).execute(jdbc.getDataSource());
    }

    static void businessState(JdbcTemplate jdbc) {
        // schema-test.sql 的 mch_store 停在旧形状；补上 MchStore 实体已映射的营业状态与对外电话列（与 schema-platform-test.sql 一致）
        jdbc.execute("ALTER TABLE mch_store ADD COLUMN business_state varchar(8) NOT NULL DEFAULT 'OPEN',"
                + " ADD COLUMN pause_reason varchar(16) NULL, ADD COLUMN paused_at datetime(3) NULL,"
                + " ADD COLUMN offline_violation_no varchar(64) NULL, ADD COLUMN public_phone varchar(32) NULL,"
                + " ADD COLUMN accepting_orders tinyint GENERATED ALWAYS AS (CASE WHEN status = 'ACTIVE'"
                + " AND business_state = 'OPEN' AND offline_violation_no IS NULL AND COALESCE(plan_suspended, 0) = 0"
                + " AND COALESCE(deleted, 0) = 0 THEN 1 ELSE 0 END)");
    }

    /** What platstore writes into the host once a right is bought, changed or withdrawn. */
    void grant(String code, String end, String client, long revision,
            ai.neargo.commerce.api.subscription.AccessSegment... segments) {
        var withdrawn = segments.length == 0 ? Set.of("free", "paid") : Set.<String>of();
        new ai.neargo.commerce.persistence.platform.JdbcPlatformEndGrantStore(ds).applyAll(
                new ai.neargo.commerce.api.common.StoreRef("MAIN", "S"),
                List.of(new ai.neargo.commerce.persistence.platform.JdbcPlatformEndGrantStore.Task(
                        code + "-" + revision,
                        new ai.neargo.commerce.persistence.platform.JdbcPlatformEndGrantStore.Change("S", code, end,
                                client, "op-" + revision, clock.millis(), revision, "U", "TEST", withdrawn,
                                List.of(segments)))));
    }

    /** The permanent rights of the free plan. */
    void grantFree(long revision) {
        Map.of("END_BIZ_APP", "BIZ_APP", "END_APP_POS", "APP_POS").forEach((code, end) ->
                grant(code, end, end.equals("BIZ_APP") ? "biz-app" : "pos-app", revision,
                        new ai.neargo.commerce.api.subscription.AccessSegment("free", code,
                                Instant.ofEpochMilli(clock.millis()), null)));
    }

    public void close() {
        audit.close();
        sc.close();
        ic.close();
        if (!preserveSchema) admin.execute("DROP DATABASE " + schema);
    }
}
