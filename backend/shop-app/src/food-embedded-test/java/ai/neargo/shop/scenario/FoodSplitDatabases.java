package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.job.api.JobHandler;
import ai.neargo.job.api.JobInvocation;
import ai.neargo.job.api.JobStatus;
import ai.neargo.job.api.TriggerType;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.trade.service.impl.OrderServiceImpl;

import org.flywaydb.core.Flyway;
import org.springframework.context.ApplicationContext;
import org.springframework.core.io.FileSystemResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.AbstractDataSource;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.transaction.PlatformTransactionManager;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDate;
import java.time.ZoneOffset;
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
 */
final class FoodSplitDatabases {
    /**
     * 打开任务开关后，任务库自动配置的 jobDataSource 与模块数据源的同名 Bean 撞名，应用起不来（不是餐饮代码，
     * 单库同样如此，待修）。测试先允许覆盖；修好后删掉。
     */
    static final String ALLOW_JOB_STORE = "spring.main.allow-bean-definition-overriding=true";
    /** 还留在主库的餐饮表：操作留痕与配方，都没有建表稿，归属待定。 */
    static final Set<String> FOOD_ON_MAIN =
            Set.of("fnb_action_log", "fnb_recipe", "fnb_recipe_line", "fnb_recipe_adjustment");
    static final List<String> FOOD_ON_TRADE = List.of("fnb_business_share_plan", "fnb_charge_intent", "fnb_return",
            "fnb_return_action", "fnb_return_amendment", "fnb_return_item", "fnb_settlement", "fnb_settlement_item");
    /** 名字像交易库、零售代码仍经主库句柄读写的表（零售侧的现状，不在餐饮范围内）。 */
    private static final Set<String> RETAIL_STILL_ON_MAIN = Set.of("ful_freight_template", "ful_shortage_report",
            "ord_channel_after_sale", "ord_channel_after_sale_line", "ord_channel_fulfillment_evidence",
            "ord_channel_funding_history", "ord_channel_preparation", "ord_express_pickup",
            "ord_external_certificate_use", "ord_invoice_data_fill", "ord_invoice_request", "ord_manual_price_policy",
            "ord_pricing_template", "ord_pricing_template_revision", "ord_store_pricing_config",
            "ord_store_pricing_revision", "prd_stock_restore", "prd_stock_sync_log", "prd_store_stock_sync");
    private static final Predicate<String> RETAIL_ON_TRADE = Pattern.compile(
            "(?:ord|prd|ful|rfq|chn)_.+|cmt_(?:arrival_batch|period|pickup_point)|biz_print_fact").asMatchPredicate()
            .and(table -> !RETAIL_STILL_ON_MAIN.contains(table));
    private static final List<String> PARTIAL_FULFILLMENT = List.of("ord_industry_amendment",
            "ord_industry_amendment_line", "ord_industry_fulfillment", "ord_industry_fulfillment_progress");
    private static final List<String> REQUIRED_JOBS = List.of("food-transaction-recovery", "food-table-recovery",
            "food-production-recovery", "food-return-amendment-recovery", "industry-non-payment-recovery",
            "industry-transaction-recovery", "order-auto-close", "print-lifecycle");
    private static final String OPTIONS = "?allowPublicKeyRetrieval=true&useSSL=false";

    private FoodSplitDatabases() { }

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
    }

    private static void prepare() {
        var main = new JdbcTemplate(source(""));
        main.execute("CREATE DATABASE IF NOT EXISTS `" + schema("_trd") + "`");
        FoodEmbeddedStartupIT.resetPrimary(root() + "_trd");
        keep(source("_trd"), RETAIL_ON_TRADE);
        new ResourceDatabasePopulator(script()).execute(source("_trd"));

        Flyway.configure().dataSource(source("")).table("fnb_flyway_history")
                .locations("classpath:db/industry/food").baselineOnMigrate(true).baselineVersion("0").load().migrate();
        keep(source(""), table -> !RETAIL_ON_TRADE.test(table)
                && (!table.startsWith("fnb_") || FOOD_ON_MAIN.contains(table)));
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
        var trade = tables(new JdbcTemplate(source("_trd")));
        var name = Pattern.compile("(?<![\\w.`'])(" + String.join("|", trade) + ")(?![\\w'])");
        String qualified = "`" + schema("_trd") + "`.$1";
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

    /**
     * 零售侧还没改到交易库的两处，这里先绕开，好查清后面餐饮自己有没有问题。<b>绕开期间的通过不等于三库能上线。</b>
     * 零售改好后整段删掉：
     * <ol>
     *   <li>{@code OrderServiceImpl.markPaid} 开的是主库事务，里面记支付小票要的是交易库事务，付款确认整笔回滚；
     *   <li>{@code IndustryPartialFulfillmentMapper} 绑在主库，查的却是交易库的表——在主库放同名视图指过去。
     * </ol>
     */
    static void bridgeRetailGaps(ApplicationContext context) {
        context.getBean(OrderServiceImpl.class).setSourceTransactionManager(
                context.getBean(ModuleDataSources.TRADE_TX_MANAGER, PlatformTransactionManager.class));
        var main = new JdbcTemplate(source(""));
        for (String table : PARTIAL_FULFILLMENT)
            main.execute("CREATE OR REPLACE VIEW `" + table + "` AS SELECT * FROM `" + schema("_trd") + "`.`" + table
                    + "`");
    }

    /** 上线必须启用的任务，照 {@code docs/technical/餐饮-上线开关清单.md} 第 3 节；每个都要当场跑成。 */
    static void runRequiredJobs(ApplicationContext context) {
        var handlers = context.getBeansOfType(JobHandler.class).values().stream()
                .collect(Collectors.toMap(JobHandler::name, handler -> handler));
        assertThat(handlers).containsKeys(REQUIRED_JOBS.toArray(String[]::new));
        for (String job : REQUIRED_JOBS) {
            var result = handlers.get(job).run(new JobInvocation("split-" + job, TriggerType.MANUAL,
                    LocalDate.now(ZoneOffset.UTC), Map.of()));
            assertThat(result.status()).as(job + "：" + result.detail()).isEqualTo(JobStatus.SUCCESS);
        }
    }

    /** 三个库里各有什么：餐饮表只在该在的库，主库不留迁移历史。 */
    static void verify(ApplicationContext context) {
        assertThat(context.getBean(ModuleDataSources.TRADE_DATA_SOURCE)).isNotSameAs(context.getBean("dataSource"));
        assertThat(context.getBean(ModuleDataSources.INDUSTRY_DATA_SOURCE)).isNotSameAs(context.getBean("dataSource"));
        assertThat(food("")).containsExactlyInAnyOrderElementsOf(FOOD_ON_MAIN);
        assertThat(food("_trd")).containsExactlyInAnyOrderElementsOf(FOOD_ON_TRADE);
    }

    private static List<String> food(String suffix) {
        return tables(new JdbcTemplate(source(suffix))).stream().filter(table -> table.startsWith("fnb_")).toList();
    }
}
