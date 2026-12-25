package ai.neargo.shop.platform.port;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.common.config.PlatformJdbcConfiguration;
import ai.neargo.shop.spi.user.StoreRelinkHostFactsPort;
import java.util.List;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/**
 * 换主体检查，按正式库的分法：订单、商品在门店交易库，进件申请在平台基础库，券在会员营销库；
 * 没启用的功能（渠道订单、旧权益、积分抵扣订单）正式库没有建表。
 */
class StoreRelinkHostFactsSplitDatabaseTest {

    private static final String OWNED =
            "(tenant_no VARCHAR(32),entity_no VARCHAR(64),store_no VARCHAR(64),deleted INT)";

    private final DataSource main = database("main");
    private final DataSource platform = database("platform");
    private final DataSource trade = database("trade");
    private final DataSource member = database("member");

    @BeforeEach
    void productionTables() {
        var tradeDb = new JdbcTemplate(trade);
        tradeDb.execute("CREATE TABLE ord_pay_group(tenant_no VARCHAR(32),entity_no VARCHAR(64),store_no VARCHAR(64),"
                + "pay_group_no VARCHAR(64))");
        tradeDb.execute("CREATE TABLE ord_store_order(tenant_no VARCHAR(32),entity_no VARCHAR(64),store_no VARCHAR(64),"
                + "pay_group_no VARCHAR(64),store_order_no VARCHAR(64))");
        tradeDb.execute("CREATE TABLE ord_after_sale(tenant_no VARCHAR(32),entity_no VARCHAR(64),"
                + "pay_group_no VARCHAR(64),store_order_no VARCHAR(64))");
        for (String table : List.of("ord_payment", "ord_industry_order_source", "prd_goods", "prd_store_sku",
                "prd_catalog_item", "prd_sku", "prd_goods_revision")) {
            tradeDb.execute("CREATE TABLE " + table + OWNED);
        }
        new JdbcTemplate(platform).execute("CREATE TABLE mch_entity_apply(tenant_no VARCHAR(32),entity_no VARCHAR(64),"
                + "status VARCHAR(24),deleted INT)");
        for (String table : List.of("ent_template", "ent_usage")) {
            new JdbcTemplate(member).execute("CREATE TABLE " + table + OWNED);
        }
    }

    @Test
    void cleanStorePassesWithoutTheTablesOfFeaturesNeverSwitchedOn() {
        var facts = inspect();
        assertThat(facts.hasTrades()).isFalse();
        assertThat(facts.pendingApply()).isFalse();
    }

    @Test
    void ordersInTheTradeDatabaseBlock() {
        new JdbcTemplate(trade).update(
                "INSERT INTO ord_store_order(tenant_no,entity_no,store_no) VALUES('MAIN','M','S')");
        assertThat(inspect().hasTrades()).isTrue();
    }

    @Test
    void goodsInTheTradeDatabaseBlock() {
        new JdbcTemplate(trade).update("INSERT INTO prd_goods VALUES('MAIN','M','S',0)");
        assertThat(inspect().hasTrades()).isTrue();
    }

    @Test
    void pendingApplicationIsReadFromThePlatformDatabase() {
        new JdbcTemplate(platform).update("INSERT INTO mch_entity_apply VALUES('MAIN','M','PENDING',0)");
        assertThat(inspect().pendingApply()).isTrue();
    }

    private StoreRelinkHostFactsPort.Facts inspect() {
        try (var context = new AnnotationConfigApplicationContext()) {
            context.registerBean("dataSource", DataSource.class, () -> main, bean -> bean.setPrimary(true));
            context.registerBean(ModuleDataSources.PLATFORM_DATA_SOURCE, DataSource.class, () -> platform);
            context.registerBean(ModuleDataSources.TRADE_DATA_SOURCE, DataSource.class, () -> trade);
            context.registerBean(ModuleDataSources.COMMON_DATA_SOURCE, DataSource.class, () -> main);
            context.registerBean(ModuleDataSources.LOGISTICS_DATA_SOURCE, DataSource.class, () -> main);
            context.registerBean(ModuleDataSources.MEMBER_MARKETING_DATA_SOURCE, DataSource.class, () -> member);
            context.register(PlatformJdbcConfiguration.class, StoreRelinkHostFactsPortImpl.class);
            context.refresh();
            return context.getBean(StoreRelinkHostFactsPort.class).inspect("MAIN", "M", "S");
        }
    }

    private static DataSource database(String name) {
        return new DriverManagerDataSource("jdbc:h2:mem:relink_" + name + "_" + UUID.randomUUID()
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
    }
}
