package ai.neargo.shop.beauty.config;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;

import javax.sql.DataSource;

import org.flywaydb.core.Flyway;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 启动核对的唯一入口（TDD-美业域迁移新库第 15 项、TDD-美业结账改走零售门店订单 R11）：美业只连行业库。
 *
 * <ol>
 *   <li>美业 Flyway：位置 {@value #LOCATION}、独立历史表 {@value #HISTORY}，在行业句柄所指的库上执行，不接管平台 Flyway。
 *       {@code migrate} 执行迁移：库里已有未登记的美业表时以 baseline 1 接管（只执行 V2 起的版本），否则从 V1 建；
 *       {@code validate} 有历史表时核对校验和并要求已到 {@value #LATEST}。没有历史表的库（按设计 DDL 建的测试夹具、
 *       尚未接管的旧库）只做第二步，靠列核对拦住缺列。</li>
 *   <li>按实体全部列查一次、核对本期约束（{@link BeautyIndustrySchemaCheck}）：缺表或缺列拒绝启动。</li>
 * </ol>
 *
 * 交易事实一律经宿主端口产生，美业不再要求交易数据源（清单 M1）。
 */
public final class BeautySchemaCheck {
    /** 美业迁移历史表（与餐饮 {@code fnb_flyway_history} 同一做法）。 */
    public static final String HISTORY = "bty_flyway_history";
    /** 美业迁移位置。 */
    public static final String LOCATION = "classpath:db/industry/beauty";
    /** 当前最新的美业迁移版本；加迁移时改这里。 */
    public static final String LATEST = "12";
    /** 已有库接管时的基线：V1 是建库时的设计 DDL 原样。 */
    static final String ADOPTED_BASELINE = "1";

    private static final Logger log = LoggerFactory.getLogger(BeautySchemaCheck.class);

    private BeautySchemaCheck() {}

    /** 只核对（默认模式）。 */
    public static BeautySchemaReady verify(DataSource industry) {
        return initialize(industry, BeautyProperties.MigrationMode.VALIDATE);
    }

    public static BeautySchemaReady initialize(DataSource industry, BeautyProperties.MigrationMode mode) {
        boolean migrate = mode == BeautyProperties.MigrationMode.MIGRATE;
        String version = BeautySchemaReady.DESIGN;
        if (migrate || hasTable(industry, HISTORY)) {
            Flyway flyway = flyway(industry, migrate && !hasTable(industry, HISTORY) && hasBeautyTables(industry));
            if (migrate) flyway.migrate();
            flyway.validate();
            for (var migration : flyway.info().all()) {
                String state = migration.getState().name();
                // BASELINE_IGNORED：已有库以 baseline 1 接管时，V1 在基线以下、不执行
                require(state.equals("SUCCESS") || state.equals("BASELINE") || state.equals("BASELINE_IGNORED"),
                        "beauty migration state: " + state);
            }
            var current = flyway.info().current();
            require(current != null && LATEST.equals(current.getVersion().getVersion()),
                    "beauty migration version must be " + LATEST + " (" + HISTORY + ")");
            version = LATEST;
        } else {
            log.warn("{} missing on the industry datasource: beauty tables checked against the design only; "
                    + "run shop.beauty.migration.mode=migrate with a DDL account to adopt them (baseline {})",
                    HISTORY, ADOPTED_BASELINE);
        }
        BeautyIndustrySchemaCheck.verify(industry);
        return new BeautySchemaReady(version);
    }

    /** 本地对象，刻意不是 Spring 的 Flyway bean：不碰平台的位置、基线与修复。 */
    static Flyway flyway(DataSource industry, boolean adoptExisting) {
        return Flyway.configure()
                .dataSource(industry)
                .locations(LOCATION)
                .table(HISTORY)
                .baselineOnMigrate(true)
                // 行业库里常有餐饮与共用表：没有美业表时以 0 作基线，V1 照常执行
                .baselineVersion(adoptExisting ? ADOPTED_BASELINE : "0")
                .createSchemas(false)
                .cleanDisabled(true)
                .validateOnMigrate(true)
                .placeholderReplacement(false)
                .ignoreMigrationPatterns(new String[0])
                .failOnMissingLocations(true)
                .validateMigrationNaming(true)
                .load();
    }

    private static boolean hasBeautyTables(DataSource industry) {
        for (String table : List.of("bty_work_order", "bty_service_submission", "rsv_booking"))
            if (hasTable(industry, table)) return true;
        return false;
    }

    private static boolean hasTable(DataSource industry, String table) {
        try (Connection connection = industry.getConnection();
                var rows = connection.getMetaData().getTables(connection.getCatalog(), connection.getSchema(),
                        table, new String[] {"TABLE"})) {
            while (rows.next())
                if (table.equalsIgnoreCase(rows.getString("TABLE_NAME"))) return true;
            return false;
        } catch (SQLException ex) {
            throw new IllegalStateException("Cannot inspect the beauty industry datasource", ex);
        }
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new IllegalStateException(message);
    }
}
