package ai.neargo.shop.food.scenario;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.food.config.FoodIndustryTables;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
import org.flywaydb.core.Flyway;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

/**
 * 独立餐饮服务用的一次性 MySQL 库：宿主表加餐饮私有迁移，行业表换成 {@code db/n_industry} 的现行结构。
 * 独立服务只有一个数据源，所以都放在同一个库里；分库由 food-core 的跨库用例验证。
 */
final class FoodServerDatabase implements AutoCloseable {
    private static final Path RESOURCES =
            Path.of(System.getProperty("food.reactor.root"), "food-core/src/test/resources");
    private static final List<String> INDUSTRY = List.of("V1__industry_design.sql", "V2__industry_supplement.sql",
            "V3__order_tables.sql", "V4__order_exception.sql", "V5__order_batch_stock.sql", "V6__day_close.sql",
            "V7__recipe.sql", "V8__line_portion_and_gift.sql",
            "V9__queue_short_no.sql", "V11__reservation_preorder.sql",
            "V12__fee_source_binding.sql",
            "V13__delivery_and_channel.sql");

    private final JdbcTemplate admin;
    private final String database;
    private final String url;
    private final String user = System.getenv().getOrDefault("FOOD_TEST_DB_USER", "root");
    private final String password = System.getenv().getOrDefault("FOOD_TEST_DB_PASSWORD", "");

    FoodServerDatabase(String prefix) {
        String adminUrl = System.getenv("FOOD_TEST_JDBC_URL");
        assertThat(adminUrl).matches("jdbc:mysql://127\\.0\\.0\\.1:[0-9]+/mysql");
        admin = new JdbcTemplate(new DriverManagerDataSource(adminUrl, user, password));
        database = prefix + UUID.randomUUID().toString().replace("-", "");
        url = adminUrl.replace("/mysql", "/" + database);
        admin.execute("CREATE DATABASE " + database);
        try {
            create();
        } catch (RuntimeException | Error failure) {
            close();
            throw failure;
        }
    }

    private void create() {
        var source = new DriverManagerDataSource(url, user, password);
        new ResourceDatabasePopulator(resource("food-primary-fixture.sql")).execute(source);
        Flyway.configure().dataSource(source).locations("classpath:db/industry/food").table("fnb_flyway_history")
                .baselineOnMigrate(true).baselineVersion("0").load().migrate();
        var sql = new JdbcTemplate(source);
        Stream.concat(FoodIndustryTables.NAMES.stream(), FoodIndustryTables.retired().stream())
                .forEach(table -> sql.execute("DROP TABLE IF EXISTS " + table));
        new ResourceDatabasePopulator(INDUSTRY.stream().map(name -> resource("db/n_industry/" + name))
                .toArray(Resource[]::new)).execute(source);
        // 打印、通知的行业表不归启动校验管；单库时校验器会把它们当来历不明的表
        for (String table : sql.queryForList("SELECT table_name FROM information_schema.tables "
                + "WHERE table_schema=DATABASE() AND table_name REGEXP '^fnb_(notice|print)_'", String.class)) {
            sql.execute("DROP TABLE " + table);
        }
    }

    private static Resource resource(String name) {
        return new FileSystemResource(RESOURCES.resolve(name));
    }

    String[] properties() {
        return new String[] {"spring.datasource.url=" + url, "spring.datasource.username=" + user,
            "spring.datasource.password=" + password};
    }

    @Override
    public void close() {
        admin.execute("DROP DATABASE IF EXISTS " + database);
    }
}
