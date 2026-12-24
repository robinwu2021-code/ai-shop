package ai.neargo.shop.support;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.event.ContextClosedEvent;
import org.springframework.core.env.MapPropertySource;
import java.nio.charset.StandardCharsets;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.support.EncodedResource;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.test.context.ContextConfigurationAttributes;
import org.springframework.test.context.ContextCustomizer;
import org.springframework.test.context.ContextCustomizerFactory;
import org.springframework.test.context.MergedContextConfiguration;

/**
 * 本机测试库可选 MySQL：设了 {@code SHOP_TEST_DB=mysql} 时，每个 Spring 测试上下文在测试专用 MySQL
 * （{@code backend/scripts/test-mysql.sh up}，默认 127.0.0.1:3499）里建两个独立库 —— 主库与平台服务库 ——
 * 跑 MySQL 版建表脚本（{@code gen-mysql-test-schema.py} 从 H2 版转换），上下文关闭时删掉。
 *
 * <p>没设时什么都不做，仍走 H2（{@link IsolatedH2ContextCustomizerFactory}）。进销存库、任务库有各自的 H2 迁移，
 * 这一版先留在 H2：它们是独立数据源，与主库混用不冲突。
 *
 * <p>为什么选 MySQL：H2 的 MODE=MySQL 只是近似 —— 方言、锁、检查约束、JSON 函数、MyBatis 的 databaseId 分支都会和线上分叉，
 * 而只能在 MySQL 上跑的集成测试在 H2 下要么跳过要么红。测试专用实例放内存盘、关掉逐次落盘，建 600 多张表约 1 秒。
 */
public final class MysqlTestDatabaseContextCustomizerFactory implements ContextCustomizerFactory {

    static final String SWITCH = "SHOP_TEST_DB";
    static final String MEMBER_SWITCH = "SHOP_TEST_MEMBER_DB";
    private static final String MEMBER_HANDLE = "shop.modules.member-marketing.datasource";
    /** application-h2db.yml 给所有测试绑的默认句柄：与主库同库，不算测试自己绑过 */
    private static final String MEMBER_DEFAULT_HANDLE = "member";
    static final String TRADE_SWITCH = "SHOP_TEST_TRADE_DB";
    /** 测试类自己要交易库按设计结构单独建时设它（{@code @TestPropertySource(properties = "shop.test.trade-db=separate")}） */
    static final String TRADE_PROPERTY = "shop.test.trade-db";
    private static final String TRADE_HANDLE = "shop.modules.trade.datasource";

    @Override
    public ContextCustomizer createContextCustomizer(Class<?> testClass, List<ContextConfigurationAttributes> attrs) {
        return "mysql".equalsIgnoreCase(System.getenv(SWITCH)) ? new MysqlCustomizer() : null;
    }

    private static String env(String name, String fallback) {
        String v = System.getenv(name);
        return v == null || v.isBlank() ? fallback : v;
    }

    private static final class MysqlCustomizer implements ContextCustomizer {

        private final String server = env("SHOP_TEST_MYSQL_URL", "jdbc:mysql://127.0.0.1:" + env("SHOP_TEST_MYSQL_PORT", "3499"));
        private final String user = env("SHOP_TEST_MYSQL_USER", "root");
        private final String password = env("SHOP_TEST_MYSQL_PASSWORD", "shoptest");

        @Override
        public void customizeContext(ConfigurableApplicationContext context, MergedContextConfiguration configuration) {
            String db = "shopt_" + UUID.randomUUID().toString().replace("-", "").substring(0, 16);
            String svc = db + "_svc";
            create(db, "schema-mysql-test.sql");
            create(svc, "schema-service-mysql-test.sql");
            Map<String, Object> props = new LinkedHashMap<>();
            props.put("spring.datasource.url", url(db));
            props.put("spring.datasource.username", user);
            props.put("spring.datasource.password", password);
            props.put("spring.datasource.driver-class-name", "com.mysql.cj.jdbc.Driver");
            props.put("spring.sql.init.mode", "never");
            props.put("shop.datasources.service.url", url(svc));
            props.put("shop.datasources.service.username", user);
            props.put("shop.datasources.service.password", password);
            props.put("shop.datasources.service.driver-class-name", "com.mysql.cj.jdbc.Driver");
            // SHOP_TEST_MEMBER_DB=separate：会员营销句柄绑到第三个库（同一份建表脚本），跑真 MySQL 双库；
            // 测试自己已绑了会员营销句柄的不覆盖
            String member = "separate".equalsIgnoreCase(System.getenv(MEMBER_SWITCH))
                    && MEMBER_DEFAULT_HANDLE.equals(context.getEnvironment().getProperty(MEMBER_HANDLE))
                    ? db + "_mm" : null;
            if (member != null) {
                create(member, "schema-mysql-test.sql");
                props.put(MEMBER_HANDLE, "mmtest");
                props.put("shop.datasources.mmtest.url", url(member));
                props.put("shop.datasources.mmtest.username", user);
                props.put("shop.datasources.mmtest.password", password);
                props.put("shop.datasources.mmtest.driver-class-name", "com.mysql.cj.jdbc.Driver");
            }
            // SHOP_TEST_TRADE_DB=separate 或 shop.test.trade-db=separate：交易句柄绑到按设计 DDL（05-n_trade.sql）建的独立库，
            // 生成的 store.mapper 交易组随之装配（TDD-交易域旧库配置清理 R5-2 / C4）；库名放进 shop.test.trade-db.schema
            String trade = ("separate".equalsIgnoreCase(System.getenv(TRADE_SWITCH))
                    || "separate".equalsIgnoreCase(context.getEnvironment().getProperty(TRADE_PROPERTY)))
                    && !context.getEnvironment().containsProperty(TRADE_HANDLE) ? db + "_trade" : null;
            if (trade != null) {
                create(trade, "schema-trade-design-mysql-test.sql");
                props.put(TRADE_HANDLE, "tradetest");
                props.put("shop.datasources.tradetest.url", url(trade));
                props.put("shop.datasources.tradetest.username", user);
                props.put("shop.datasources.tradetest.password", password);
                props.put("shop.datasources.tradetest.driver-class-name", "com.mysql.cj.jdbc.Driver");
                props.put("shop.store.mappers.trade.enabled", "true");
                props.put(TRADE_PROPERTY + ".schema", trade);
            }
            context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("context-owned-mysql-databases", props));
            context.addApplicationListener(event -> {
                if (event instanceof ContextClosedEvent closed && closed.getApplicationContext() == context) {
                    drop(db);
                    drop(svc);
                    if (member != null) drop(member);
                    if (trade != null) drop(trade);
                }
            });
        }

        /** 会话时区跟随 JVM：库里的 NOW() 与 Java 的 LocalDateTime.now() 要是同一个钟 */
        private String url(String db) {
            return server + "/" + db + "?useSSL=false&allowPublicKeyRetrieval=true&characterEncoding=UTF-8"
                    + "&connectionTimeZone=LOCAL&forceConnectionTimeZoneToSession=true&rewriteBatchedStatements=true";
        }

        private void create(String db, String script) {
            try (Connection admin = DriverManager.getConnection(url(""), user, password);
                 Statement st = admin.createStatement()) {
                st.execute("CREATE DATABASE `" + db + "` CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci");
            } catch (SQLException e) {
                throw new IllegalStateException("建测试库失败（测试专用 MySQL 起了吗？backend/scripts/test-mysql.sh up）：" + e.getMessage(), e);
            }
            try (Connection c = DriverManager.getConnection(url(db), user, password)) {
                // 脚本用 $$ 分隔（触发器与存储过程体里有分号）
                ScriptUtils.executeSqlScript(c, new EncodedResource(new ClassPathResource(script), StandardCharsets.UTF_8),
                        false, false, "--", "$$", "/*", "*/");
            } catch (SQLException e) {
                throw new IllegalStateException("在 " + db + " 上跑 " + script + " 失败：" + e.getMessage(), e);
            }
        }

        private void drop(String db) {
            try (Connection admin = DriverManager.getConnection(url(""), user, password);
                 Statement st = admin.createStatement()) {
                st.execute("DROP DATABASE IF EXISTS `" + db + "`");
            } catch (SQLException ignored) {
                // 关闭阶段删不掉就留着：test-mysql.sh reset 会清
            }
        }

        // 库名只在加载上下文时分配，不进上下文缓存键（与 H2 隔离同一做法）
        @Override public boolean equals(Object other) { return other instanceof MysqlCustomizer; }
        @Override public int hashCode() { return MysqlCustomizer.class.hashCode(); }
    }
}
