package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;

/**
 * 代码-14：正式的分库形态。会员营销库、交易库各自从空库按正式迁移（{@code db/n_member}、{@code db/n_trade}）建起，
 * 主库里归这两个库的表全删掉，再走父类那一套领券、下单、取消、退款：谁拿错库，当场报缺表。
 * 需要 {@code SHOP_TEST_DB=mysql} 与 backend/scripts/test-mysql.sh up。
 */
@Import(MemberMarketingWithoutLegacyTablesTest.Readiness.class)
@TestPropertySource(properties = {"shop.member-marketing.flyway.enabled=true", "shop.trade.flyway.enabled=true"})
@EnabledIfEnvironmentVariable(named = "SHOP_TEST_DB", matches = "(?i)mysql")
class MemberMarketingSplitDatabaseMysqlTest extends MemberMarketingWithoutLegacyTablesTest {

    private static final String SUFFIX = UUID.randomUUID().toString().replace("-", "").substring(0, 12);
    private static final String MEMBER = "shopt_c14m_" + SUFFIX;
    private static final String TRADE = "shopt_c14t_" + SUFFIX;

    @DynamicPropertySource
    static void split(DynamicPropertyRegistry registry) {
        for (String name : List.of(MEMBER, TRADE)) {
            server().execute("CREATE DATABASE " + name + " CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci");
            registry.add("shop.datasources." + handle(name) + ".url", () -> url(name));
            registry.add("shop.datasources." + handle(name) + ".username", () -> env("SHOP_TEST_MYSQL_USER", "root"));
            registry.add("shop.datasources." + handle(name) + ".password",
                    () -> env("SHOP_TEST_MYSQL_PASSWORD", "shoptest"));
            registry.add("shop.datasources." + handle(name) + ".driver-class-name", () -> "com.mysql.cj.jdbc.Driver");
        }
        registry.add("shop.modules.member-marketing.datasource", () -> handle(MEMBER));
        registry.add("shop.modules.trade.datasource", () -> handle(TRADE));
        registry.add("shop.modules.product.datasource", () -> handle(TRADE));
    }

    @AfterAll
    static void dropDatabases() {
        for (String name : List.of(MEMBER, TRADE)) server().execute("DROP DATABASE IF EXISTS " + name);
    }

    /** 库已经是正式结构；只要主库里没有别人的表 */
    @Override
    void likeTheLiveDatabase() {
        for (JdbcTemplate owner : List.of(member, trade)) {
            for (String table : tables(owner)) db.execute("DROP TABLE IF EXISTS `" + table + "`");
        }
    }

    @Test
    void databasesAreBuiltByTheRealMigrations() {
        assertThat(member.queryForObject("SELECT DATABASE()", String.class)).isEqualTo(MEMBER);
        assertThat(trade.queryForObject("SELECT DATABASE()", String.class)).isEqualTo(TRADE);
        assertThat(applied(member, "mbr_flyway_history")).contains("1", "14", "15", "16");
        assertThat(applied(trade, "ord_flyway_history")).contains("1", "23");
        assertThat(tables(db)).doesNotContainAnyElementsOf(tables(member)).doesNotContainAnyElementsOf(tables(trade));
    }

    private static List<String> applied(JdbcTemplate db, String history) {
        return db.queryForList("SELECT version FROM " + history + " WHERE success = 1 AND type = 'SQL'", String.class);
    }

    private static List<String> tables(JdbcTemplate db) {
        return db.queryForList("SELECT table_name FROM information_schema.tables WHERE table_schema = DATABASE()"
                + " AND table_name NOT LIKE '%flyway%'", String.class);
    }

    private static String handle(String database) {
        return database.equals(MEMBER) ? "c14member" : "c14trade";
    }

    private static JdbcTemplate server() {
        return new JdbcTemplate(new DriverManagerDataSource(url(""), env("SHOP_TEST_MYSQL_USER", "root"),
                env("SHOP_TEST_MYSQL_PASSWORD", "shoptest")));
    }

    private static String url(String database) {
        return env("SHOP_TEST_MYSQL_URL", "jdbc:mysql://127.0.0.1:" + env("SHOP_TEST_MYSQL_PORT", "3499")) + "/"
                + database + "?useSSL=false&allowPublicKeyRetrieval=true&characterEncoding=UTF-8"
                + "&connectionTimeZone=LOCAL&forceConnectionTimeZoneToSession=true";
    }

    private static String env(String name, String fallback) {
        String value = System.getenv(name);
        return value == null || value.isBlank() ? fallback : value;
    }
}
