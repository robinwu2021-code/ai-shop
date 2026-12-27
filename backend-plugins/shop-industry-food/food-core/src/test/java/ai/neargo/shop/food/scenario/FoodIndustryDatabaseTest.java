package ai.neargo.shop.food.scenario;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.common.AuditMetaObjectHandler;
import ai.neargo.shop.common.config.IndustryTableMapper;
import ai.neargo.shop.common.config.ModuleDataSourceRegistrar;
import ai.neargo.shop.common.config.PrimaryPersistenceConfiguration;
import ai.neargo.shop.food.config.FoodIndustryTables;
import ai.neargo.shop.food.config.FoodPersistenceConfiguration;
import ai.neargo.shop.food.config.FoodProperties;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.food.mapper.DiningChannelMappers;
import ai.neargo.shop.food.mapper.DiningDeliveryMapper;
import ai.neargo.shop.food.mapper.FoodIndustryOperationsMapper;
import ai.neargo.shop.food.mapper.FoodKdsMapper;
import ai.neargo.shop.food.mapper.FoodMappers;
import ai.neargo.shop.food.mapper.FoodStationRuntimeMapper;
import ai.neargo.shop.food.mapper.ServiceEntitlementMapper;

import org.apache.ibatis.mapping.MappedStatement;
import org.apache.ibatis.session.SqlSessionFactory;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.stream.Collectors;
import javax.sql.DataSource;

/**
 * 新库测试（TDD-餐饮域迁移新库 P1，AC1、AC4、AC5）：行业句柄绑到按 {@code db/n_industry/V1、V2} 新建的一次性库，
 * 交易句柄留在主库（P2 前）。主库按餐饮旧迁移建表后删掉行业句柄负责的表，走错句柄的访问会直接报表不存在。
 */
@EnabledIfEnvironmentVariable(named = "FOOD_TEST_DISPOSABLE", matches = "true")
class FoodIndustryDatabaseTest {

    @Test
    void industryMappersResolveOnTheNewIndustryDatabaseAndPrimaryNoLongerHoldsThem() throws Exception {
        String url = System.getenv("FOOD_TEST_JDBC_URL");
        assertThat(url).matches("jdbc:mysql://127\\.0\\.0\\.1:[0-9]+/(?:mysql|information_schema)");
        String user = System.getenv().getOrDefault("FOOD_TEST_DB_USER", "root");
        String password = System.getenv().getOrDefault("FOOD_TEST_DB_PASSWORD", "");
        String base = url.substring(0, url.lastIndexOf('/') + 1);
        String primary = "food_ind_it_" + UUID.randomUUID().toString().replace("-", "");
        String industry = primary + "_industry";
        var admin = new JdbcTemplate(new DriverManagerDataSource(url, user, password));
        try {
            admin.execute("CREATE DATABASE " + primary);
            admin.execute("CREATE DATABASE " + industry);
            var primarySource = new DriverManagerDataSource(base + primary, user, password);
            var industrySource = new DriverManagerDataSource(base + industry, user, password);
            new ResourceDatabasePopulator(new ClassPathResource("food-primary-fixture.sql"))
                    .execute(primarySource);
            Flyway.configure().dataSource(primarySource).table("fnb_flyway_history")
                    .locations("classpath:db/industry/food").baselineOnMigrate(true)
                    .baselineVersion("0").load().migrate();
            var primarySql = new JdbcTemplate(primarySource);
            for (String table : FoodIndustryTables.NAMES) primarySql.execute("DROP TABLE IF EXISTS " + table);
            for (String table : FoodIndustryTables.retired())
                primarySql.execute("DROP TABLE IF EXISTS " + table);
            new ResourceDatabasePopulator(
                            new ClassPathResource("db/n_industry/V1__industry_design.sql"),
                            new ClassPathResource("db/n_industry/V2__industry_supplement.sql"),
                            new ClassPathResource("db/n_industry/V3__order_tables.sql"),
                            new ClassPathResource("db/n_industry/V4__order_exception.sql"),
                            new ClassPathResource("db/n_industry/V5__order_batch_stock.sql"),
                            new ClassPathResource("db/n_industry/V6__day_close.sql"),
                        new ClassPathResource("db/n_industry/V7__recipe.sql"),
                        new ClassPathResource("db/n_industry/V8__line_portion_and_gift.sql"),
                        new ClassPathResource("db/n_industry/V9__queue_short_no.sql"),
                        new ClassPathResource("db/n_industry/V11__reservation_preorder.sql"),
                        new ClassPathResource("db/n_industry/V12__fee_source_binding.sql"),
                        new ClassPathResource("db/n_industry/V13__delivery_and_channel.sql"))
                    .execute(industrySource);

            new ApplicationContextRunner()
                    .withUserConfiguration(PersistenceOnly.class)
                    .withBean(FoodProperties.class,
                            () -> new FoodProperties(true, FoodProperties.Deployment.STANDALONE))
                    .withBean(AuditMetaObjectHandler.class)
                    .withPropertyValues(
                            "shop.food.enabled=true",
                            "shop.food.delivery.enabled=true",
                            "shop.food.channel.enabled=true",
                            "spring.datasource.url=" + base + primary,
                            "spring.datasource.username=" + user,
                            "spring.datasource.password=" + password,
                            "shop.modules.industry.datasource=foodIndustryTest",
                            "shop.datasources.foodIndustryTest.url=" + base + industry,
                            "shop.datasources.foodIndustryTest.username=" + user,
                            "shop.datasources.foodIndustryTest.password=" + password)
                    .run(context -> {
                        assertThat(context).hasNotFailed();
                        // 行业句柄下的每个注解 Mapper 都能在行业库上查询；主库里已经没有这些表。
                        for (var type : List.of(DiningDeliveryMapper.class,
                                DiningChannelMappers.ChannelOrderSourceMapper.class,
                                DiningChannelMappers.ChannelImportGuardMapper.class,
                                DiningChannelMappers.ChannelPartyMapper.class)) {
                            assertThat(context.getBean(type).selectList(null)).as(type.getSimpleName()).isEmpty();
                        }
                        var industryMappers = Arrays.stream(FoodMappers.class.getDeclaredClasses())
                                .filter(IndustryTableMapper.class::isAssignableFrom)
                                .toList();
                        assertThat(industryMappers).isNotEmpty();
                        for (var type : industryMappers) {
                            var mapper = (IndustryTableMapper<?>) context.getBean(type);
                            // selectList 会按实体的全部字段取列：列名对不上会直接报错。
                            assertThat(mapper.selectList(null)).as(type.getSimpleName()).isEmpty();
                        }
                        assertThat(primarySql.queryForObject(
                                        "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=?"
                                                + " AND table_name='fnb_table'",
                                        Integer.class,
                                        primary))
                                .isZero();
                        // 注解 Mapper 的自定义语句（不止 selectList）：在行业库上 PREPARE，表名、列名对不上即报错。
                        assertAnnotatedStatementsPrepare(
                                context.getBean(ModuleDataSources.INDUSTRY_SQL_SESSION_FACTORY, SqlSessionFactory.class),
                                industryMappers.stream().map(Class::getName).collect(Collectors.toSet()),
                                industrySource);
                    });
            // 行业句柄上的 JDBC Mapper：逐个方法在行业库上真跑一遍（事务内、最后回滚）。
            assertJdbcMappersRun(industrySource);
        } finally {
            admin.execute("DROP DATABASE IF EXISTS " + industry);
            admin.execute("DROP DATABASE IF EXISTS " + primary);
        }
    }

    /** 不认识的参数一律给空：动态 SQL 的 if 判空，foreach 遇到空会报错，按「未展开」计。 */
    private static final class NullParams extends HashMap<String, Object> {
        @Override public boolean containsKey(Object key) { return true; }
    }

    private static void assertAnnotatedStatementsPrepare(
            SqlSessionFactory factory, Set<String> namespaces, DataSource industry) throws SQLException {
        var failures = new ArrayList<String>();
        var unexpanded = new TreeSet<String>();
        int prepared = 0;
        var seen = new TreeSet<String>();
        try (Connection connection = industry.getConnection(); Statement statement = connection.createStatement()) {
            for (Object entry : factory.getConfiguration().getMappedStatements()) {
                if (!(entry instanceof MappedStatement ms) || !seen.add(ms.getId())) continue;
                String id = ms.getId();
                if (!namespaces.contains(id.substring(0, id.lastIndexOf('.')))) continue;
                String sql;
                try {
                    sql = ms.getBoundSql(new NullParams()).getSql();
                } catch (RuntimeException notExpandable) {
                    unexpanded.add(id);
                    continue;
                }
                // 通用 update(实体, 条件) 没有实体就展开成没有 SET 的 UPDATE，不是语句本身的问题。
                if (sql.matches("(?is)\\s*UPDATE\\b.*") && !sql.matches("(?is).*\\bSET\\b.*")) {
                    unexpanded.add(id);
                    continue;
                }
                try {
                    statement.execute("PREPARE food_probe FROM '" + sql.replace("\\", "\\\\").replace("'", "''") + "'");
                    statement.execute("DEALLOCATE PREPARE food_probe");
                    prepared++;
                } catch (SQLException e) {
                    failures.add(id + " -> " + e.getMessage());
                }
            }
        }
        assertThat(failures).as("industry statements that do not prepare on n_industry").isEmpty();
        assertThat(prepared).as("prepared statements (unexpanded: %s)", unexpanded).isPositive();
    }

    /** 记录行业库上执行过的 SQL，按方法归账。 */
    private static final class Recorder {
        final List<String> sql = new ArrayList<>();

        DataSource wrap(DataSource source) {
            return (DataSource) Proxy.newProxyInstance(
                    Recorder.class.getClassLoader(), new Class<?>[] {DataSource.class}, (proxy, method, args) -> {
                        Object result = invoke(source, method, args);
                        return result instanceof Connection connection ? connection(connection) : result;
                    });
        }

        private Connection connection(Connection target) {
            return (Connection) Proxy.newProxyInstance(
                    Recorder.class.getClassLoader(), new Class<?>[] {Connection.class}, (proxy, method, args) -> {
                        String name = method.getName();
                        if ((name.equals("prepareStatement") || name.equals("prepareCall"))
                                && args != null && args[0] instanceof String text) sql.add(text);
                        Object result = invoke(target, method, args);
                        return result instanceof Statement statement && name.equals("createStatement")
                                ? statement(statement) : result;
                    });
        }

        private Statement statement(Statement target) {
            InvocationHandler handler = (proxy, method, args) -> {
                if (method.getName().startsWith("execute") || method.getName().equals("addBatch")) {
                    if (args != null && args.length > 0 && args[0] instanceof String text) sql.add(text);
                }
                return invoke(target, method, args);
            };
            return (Statement) Proxy.newProxyInstance(
                    Recorder.class.getClassLoader(), new Class<?>[] {Statement.class}, handler);
        }

        private static Object invoke(Object target, Method method, Object[] args) throws Throwable {
            try {
                return method.invoke(target, args);
            } catch (InvocationTargetException e) {
                throw e.getCause();
            }
        }
    }

    private static void assertJdbcMappersRun(DataSource industry) throws Exception {
        var single = new SingleConnectionDataSource(industry.getConnection(), true);
        var recorder = new Recorder();
        DataSource source = recorder.wrap(single);
        var template = new JdbcTemplate(source);
        Map<String, Object> mappers = new LinkedHashMap<>();
        mappers.put("FoodIndustryOperationsMapper", new FoodIndustryOperationsMapper(source));
        mappers.put("ServiceEntitlementMapper", new ServiceEntitlementMapper(source));
        mappers.put("FoodStationRuntimeMapper", new FoodStationRuntimeMapper(template));
        mappers.put("FoodKdsMapper", new FoodKdsMapper(template));
        var failures = new ArrayList<String>();
        var silent = new TreeSet<String>();
        int executed = 0;
        Connection connection = single.getConnection();
        connection.setAutoCommit(false);
        try {
            for (var mapper : mappers.entrySet()) {
                for (Method method : mapper.getValue().getClass().getDeclaredMethods()) {
                    if (!Modifier.isPublic(method.getModifiers()) || Modifier.isStatic(method.getModifiers())
                            || method.isSynthetic()) continue;
                    String name = mapper.getKey() + "#" + method.getName();
                    int before = recorder.sql.size();
                    Object[] args = Arrays.stream(method.getParameterTypes())
                            .map(FoodIndustryDatabaseTest::placeholder).toArray();
                    try {
                        method.invoke(mapper.getValue(), args);
                    } catch (InvocationTargetException e) {
                        SQLException grammar = grammarError(e.getCause());
                        if (grammar != null)
                            failures.add(name + " -> " + grammar.getSQLState() + " " + grammar.getMessage());
                    }
                    if (recorder.sql.size() == before) silent.add(name);
                    else executed++;
                }
            }
        } finally {
            connection.rollback();
            single.destroy();
        }
        assertThat(failures).as("industry JDBC statements that fail on n_industry").isEmpty();
        assertThat(executed).as("JDBC mapper methods that reached the database (silent: %s)", silent).isPositive();
    }

    /** 42xxx：表或列不存在、语法错。数据类错误（非法 JSON、约束冲突）不算。 */
    private static SQLException grammarError(Throwable failure) {
        for (Throwable t = failure; t != null; t = t.getCause()) {
            if (t instanceof SQLException sql && sql.getSQLState() != null && sql.getSQLState().startsWith("42"))
                return sql;
        }
        return null;
    }

    private static Object placeholder(Class<?> type) {
        if (type == String.class) return "X";
        if (type == int.class || type == Integer.class) return 1;
        if (type == long.class || type == Long.class) return 1L;
        if (type == boolean.class || type == Boolean.class) return false;
        if (type == BigDecimal.class) return BigDecimal.ONE;
        if (type == LocalDate.class) return LocalDate.of(2026, 1, 1);
        if (type == LocalDateTime.class) return LocalDateTime.of(2026, 1, 1, 0, 0);
        if (type == Instant.class) return Instant.parse("2026-01-01T00:00:00Z");
        if (List.class.isAssignableFrom(type) || type == Collection.class) return List.of("X");
        if (Set.class.isAssignableFrom(type)) return Set.of("X");
        if (Map.class.isAssignableFrom(type)) return Map.of();
        if (type.isRecord()) {
            var components = type.getRecordComponents();
            var types = Arrays.stream(components).map(c -> c.getType()).toArray(Class<?>[]::new);
            try {
                return type.getDeclaredConstructor(types).newInstance(
                        Arrays.stream(types).map(FoodIndustryDatabaseTest::placeholder).toArray());
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException(e);
            }
        }
        if (type.isEnum()) return type.getEnumConstants()[0];
        return null;
    }

    @Configuration(proxyBeanMethods = false)
    @Import({PrimaryPersistenceConfiguration.class, ModuleDataSourceRegistrar.class,
            FoodPersistenceConfiguration.class})
    static class PersistenceOnly {}
}
