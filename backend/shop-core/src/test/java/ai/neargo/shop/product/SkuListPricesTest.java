package ai.neargo.shop.product;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ai.neargo.shop.common.config.PrimaryPersistenceConfiguration;
import ai.neargo.shop.common.pricing.PriceTaxMode;
import ai.neargo.shop.product.mapper.CatalogPriceSqlMapper;
import ai.neargo.shop.product.mapper.ServiceDefinitionSqlMapper;
import ai.neargo.shop.product.mapper.SkuSqlMapper;
import ai.neargo.shop.product.port.CatalogPriceSourcePortImpl;
import ai.neargo.shop.product.port.DishOfferQueryPortImpl;
import ai.neargo.shop.product.port.GoodsQueryPortImpl;
import ai.neargo.shop.product.port.ServiceGoods;
import ai.neargo.shop.product.port.ServiceProductFactsPortImpl;
import ai.neargo.shop.product.service.SkuListPrices;
import ai.neargo.shop.product.service.SkuListPrices.ListPrice;
import ai.neargo.shop.product.service.StoreStockReader;
import ai.neargo.shop.spi.marketing.CampaignPort;
import ai.neargo.shop.spi.pay.MarketPort;
import ai.neargo.shop.spi.product.CatalogPriceSourcePort;
import ai.neargo.shop.spi.product.SkuPriceSource;
import ai.neargo.shop.spi.trade.PricingTaxSettingPort;
import ai.neargo.shop.spi.user.MerchantQueryPort;
import ai.neargo.shop.spi.user.StoreDirectoryPort;
import ai.neargo.shop.store.entity.PrdCatalogItem;
import ai.neargo.shop.store.entity.PrdCatalogItemSku;
import ai.neargo.shop.store.entity.PrdGoods;
import ai.neargo.shop.store.entity.PrdServiceDefinition;
import ai.neargo.shop.store.entity.PrdSku;
import ai.neargo.shop.store.entity.PrdStoreCatalog;
import ai.neargo.shop.store.entity.PrdStoreSku;
import ai.neargo.shop.store.mapper.CatalogMappers.CatalogItemMapper;
import ai.neargo.shop.store.mapper.CatalogMappers.StoreCatalogMapper;
import ai.neargo.shop.store.mapper.CatalogMappers.StoreSkuMapper;
import ai.neargo.shop.store.mapper.GoodsMappers.GoodsMapper;
import ai.neargo.shop.store.mapper.GoodsMappers.SkuMapper;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiConsumer;
import javax.sql.DataSource;
import org.apache.ibatis.session.SqlSessionFactory;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.ObjectMapper;

/** 取价顺序（TDD-取价顺序统一）：三层的先后、每层怎样算没有、四个取价的口给同一个价。 */
class SkuListPricesTest {

    private static final Instant NOW = Instant.parse("2026-12-23T08:00:00Z");

    /** 四个口 */
    private record Ports(SkuListPrices prices, GoodsQueryPortImpl goods, DishOfferQueryPortImpl dishes,
            ServiceProductFactsPortImpl services, CatalogPriceSourcePort catalog, CampaignPort campaigns) {
    }

    @Test
    void anEarlierLayerWinsAndOnlyAnUnsetPriceFallsThrough() {
        assertThat(SkuListPrices.pick(300L, 400L, 500L)).isEqualTo(new ListPrice(300L, SkuPriceSource.CATALOG_PRICE));
        assertThat(SkuListPrices.pick(null, 400L, 500L)).isEqualTo(new ListPrice(400L, SkuPriceSource.STORE_PRICE));
        assertThat(SkuListPrices.pick(null, null, 500L)).isEqualTo(new ListPrice(500L, SkuPriceSource.ENTITY_SKU));
        // 0 是有价：卖 0 元，不往后看
        assertThat(SkuListPrices.pick(0L, 400L, 500L).amount()).isZero();
        assertThat(SkuListPrices.pick(null, 0L, 500L).amount()).isZero();
        var none = SkuListPrices.pick(null, null, null);
        assertThat(none.known()).isFalse();
        assertThat(none.orZero()).isZero();
    }

    @Test
    void allFourPortsGiveTheSameListPriceAtEveryLayer() {
        run((ports, sql) -> {
            everyPortGives(ports, 500, SkuPriceSource.ENTITY_SKU);
            assertThat(ports.goods().storePrices(Map.of("E", "S"), List.of("SKU"))).isEmpty();

            storePrice(sql, "S", 400L);
            everyPortGives(ports, 400, SkuPriceSource.STORE_PRICE);
            assertThat(ports.goods().storePrices(Map.of("E", "S"), List.of("SKU"))).isEqualTo(Map.of("SKU", 400L));

            catalog(sql, 1, 1, "2026-12-01 00:00:00", 300L);
            everyPortGives(ports, 300, SkuPriceSource.CATALOG_PRICE);
            assertThat(ports.goods().storePrices(Map.of("E", "S"), List.of("SKU"))).isEqualTo(Map.of("SKU", 300L));

            // 目录里标 0 就是卖 0 元
            sql.update("UPDATE prd_catalog_item_sku SET price=0");
            everyPortGives(ports, 0, SkuPriceSource.CATALOG_PRICE);
            // 目录里没填价，看门店价
            sql.update("UPDATE prd_catalog_item_sku SET price=NULL");
            everyPortGives(ports, 400, SkuPriceSource.STORE_PRICE);
        });
    }

    @Test
    void aSkuWithNoPriceAtAnyLayerIsReportedAsUnpricedWhereThePortCanSayIt() {
        run((ports, sql) -> {
            sql.update("UPDATE prd_sku SET price=NULL");
            var fact = ports.catalog().capture(request()).prices().getFirst();
            assertThat(fact.amountMinor()).isNull();
            assertThat(fact.status()).isEqualTo("UNAVAILABLE");
            assertThat(ports.dishes().getOffers("E", "S", List.of("SKU")).getFirst().priceMinor()).isNull();
            // 目录里标了价，就不再是没有价
            catalog(sql, 1, 1, "2026-12-01 00:00:00", 300L);
            everyPortGives(ports, 300, SkuPriceSource.CATALOG_PRICE);
        });
    }

    @Test
    void aCatalogPriceCountsOnlyWhileItsCatalogIsInForce() {
        run((ports, sql) -> {
            catalog(sql, 1, 1, "2026-12-01 00:00:00", 300L);
            for (String off : List.of(
                    "UPDATE prd_store_catalog SET status='DISABLED'",
                    "UPDATE prd_store_catalog SET stage='DRAFT'",
                    "UPDATE prd_store_catalog SET catalog_type='TIME'",
                    "UPDATE prd_store_catalog SET order_sources='[\"DELIVERY\"]'",
                    "UPDATE prd_store_catalog SET fulfillments='[\"PICKUP\"]'",
                    "UPDATE prd_store_catalog SET effective_at='2026-12-23 08:00:01'",
                    "UPDATE prd_store_catalog SET valid_from='2026-12-24',timezone='UTC'",
                    "UPDATE prd_store_catalog SET valid_to='2026-12-22',timezone='UTC'",
                    "UPDATE prd_store_catalog SET deleted=1",
                    "UPDATE prd_catalog_item SET enabled=0 WHERE catalog_version_no<>''",
                    "UPDATE prd_catalog_item_sku SET deleted=1",
                    "UPDATE prd_store_catalog SET store_no='OTHER'")) {
                sql.update(off);
                assertThat(ports.prices().catalogPrices("S", List.of("SKU"))).as(off).isEmpty();
                sql.update("UPDATE prd_store_catalog SET status='ENABLED',stage='PUBLISHED',catalog_type='STANDARD',"
                        + "order_sources='[]',fulfillments=NULL,effective_at='2026-12-01 00:00:00',"
                        + "valid_from='2026-12-23',valid_to='2026-12-23',timezone='UTC',deleted=0,store_no='S'");
                sql.update("UPDATE prd_catalog_item SET enabled=1");
                sql.update("UPDATE prd_catalog_item_sku SET deleted=0");
                assertThat(ports.prices().catalogPrices("S", List.of("SKU"))).as("复原后").containsEntry("SKU", 300L);
            }
            // 起止日按目录自己的时区：这一刻在檀香山还是 22 日，没到起始日
            sql.update("UPDATE prd_store_catalog SET timezone='Pacific/Honolulu'");
            assertThat(ports.prices().catalogPrices("S", List.of("SKU"))).isEmpty();
        });
    }

    @Test
    void onlyTheLatestVersionInForceCountsAndTheHigherPriorityCatalogWins() {
        run((ports, sql) -> {
            catalog(sql, 1, 1, "2026-12-01 00:00:00", 300L);
            catalog(sql, 2, 2, "2026-12-10 00:00:00", 280L);
            catalog(sql, 3, 3, "2027-01-01 00:00:00", 100L);
            assertThat(ports.prices().catalogPrices("S", List.of("SKU"))).containsEntry("SKU", 280L);
            // 新一版没给它标价，不回头找旧版
            sql.update("UPDATE prd_catalog_item_sku SET price=NULL WHERE catalog_item_no='I2'");
            assertThat(ports.prices().catalogPrices("S", List.of("SKU"))).isEmpty();

            sql.update("UPDATE prd_catalog_item_sku SET price=280 WHERE catalog_item_no='I2'");
            catalog(sql, 4, 1, "2026-12-01 00:00:00", 260L);
            sql.update("UPDATE prd_store_catalog SET catalog_no='OTHER_CATALOG' WHERE catalog_version_no='V4'");
            sql.update("UPDATE prd_store_catalog SET priority=1 WHERE catalog_version_no='V2'");
            assertThat(ports.prices().catalogPrices("S", List.of("SKU"))).containsEntry("SKU", 280L);
            sql.update("UPDATE prd_store_catalog SET priority=2 WHERE catalog_version_no='V4'");
            assertThat(ports.prices().catalogPrices("S", List.of("SKU"))).containsEntry("SKU", 260L);
        });
    }

    @Test
    void pricesOfAnotherStoreEntityOrMarketNeverLeakIn() {
        run((ports, sql) -> {
            storePrice(sql, "OTHER", 10L);
            sql.update("INSERT INTO prd_store_sku(id,sku_no,entity_no,store_no,market,price,deleted)"
                    + " VALUES(90,'SKU','E','S','AE',20,0),(91,'SKU','FOREIGN','S','CN',30,0)");
            assertThat(ports.goods().storePrices(Map.of("E", "S"), List.of("SKU"))).isEmpty();
            assertThat(ports.goods().storePrices(Map.of("E", "OTHER"), List.of("SKU"))).isEqualTo(Map.of("SKU", 10L));
        });
    }

    /** 报价读标价，其余调用方照旧读成交价：特价来了、去了，标价都不动（TDD-试算与报价统一 §6.5） */
    @Test
    void theListPriceStaysWhatItWasBeforeTheFlashOffer() {
        run((ports, sql) -> {
            storePrice(sql, "S", 400L);
            var before = ports.goods().snapshot(List.of("SKU"), Map.of("E", "S")).get("SKU");
            assertThat(List.of(before.price(), before.listPrice(), before.priceDiscountMinor())).containsExactly(400L, 400L, 0L);

            var offer = Map.of("G", new CampaignPort.PriceOffer("FLASH", 350));
            when(ports.campaigns().flashOffers(anyList())).thenReturn(offer);
            when(ports.campaigns().bookingFlashOffers(any(), any(), anyList())).thenReturn(offer);
            for (var sold : List.of(ports.goods().snapshot(List.of("SKU"), Map.of("E", "S")).get("SKU"),
                    ports.goods().bookingSnapshot("E", "S", "SKU"))) {
                assertThat(sold.price()).isEqualTo(350);
                assertThat(sold.priceActivityNo()).isEqualTo("FLASH");
                assertThat(sold.priceDiscountMinor()).isEqualTo(50);
                assertThat(sold.listPrice()).isEqualTo(400);
            }

            // 特价不比标价低，就没有特价
            catalog(sql, 1, 1, "2026-12-01 00:00:00", 300L);
            var cheaper = ports.goods().snapshot(List.of("SKU"), Map.of("E", "S")).get("SKU");
            assertThat(cheaper.priceActivityNo()).isNull();
            assertThat(List.of(cheaper.price(), cheaper.listPrice())).containsExactly(300L, 300L);
        });
    }

    private static void everyPortGives(Ports ports, long amount, SkuPriceSource source) {
        assertThat(ports.goods().snapshot(List.of("SKU"), Map.of("E", "S")).get("SKU").price()).isEqualTo(amount);
        assertThat(ports.dishes().getOffers("E", "S", List.of("SKU")).getFirst().priceMinor()).isEqualTo(amount);
        assertThat(ports.services().get("E", "S", "SKU").priceMinor()).isEqualTo(amount);
        var fact = ports.catalog().capture(request()).prices().getFirst();
        assertThat(fact.amountMinor()).isEqualTo(amount);
        assertThat(fact.sourceKind()).isEqualTo(source.name());
    }

    private static CatalogPriceSourcePort.Request request() {
        return new CatalogPriceSourcePort.Request("E", "S", List.of("SKU"));
    }

    private static void storePrice(JdbcTemplate sql, String store, long price) {
        sql.update("INSERT INTO prd_store_sku(id,sku_no,entity_no,store_no,market,price,version,deleted)"
                + " VALUES(?,'SKU','E',?,'CN',?,1,0)", 10 + store.length(), store, price);
    }

    /** 一版已发布的目录，里面一个条目给 SKU 标价 */
    private static void catalog(JdbcTemplate sql, int id, int version, String effectiveAt, Long price) {
        sql.update("INSERT INTO prd_store_catalog(id,tenant_no,entity_no,store_no,catalog_no,catalog_version_no,stage,"
                + "version_no,effective_at,version,deleted) VALUES(?,'MAIN','E','S','S',?,'PUBLISHED',?,?,0,0)",
                id, "V" + id, version, effectiveAt);
        sql.update("INSERT INTO prd_catalog_item(id,tenant_no,entity_no,store_no,catalog_item_no,catalog_version_no,"
                + "goods_no,enabled,version,deleted) VALUES(?,'MAIN','E','S',?,?,'G',1,0,0)", id, "I" + id, "V" + id);
        sql.update("INSERT INTO prd_catalog_item_sku(id,tenant_no,entity_no,catalog_item_no,sku_no,selection_mode,price,"
                + "version,deleted) VALUES(?,'MAIN','E',?,'SKU','EXPLICIT',?,0,0)", id, "I" + id, price);
    }

    private static void run(BiConsumer<Ports, JdbcTemplate> test) {
        new ApplicationContextRunner().withUserConfiguration(Fixture.class).withPropertyValues(
                "spring.datasource.url=jdbc:h2:mem:list_price_" + UUID.randomUUID() + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE",
                "spring.datasource.username=sa", "spring.datasource.password=").run(c -> {
            assertThat(c).hasNotFailed();
            var sql = new JdbcTemplate(c.getBean(DataSource.class));
            for (Class<?> type : List.of(PrdGoods.class, PrdSku.class, PrdStoreSku.class, PrdStoreCatalog.class,
                    PrdCatalogItem.class, PrdCatalogItemSku.class)) {
                CatalogPriceSourcePortTest.createTable(sql, type);
            }
            sql.update("INSERT INTO prd_goods(id,tenant_no,goods_no,entity_no,store_no,title,type,on_sale,audit_status,version,deleted)"
                    + " VALUES(1,'MAIN','G','E','S','Wash','SERVICE',1,'APPROVED',3,0)");
            sql.update("INSERT INTO prd_sku(id,tenant_no,sku_no,goods_no,entity_no,market,price,version,deleted)"
                    + " VALUES(1,'MAIN','SKU','G','E','CN',500,7,0)");
            test.accept(c.getBean(Ports.class), sql);
        });
    }

    @Configuration(proxyBeanMethods = false)
    @Import(PrimaryPersistenceConfiguration.class)
    static class Fixture {

        @Bean
        SqlSessionTemplate session(SqlSessionFactory factory) {
            for (Class<?> type : List.of(SkuMapper.class, GoodsMapper.class, StoreSkuMapper.class,
                    CatalogItemMapper.class, StoreCatalogMapper.class, CatalogPriceSqlMapper.class)) {
                if (!factory.getConfiguration().hasMapper(type)) {
                    factory.getConfiguration().addMapper(type);
                }
            }
            return new SqlSessionTemplate(factory);
        }

        @Bean
        Ports ports(SqlSessionTemplate s, PlatformTransactionManager manager) {
            var clock = Clock.fixed(NOW, ZoneOffset.UTC);
            var skus = s.getMapper(SkuMapper.class);
            var goods = s.getMapper(GoodsMapper.class);
            var storeSkus = s.getMapper(StoreSkuMapper.class);
            var items = s.getMapper(CatalogItemMapper.class);
            var stock = mock(StoreStockReader.class);
            var prices = new SkuListPrices(storeSkus, s.getMapper(CatalogPriceSqlMapper.class), clock);
            var campaigns = mock(CampaignPort.class);
            var quotes = new GoodsQueryPortImpl(skus, goods, new ObjectMapper(), prices, items, campaigns, stock);
            quotes.setSkuSql(mock(SkuSqlMapper.class));
            return new Ports(prices, quotes,
                    new DishOfferQueryPortImpl(skus, goods, quotes, prices, stock, Set::copyOf, "PLATFORM"),
                    new ServiceProductFactsPortImpl(new ServiceGoods(skus, goods), definitions(), quotes),
                    new CatalogPriceSourcePortImpl(skus, goods, storeSkus, prices, items, stores(), merchants(), markets(),
                            taxes(), manager, clock), campaigns);
        }

        /** 时长不是这里要测的：给一个固定值 */
        private static ServiceDefinitionSqlMapper definitions() {
            var definition = new PrdServiceDefinition();
            definition.setDurationMin(30);
            var mapper = mock(ServiceDefinitionSqlMapper.class);
            when(mapper.current(any(), any())).thenReturn(definition);
            return mapper;
        }

        private static StoreDirectoryPort stores() {
            var port = mock(StoreDirectoryPort.class);
            when(port.cards(anyList())).thenReturn(Map.of("S", new StoreDirectoryPort.StoreCard(
                    "S", "Store", "E", null, "ACTIVE", true, null, null, null, null, 0, 0)));
            return port;
        }

        private static MerchantQueryPort merchants() {
            var port = mock(MerchantQueryPort.class);
            when(port.marketOf("E")).thenReturn("CN");
            return port;
        }

        private static MarketPort markets() {
            var port = mock(MarketPort.class);
            when(port.find("CN")).thenReturn(Optional.of(new MarketPort.MarketBrief("CN", "China", "CNY", 2, "UTC", 1, true)));
            return port;
        }

        private static PricingTaxSettingPort taxes() {
            var port = mock(PricingTaxSettingPort.class);
            when(port.resolve(any())).thenReturn(CatalogPriceSourcePortTest.tax(500, PriceTaxMode.EXCLUSIVE, 2));
            return port;
        }
    }
}
