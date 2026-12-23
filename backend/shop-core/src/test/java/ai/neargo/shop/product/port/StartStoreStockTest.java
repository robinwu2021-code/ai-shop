package ai.neargo.shop.product.port;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.common.AuditMetaObjectHandler;
import ai.neargo.shop.product.mapper.SkuSqlMapper;
import ai.neargo.shop.product.mapper.StoreSkuSqlMapper;
import ai.neargo.shop.product.service.impl.StoreSkuWrites;
import ai.neargo.shop.store.entity.PrdStoreSku;
import ai.neargo.shop.store.mapper.CatalogMappers.StoreSkuMapper;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.toolkit.GlobalConfigUtils;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/** 开库存行与门店价各写各的列（TDD-商品域对数量只读 AC2、AC4）。内存库，建表语句取自按设计 DDL 生成的测试脚本。 */
class StartStoreStockTest {

    private JdbcTemplate jdbc;
    private StockPortImpl stock;
    private StoreSkuWrites prices;
    private SkuSqlMapper skus;

    @BeforeEach
    void setUp() throws Exception {
        var source = new DriverManagerDataSource("jdbc:h2:mem:start-store-stock-" + UUID.randomUUID()
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
        jdbc = new JdbcTemplate(source);
        String script = Files.readString(Path.of("../shop-app/src/test/resources/schema-product-test.sql"));
        for (String table : new String[] {"prd_store_sku", "prd_sku"}) {
            var create = Pattern.compile("CREATE TABLE IF NOT EXISTS " + table + " \\(.*?\\n\\);", Pattern.DOTALL)
                    .matcher(script);
            assertThat(create.find()).as(table).isTrue();
            jdbc.execute(create.group());
        }
        var config = new MybatisConfiguration();
        config.setMapUnderscoreToCamelCase(true);
        GlobalConfigUtils.setGlobalConfig(config,
                GlobalConfigUtils.defaults().setBanner(false).setMetaObjectHandler(new AuditMetaObjectHandler()));
        config.addMapper(StoreSkuMapper.class);
        config.addMapper(StoreSkuSqlMapper.class);
        config.addMapper(SkuSqlMapper.class);
        var factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(source);
        factory.setConfiguration(config);
        var session = new SqlSessionTemplate(factory.getObject());
        var sql = session.getMapper(StoreSkuSqlMapper.class);
        skus = session.getMapper(SkuSqlMapper.class);
        prices = new StoreSkuWrites(session.getMapper(StoreSkuMapper.class), sql);
        stock = new StockPortImpl(skus, null, sql, null);
        stock.setStoreSkuWrites(prices);
    }

    @Test
    @DisplayName("★★ 这家店还没有这一行：建出来，从 0 开始，不带价")
    void opensANewRowAtZero() {
        stock.startStoreStock("E", "S", "SKU");
        assertThat(row()).containsEntry("entity_no", "E").containsEntry("market", "CN")
                .containsEntry("sellable_qty", 0).containsEntry("locked_qty", 0).containsEntry("price", null);
    }

    @Test
    @DisplayName("★★ 只设过门店价的行：补上库存，价不动")
    void keepsThePriceOfAPriceOnlyRow() {
        prices.insertReviving(priced(700L));
        assertThat(row()).containsEntry("sellable_qty", null).containsEntry("locked_qty", 0);
        stock.startStoreStock("E", "S", "SKU");
        assertThat(row()).containsEntry("sellable_qty", 0).containsEntry("price", 700L);
    }

    @Test
    @DisplayName("★★★ 已经有库存：一个数都不动")
    void leavesExistingStockAlone() {
        jdbc.update("INSERT INTO prd_store_sku(entity_no,store_no,sku_no,market,sellable_qty,locked_qty,version)"
                + " VALUES('E','S','SKU','CN',5,2,7)");
        stock.startStoreStock("E", "S", "SKU");
        assertThat(row()).containsEntry("sellable_qty", 5).containsEntry("locked_qty", 2).containsEntry("version", 7L);
    }

    @Test
    @DisplayName("★★ 唯一键被取消过的门店价行占着：复活它，旧价不带回来")
    void revivesACancelledPriceRow() {
        cancelledPrice();
        stock.startStoreStock("E", "S", "SKU");
        assertThat(row()).containsEntry("deleted", 0).containsEntry("sellable_qty", 0).containsEntry("price", null);
    }

    @Test
    @DisplayName("★★ 重新定门店价复活那一行：不顺带开库存")
    void pricingARevivedRowDoesNotStartStock() {
        cancelledPrice();
        prices.insertReviving(priced(900L));
        assertThat(row()).containsEntry("deleted", 0).containsEntry("price", 900L).containsEntry("sellable_qty", null)
                .containsEntry("locked_qty", 0);
    }

    @Test
    @DisplayName("★★★ 整行更新 SKU 不带已售件数：读出来之后又卖了的不会被盖回去")
    void updatingASkuRowNeverWritesTheSoldCount() {
        jdbc.update("INSERT INTO prd_sku(sku_no,goods_no,entity_no,market,price,presale_quota,sold_count)"
                + " VALUES('SKU','G','E','CN',500,10,1)");
        var read = skus.selectList(null).getFirst();
        assertThat(skus.lockPresale("SKU", 2)).isOne();
        read.setPresaleQuota(20);
        read.setVersion(null);
        assertThat(skus.updateById(read)).isOne();
        assertThat(jdbc.queryForMap("SELECT presale_quota,sold_count FROM prd_sku"))
                .containsEntry("presale_quota", 20).containsEntry("sold_count", 3);
    }

    private void cancelledPrice() {
        jdbc.update("INSERT INTO prd_store_sku(entity_no,store_no,sku_no,market,price,deleted)"
                + " VALUES('E','S','SKU','CN',700,1)");
    }

    private static PrdStoreSku priced(long price) {
        var row = new PrdStoreSku();
        row.setEntityNo("E");
        row.setStoreNo("S");
        row.setSkuNo("SKU");
        row.setMarket("CN");
        row.setPrice(price);
        return row;
    }

    private Map<String, Object> row() {
        return jdbc.queryForMap("SELECT entity_no,market,price,CAST(sellable_qty AS INT) sellable_qty,"
                + "CAST(locked_qty AS INT) locked_qty,CAST(deleted AS INT) deleted,version FROM prd_store_sku");
    }
}
