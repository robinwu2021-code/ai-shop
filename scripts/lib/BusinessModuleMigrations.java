package ai.neargo.shop.config;

import ai.neargo.shop.beauty.config.BeautySchemaValidator;
import ai.neargo.shop.commerce.config.CommerceSchemaValidator;
import ai.neargo.shop.food.config.FoodProperties.MigrationMode;
import ai.neargo.shop.food.config.FoodSchemaValidator;
import java.util.List;
import java.util.Map;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/** 只用成品包的类与 SQL，在本轮专用实例上走生产迁移、校验两条路径。 */
public final class BusinessModuleMigrations {
    private record Module(String history, String location, int migrations) {
        void installV1(DataSource source) {
            Flyway.configure().dataSource(source).locations("classpath:db/" + location)
                    .table(history).baselineOnMigrate(true).baselineVersion("0").target("1")
                    .cleanDisabled(true).placeholderReplacement(false).failOnMissingLocations(true)
                    .load().migrate();
        }

        int originalChecksum(JdbcTemplate db) {
            return db.queryForObject("SELECT checksum FROM " + history
                    + " WHERE version='1' AND success=1 AND type='SQL'", Integer.class);
        }
    }

    private static final List<Module> MODULES = List.of(
            new Module(FoodSchemaValidator.HISTORY, "industry/food", 37),
            new Module("bty_flyway_history", "industry/beauty", 12),
            new Module(CommerceSchemaValidator.HISTORY, "commerce-integration", 18));

    private static DriverManagerDataSource connect(String port, String schema) {
        return new DriverManagerDataSource("jdbc:mysql://127.0.0.1:" + port + "/" + schema
                + "?sslMode=DISABLED&allowPublicKeyRetrieval=true&connectTimeout=3000",
                "root", System.getenv("MYSQL_ROOT_PASSWORD"));
    }

    public static void main(String[] args) {
        var admin = new JdbcTemplate(connect(args[0], ""));
        String version = admin.queryForObject("SELECT VERSION()", String.class);
        if (!version.startsWith("9.")) throw new IllegalStateException("需要 MySQL 9，实际 " + version);
        for (boolean upgrade : List.of(false, true)) {
            String schema = upgrade ? "matrix_upgrade" : "matrix_empty";
            admin.execute("CREATE DATABASE " + schema + " CHARACTER SET utf8mb4");
            var source = connect(args[0], schema);
            var db = new JdbcTemplate(source);
            // 餐饮校验依赖商品、订单主表，使用真实平台基线和宿主方言适配。
            var platform = Flyway.configure().dataSource(source).locations("classpath:db/migration").target("1");
            new FlywayDialectConfig().migrationDialect().customize(platform);
            platform.load().migrate();
            Map<Module, Integer> original = new java.util.HashMap<>();
            if (upgrade) {
                for (Module module : MODULES) {
                    module.installV1(source);
                    original.put(module, module.originalChecksum(db));
                }
            }
            var food = new FoodSchemaValidator();
            var beauty = new BeautySchemaValidator();
            var channel = new CommerceSchemaValidator();
            food.initialize(source, MigrationMode.MIGRATE);
            beauty.initialize(source, "migrate");
            channel.initialize(source, "MIGRATE");
            if (!food.initialize(source, MigrationMode.VALIDATE).validated()) {
                throw new IllegalStateException("餐饮校验失败");
            }
            beauty.initialize(source, "validate");
            channel.initialize(source, "VALIDATE");
            for (Module module : MODULES) {
                int count = db.queryForObject("SELECT COUNT(*) FROM " + module.history()
                        + " WHERE type='SQL' AND success=1", Integer.class);
                if (count != module.migrations() || (upgrade && original.get(module) != module.originalChecksum(db))) {
                    throw new IllegalStateException("迁移数量或 V1 校验值异常 " + module.history());
                }
            }
            System.out.println("MySQL " + version + " " + schema + " 迁移与校验通过");
        }
    }
}
