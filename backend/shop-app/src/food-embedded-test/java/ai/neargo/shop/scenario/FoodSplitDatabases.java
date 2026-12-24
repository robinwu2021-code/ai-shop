package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.job.api.JobHandler;
import ai.neargo.job.api.JobInvocation;
import ai.neargo.job.api.JobStatus;
import ai.neargo.job.api.TriggerType;
import ai.neargo.shop.common.config.AbsentTables;
import ai.neargo.shop.common.config.ModuleDataSources;

import org.springframework.context.ApplicationContext;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.FileSystemResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.AbstractDataSource;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.util.ReflectionTestUtils;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import javax.sql.DataSource;

/**
 * 主库、交易库、行业库各开一个，每个库只留自己的表：谁走错了句柄，当场报缺表。
 *
 * <p>行业库照 n_industry 建表脚本建（{@code FoodEmbeddedStartupIT}）；交易库的餐饮表照
 * {@code deploy/ume/food-tables/03} 建；主库不留餐饮迁移历史，与正式环境按脚本建表一样。
 *
 * <p>别的整链类也能照三库跑，不用另写子类：环境变量 {@code FOOD_CHAIN_SPLIT=true}，再加
 * {@code SPRING_MAIN_ALLOW_BEAN_DEFINITION_OVERRIDING=true}（原因见 {@link #ALLOW_JOB_STORE}）。
 *
 * <p>再给 {@code FOOD_CHAIN_PROD_TABLES=<库名、表名两列的文件>}，各库只留正式库有的表，会员营销库也单独开一个：
 * 代码用到而正式库没有的表当场报缺表。{@code FOOD_CHAIN_EXTRA_TABLES}（逗号分隔）是已知缺、先留着的，好看到后面还缺什么。
 * 加上 {@code FOOD_CHAIN_WATCH=1} 就不删，只把用到的记成日志 {@code [absent]}，一次列全。
 *
 * <p>{@code FOOD_CHAIN_REAL_STRUCTURE=true}：同一个 MySQL 上已有照正式结构建好、跑过上线脚本的
 * {@code n_base}、{@code n_trade_full}、{@code n_industry}，把各库的同名表换成它们的结构（见 {@link #realStructure}）。
 */
final class FoodSplitDatabases {
    /**
     * 打开任务开关后，任务库自动配置的 jobDataSource 与模块数据源的同名 Bean 撞名，应用起不来（不是餐饮代码，
     * 单库同样如此，待修）。测试先允许覆盖；修好后删掉。
     */
    static final String ALLOW_JOB_STORE = "spring.main.allow-bean-definition-overriding=true";
    static final List<String> FOOD_ON_TRADE = List.of("fnb_business_share_plan", "fnb_charge_intent", "fnb_return",
            "fnb_return_action", "fnb_return_amendment", "fnb_return_item", "fnb_settlement", "fnb_settlement_item");
    /** 名字像交易库、零售代码仍经主库句柄读写的表（零售侧的现状，不在餐饮范围内）。 */
    private static final Set<String> RETAIL_STILL_ON_MAIN = Set.of("ful_freight_template", "ful_shortage_report",
            "ord_channel_after_sale", "ord_channel_after_sale_line", "ord_channel_fulfillment_evidence",
            "ord_channel_funding_history", "ord_channel_preparation", "ord_express_pickup",
            "ord_external_certificate_use", "ord_invoice_data_fill", "ord_invoice_request", "ord_manual_price_policy",
            "prd_stock_restore", "prd_stock_sync_log", "prd_store_stock_sync");
    private static final Predicate<String> RETAIL_ON_TRADE = Pattern.compile(
            "(?:ord|prd|ful|rfq|chn)_.+|cmt_(?:arrival_batch|period|pickup_point)|biz_print_fact").asMatchPredicate()
            .and(table -> !RETAIL_STILL_ON_MAIN.contains(table));
    private static final List<String> REQUIRED_JOBS = List.of("food-transaction-recovery", "food-table-recovery",
            "food-production-recovery", "food-return-amendment-recovery", "industry-non-payment-recovery",
            "industry-transaction-recovery", "order-auto-close", "print-lifecycle");
    private static final String FEE_SCRIPT = "db/industry/food/V21__food_fee_source_bindings.sql";
    /** 正式环境在服务库、任务库、密钥库的表：清单里没有这几个库，核对不了，留在主库照旧跑。 */
    private static final Predicate<String> NOT_LISTED = Pattern.compile(
            "(?:prn|notify|ivc|risk|lgs|msg|rt|job|sec|mch_notify)_.+|sys_notify_log|file_export").asMatchPredicate();
    private static final Predicate<String> MEMBER = Pattern.compile("(?:ent|mbr|mkt|pmt|pts|rvw|sv)_.+")
            .asMatchPredicate();
    /** 正式代码认得的「没建就当空表读」，照 {@code AbsentTables} 的名单（服务库的除外）。 */
    private static final Set<String> READ_AS_EMPTY = Set.of("ord_points_binding", "ord_points_refund_execution",
            "ord_points_refund_binding", "trd_shipping_upload", "ord_express_pickup", "ord_invoice_request");
    private static boolean untrimmed;
    private static final String OPTIONS = FoodEmbeddedStartupIT.OPTIONS;
    private static volatile Map<String, Set<String>> absent = Map.of();

    private FoodSplitDatabases() { }

    /** 这次把所有整链都放到三库下跑 */
    static boolean requested() {
        return "true".equals(System.getenv("FOOD_CHAIN_SPLIT"));
    }

    static String root() {
        return System.getenv("FOOD_HOST_SMOKE_JDBC_URL");
    }

    static String schema(String suffix) {
        String root = root();
        return root.substring(root.lastIndexOf('/') + 1) + suffix;
    }

    static DataSource source(String suffix) {
        return new DriverManagerDataSource(root() + suffix + OPTIONS, FoodEmbeddedStartupIT.databaseUser(),
                FoodEmbeddedStartupIT.databasePassword());
    }

    /** 建库放在取值时做：那时父类的建库方法一定都跑完了。 */
    static void bind(DynamicPropertyRegistry registry) {
        var prepared = new boolean[1];
        registry.add("shop.job.enabled", () -> "true");
        registry.add("shop.print.enabled", () -> "true");
        registry.add("shop.job.datasource.url", () -> {
            new JdbcTemplate(source("")).execute("CREATE DATABASE IF NOT EXISTS `" + schema("_job") + "`");
            return root() + "_job" + OPTIONS;
        });
        registry.add("shop.job.datasource.username", FoodEmbeddedStartupIT::databaseUser);
        registry.add("shop.job.datasource.password", FoodEmbeddedStartupIT::databasePassword);
        registry.add("shop.food.migration.mode", () -> "validate");
        registry.add("shop.modules.trade.datasource", () -> "food-smoke-trade");
        registry.add("shop.modules.product.datasource", () -> "food-smoke-trade");
        registry.add("shop.datasources.food-smoke-trade.username", FoodEmbeddedStartupIT::databaseUser);
        registry.add("shop.datasources.food-smoke-trade.password", FoodEmbeddedStartupIT::databasePassword);
        registry.add("shop.datasources.food-smoke-trade.url", () -> {
            if (!prepared[0]) {
                prepare();
                prepared[0] = true;
            }
            return root() + "_trd" + OPTIONS;
        });
        if (site()) siteParameters(registry);
    }

    /**
     * 照现场的启动参数跑：{@code FOOD_CHAIN_SITE_ARGS=<文件>}，每行一个参数，是现场 {@code run.sh} 经
     * {@code deploy/ume/food-release/food-switch.sh} 改完后真正交给进程的那一串。它们压过用例自己写的配置；
     * 只有地址、端口、库连接和注册中心换成本机的。
     */
    static boolean site() {
        return System.getenv("FOOD_CHAIN_SITE_ARGS") != null;
    }

    private static final Predicate<String> LOCAL_ONLY = Pattern.compile("server\\..+|shop\\.datasources\\..+"
            + "|shop\\.services\\.targets\\..+|shop\\.nacos\\..+|shop\\.booking\\.rsv-read\\..+-schema")
            .asMatchPredicate();

    private static void siteParameters(DynamicPropertyRegistry registry) {
        // 现场的四个库名各指到本机对应的库；服务库的表在本机就在主库里
        Map.of("industry81", "_ind", "member81", "_mbr", "trade61", "_trd", "service61", "").forEach((name, suffix) -> {
            String base = "member81".equals(name) ? root().replace("127.0.0.1", "localhost") : root();
            registry.add("shop.datasources." + name + ".url", () -> base + suffix + OPTIONS);
            registry.add("shop.datasources." + name + ".username", FoodEmbeddedStartupIT::databaseUser);
            registry.add("shop.datasources." + name + ".password", FoodEmbeddedStartupIT::databasePassword);
        });
        // 口令在现场的 env 文件里，本机随便给一个：对面的支付服务本来就连不上
        registry.add("shop.services.internal-token", () -> "native-only-not-a-secret");
        registry.add("shop.nearpay.store-sync.credential", () -> "native-only-not-a-secret");
        // 任务开关不在 run.sh 里，现场没配任务库就是不开
        registry.add("shop.job.enabled", () -> "false");
        try (var lines = Files.lines(Path.of(System.getenv("FOOD_CHAIN_SITE_ARGS")))) {
            lines.filter(line -> line.startsWith("--") && line.contains("="))
                    .map(line -> line.substring(2).split("=", 2))
                    .filter(each -> !LOCAL_ONLY.test(each[0]))
                    .forEach(each -> registry.add(each[0], () -> each[1]));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static void prepare() {
        var main = new JdbcTemplate(source(""));
        main.execute("CREATE DATABASE IF NOT EXISTS `" + schema("_trd") + "`");
        FoodEmbeddedStartupIT.resetPrimary(root() + "_trd");
        keep(source("_trd"), RETAIL_ON_TRADE);
        new ResourceDatabasePopulator(script()).execute(source("_trd"));
        if (likeProduction()) {
            var member = production("n_member");
            main.execute("CREATE DATABASE IF NOT EXISTS `" + schema("_mbr") + "`");
            FoodEmbeddedStartupIT.resetPrimary(root() + "_mbr");
            keep(source("_mbr"), table -> member.contains(table) || MEMBER.test(table));
            var trade = production("n_trade_full");
            // 这几张应用第一次读到时就记住在不在，等演示数据灌完再删就晚了
            for (String suffix : List.of("", "_trd"))
                keep(source(suffix), table -> !READ_AS_EMPTY.contains(table) || trade.contains(table)
                        || extra().contains(table));
            var members = new JdbcTemplate(source("_mbr"));
            // 正式会员营销库没有旧迁移链建的这批触发器
            for (String trigger : members.queryForList("SELECT trigger_name FROM information_schema.triggers"
                    + " WHERE trigger_schema=DATABASE() AND trigger_name LIKE 'trg_ccf_pmt_%'", String.class))
                members.execute("DROP TRIGGER `" + trigger + "`");
            untrimmed = true;
        }

        keep(source(""), table -> !RETAIL_ON_TRADE.test(table) && !table.startsWith("fnb_"));
        // 应用一启动就读的表，正式配置下换了名字的（如 sys_grant）先建出来
        if (real())
            for (String table : tables(new JdbcTemplate(base())))
                main.execute("CREATE TABLE IF NOT EXISTS `" + table + "` LIKE `n_base`.`" + table + "`");
        // 现场的包带着美业，启动时核对它的表；它和餐饮同在行业库
        if (site()) {
            var industry = new JdbcTemplate(source("_ind"));
            var present = tables(industry);
            for (String table : main.queryForList("SELECT table_name FROM information_schema.tables"
                    + " WHERE table_schema='n_industry' AND table_name NOT LIKE 'fnb%'", String.class)) {
                if (present.contains(table)) industry.execute("DROP TABLE `" + table + "`");
                industry.execute("CREATE TABLE `" + table + "` LIKE `n_industry`.`" + table + "`");
            }
        }
        // 现场的违禁词表在服务库，叫 risk_banned_word；列照 12-23 只读取回的正式结构
        if (site()) main.execute("CREATE TABLE risk_banned_word (id BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,"
                + "tenant_no VARCHAR(32) NOT NULL,word VARCHAR(64) NOT NULL,reason VARCHAR(255),"
                + "enabled TINYINT(1) NOT NULL,deleted TINYINT NOT NULL DEFAULT 0,version INT NOT NULL DEFAULT 0,"
                + "created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,created_by VARCHAR(32),"
                + "updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,"
                + "updated_by VARCHAR(32))");
        // 收费功能正式环境关着，建表脚本不含它的两张表（代码经主库句柄读写）；整套放三库跑时有打开收费的类，这里补建
        if (requested()) new ResourceDatabasePopulator(new ClassPathResource(FEE_SCRIPT)).execute(source(""));
    }

    static boolean likeProduction() {
        return System.getenv("FOOD_CHAIN_PROD_TABLES") != null;
    }

    /**
     * 演示数据灌完、第一条用例之前做：演示数据自己会写正式库没有的表，那不是流程的问题。
     * 餐饮在交易库的表还没在正式库执行，建表脚本已批准，照样留着。
     */
    private static void trimToProduction() {
        if (!untrimmed) return;
        untrimmed = false;
        var extra = extra();
        var trade = production("n_trade_full");
        var member = production("n_member");
        var base = production("n_base");
        if (System.getenv("FOOD_CHAIN_WATCH") != null) {
            absent = Map.of(schema("_mbr"), missing("_mbr", member, extra),
                    schema("_trd"), missing("_trd", trade, extra), schema(""), missing("", base, extra));
            return;
        }
        keep(source("_mbr"), table -> member.contains(table) || extra.contains(table));
        keep(source("_trd"), table -> trade.contains(table) || FOOD_ON_TRADE.contains(table)
                || extra.contains(table) && RETAIL_ON_TRADE.test(table));
        keep(source(""), table -> base.contains(table) || NOT_LISTED.test(table)
                || extra.contains(table) && !RETAIL_ON_TRADE.test(table));
        if (real()) realStructure();
        // 演示数据读过的表，「在不在」已经记住了；删完重新认
        ((Map<?, ?>) ReflectionTestUtils.getField(AbsentTables.class, "PRESENT")).clear();
    }

    private static DataSource base() {
        String root = root();
        return new DriverManagerDataSource(root.substring(0, root.lastIndexOf('/') + 1) + "n_base" + OPTIONS,
                FoodEmbeddedStartupIT.databaseUser(), FoodEmbeddedStartupIT.databasePassword());
    }

    static boolean real() {
        return "true".equals(System.getenv("FOOD_CHAIN_REAL_STRUCTURE"));
    }

    /**
     * 上线演练用：表换成正式结构，已有的行照同名列搬过去，触发器一起建。搬不过去就失败，不悄悄丢。
     */
    private static void realStructure() {
        Map.of("", "n_base", "_trd", "n_trade_full", "_ind", "n_industry").forEach((suffix, real) -> {
            try (var connection = source(suffix).getConnection()) {
                var sql = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
                sql.execute("SET FOREIGN_KEY_CHECKS=0");
                var present = tables(sql);
                for (String table : sql.queryForList("SELECT table_name FROM information_schema.tables"
                        + " WHERE table_schema=? AND table_type='BASE TABLE'", String.class, real)) {
                    boolean had = present.contains(table);
                    if (had) sql.execute("RENAME TABLE `" + table + "` TO `old_" + table + "`");
                    sql.execute("CREATE TABLE `" + table + "` LIKE `" + real + "`.`" + table + "`");
                    if (!had) continue;
                    String columns = String.join(",", sql.queryForList("SELECT CONCAT('`', n.column_name, '`')"
                            + " FROM information_schema.columns n JOIN information_schema.columns o"
                            + " ON o.table_schema=n.table_schema AND o.column_name=n.column_name AND o.table_name=?"
                            + " WHERE n.table_schema=DATABASE() AND n.table_name=? AND n.generation_expression=''",
                            String.class, "old_" + table, table));
                    sql.execute("INSERT INTO `" + table + "` (" + columns + ") SELECT " + columns + " FROM `old_"
                            + table + "`");
                    sql.execute("DROP TABLE `old_" + table + "`");
                }
                for (var trigger : sql.queryForList("SELECT trigger_name n, action_timing t, event_manipulation e,"
                        + " event_object_table o, action_statement s FROM information_schema.triggers"
                        + " WHERE trigger_schema=?", real))
                    sql.execute("CREATE TRIGGER `" + trigger.get("n") + "` " + trigger.get("t") + " " + trigger.get("e")
                            + " ON `" + trigger.get("o") + "` FOR EACH ROW " + trigger.get("s"));
            } catch (SQLException e) {
                throw new IllegalStateException(e);
            }
        });
    }

    /** 只看不删时，这个库里正式库没有的表。 */
    static Set<String> absent(String database) {
        return database == null ? Set.of() : absent.getOrDefault(database, Set.of());
    }

    private static Set<String> missing(String suffix, Set<String> production, Set<String> extra) {
        return tables(new JdbcTemplate(source(suffix))).stream().filter(table -> !production.contains(table)
                && !extra.contains(table) && !NOT_LISTED.test(table) && !FOOD_ON_TRADE.contains(table))
                .collect(Collectors.toSet());
    }

    private static Set<String> extra() {
        return Set.copyOf(List.of(System.getenv().getOrDefault("FOOD_CHAIN_EXTRA_TABLES", "").split(",")));
    }

    private static Set<String> production(String database) {
        try (var lines = Files.lines(Path.of(System.getenv("FOOD_CHAIN_PROD_TABLES")))) {
            var tables = lines.map(line -> line.split("\t")).filter(row -> database.equals(row[0]))
                    .map(row -> row[1].strip()).collect(Collectors.toSet());
            assertThat(tables).as(database).isNotEmpty();
            return tables;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static FileSystemResource script() {
        var script = new FileSystemResource("../../deploy/ume/food-tables/03-n_trade_full-create.sql");
        assertThat(script.exists()).isTrue();
        return script;
    }

    private static void keep(DataSource source, Predicate<String> kept) {
        try (var connection = source.getConnection()) {
            var sql = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
            sql.execute("SET FOREIGN_KEY_CHECKS=0");
            for (String table : tables(sql)) if (!kept.test(table)) sql.execute("DROP TABLE `" + table + "`");
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    static List<String> tables(JdbcTemplate sql) {
        return sql.queryForList("SELECT table_name FROM information_schema.tables WHERE table_schema=DATABASE()"
                + " AND table_type='BASE TABLE' ORDER BY table_name", String.class);
    }

    /** 用例里没写库名的交易表，改查交易库；只给用例自己用，应用的连接不经过这里。 */
    static JdbcTemplate fixture(JdbcTemplate main) {
        if (!likeProduction()) return fixture(main, "_trd");
        var sql = fixture(fixture(main, "_mbr"), "_trd");
        trimToProduction();
        return sql;
    }

    private static JdbcTemplate fixture(JdbcTemplate main, String suffix) {
        var trade = tables(new JdbcTemplate(source(suffix)));
        var name = Pattern.compile("(?<![\\w.`'])(" + String.join("|", trade) + ")(?![\\w'])");
        String qualified = "`" + schema(suffix) + "`.$1";
        return new JdbcTemplate(new AbstractDataSource() {
            @Override public Connection getConnection() throws SQLException {
                return rewriting(Connection.class, main.getDataSource().getConnection(), name, qualified);
            }

            @Override public Connection getConnection(String user, String password) throws SQLException {
                return getConnection();
            }
        });
    }

    private static <T> T rewriting(Class<T> type, T target, Pattern name, String qualified) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type}, (proxy, method, args) -> {
            if (args != null && args.length > 0 && args[0] instanceof String text)
                args[0] = name.matcher(text).replaceAll(qualified);
            try {
                Object result = method.invoke(target, args);
                return "createStatement".equals(method.getName())
                        ? rewriting(Statement.class, (Statement) result, name, qualified) : result;
            } catch (InvocationTargetException failure) {
                throw failure.getCause();
            }
        }));
    }

    /** 上线必须启用的任务，照 {@code docs/technical/餐饮-上线开关清单.md} 第 3 节；每个都要当场跑成。 */
    static List<String> runRequiredJobs(ApplicationContext context) {
        var failed = new ArrayList<String>();
        var handlers = context.getBeansOfType(JobHandler.class).values().stream()
                .collect(Collectors.toMap(JobHandler::name, handler -> handler));
        assertThat(handlers).containsKeys(REQUIRED_JOBS.toArray(String[]::new));
        for (String job : REQUIRED_JOBS) {
            var result = handlers.get(job).run(new JobInvocation("split-" + job, TriggerType.MANUAL,
                    LocalDate.now(ZoneOffset.UTC), Map.of()));
            if (result.status() != JobStatus.SUCCESS) failed.add(job + "：" + result.detail());
        }
        return failed;
    }

    /** 三个库里各有什么：餐饮表只在该在的库，主库一张都没有。 */
    static void verify(ApplicationContext context) {
        assertThat(context.getBean(ModuleDataSources.TRADE_DATA_SOURCE)).isNotSameAs(context.getBean("dataSource"));
        assertThat(context.getBean(ModuleDataSources.INDUSTRY_DATA_SOURCE)).isNotSameAs(context.getBean("dataSource"));
        var fees = List.of("fnb_fee_contract_claim", "fnb_fee_source_binding");
        if (likeProduction() && absent.isEmpty()) fees = fees.stream().filter(extra()::contains).toList();
        assertThat(food("")).isEqualTo(requested() ? fees : List.of());
        assertThat(food("_trd")).containsExactlyInAnyOrderElementsOf(FOOD_ON_TRADE);
    }

    private static List<String> food(String suffix) {
        return tables(new JdbcTemplate(source(suffix))).stream().filter(table -> table.startsWith("fnb_")).toList();
    }
}
