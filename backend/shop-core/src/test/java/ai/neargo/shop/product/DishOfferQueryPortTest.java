package ai.neargo.shop.product;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ai.neargo.shop.spi.pay.MarketPort;
import ai.neargo.shop.spi.product.InvManagedPort;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.config.PrimaryPersistenceConfiguration;
import ai.neargo.shop.store.mapper.GoodsMappers.GoodsMapper;
import ai.neargo.shop.store.mapper.GoodsMappers.SkuMapper;
import ai.neargo.shop.store.mapper.CatalogMappers.CatalogItemMapper;
import ai.neargo.shop.store.mapper.CatalogMappers.StoreCatalogMapper;
import ai.neargo.shop.store.mapper.CatalogMappers.StoreSkuMapper;
import ai.neargo.shop.product.port.DishOfferQueryPortImpl;
import ai.neargo.shop.store.entity.PrdGoods;
import ai.neargo.shop.store.entity.PrdSku;
import ai.neargo.shop.product.mapper.CatalogPriceSqlMapper;
import ai.neargo.shop.product.service.SkuListPrices;
import ai.neargo.shop.store.entity.PrdCatalogItem;
import ai.neargo.shop.store.entity.PrdCatalogItemSku;
import ai.neargo.shop.store.entity.PrdStoreCatalog;
import ai.neargo.shop.store.entity.PrdStoreSku;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import java.time.LocalDateTime;
import ai.neargo.shop.product.port.GoodsQueryPortImpl;
import ai.neargo.shop.product.service.StoreStockReader;
import ai.neargo.shop.spi.marketing.CampaignPort;
import java.util.Collection;
import java.util.Optional;
import java.util.Set;
import java.util.List;
import java.util.function.BiConsumer;
import java.util.Map;
import java.util.UUID;
import java.util.stream.IntStream;
import java.util.stream.Collectors;
import javax.sql.DataSource;
import org.apache.ibatis.session.SqlSessionFactory;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.mybatis.spring.mapper.MapperFactoryBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.ObjectMapper;

class DishOfferQueryPortTest {
    private void run(BiConsumer<ApplicationContext, JdbcTemplate> test) {
        new ApplicationContextRunner().withUserConfiguration(Fixture.class).withPropertyValues(
                "spring.datasource.url=jdbc:h2:mem:offers_" + UUID.randomUUID() + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE",
                "spring.datasource.username=sa", "spring.datasource.password=").run(c -> {
            assertThat(c).hasNotFailed();
            var sql = new JdbcTemplate(c.getBean(DataSource.class));
            for (Class<?> type : List.of(PrdGoods.class, PrdSku.class, PrdStoreSku.class,
                    PrdCatalogItem.class, PrdStoreCatalog.class, PrdCatalogItemSku.class)) createTable(sql, type);
            sql.update("INSERT INTO prd_goods(id,goods_no,entity_no,store_no,title,"
                    + "on_sale,audit_status,deleted) VALUES(1,'G','E','S','Dish',TRUE,'APPROVED',0)");
            sql.update("INSERT INTO prd_sku(id,sku_no,goods_no,entity_no,market,price,"
                    + "deleted) VALUES(1,'SKU','G','E','CN',500,0)");
            sql.update("INSERT INTO prd_store_sku(id,sku_no,entity_no,store_no,market,sellable_qty,locked_qty,deleted)"
                    + " VALUES(2,'SKU','E','','CN',10,2,0)");
            test.accept(c, sql);
        });
    }

    // Original snapshot selects complete entities. Fixture adds all mapped columns without inventing data.
    private static void createTable(JdbcTemplate sql, Class<?> type) {
        var table = TableInfoHelper.getTableInfo(type);
        String fields = table.getFieldList().stream().map(field -> {
            Class<?> value = field.getPropertyType();
            String sqlType = value == LocalDateTime.class ? "TIMESTAMP" : value == Boolean.class ? "BOOLEAN"
                    : Number.class.isAssignableFrom(value) ? "BIGINT" : "VARCHAR(1024)";
            return field.getColumn() + " " + sqlType;
        }).collect(Collectors.joining(","));
        sql.execute("CREATE TABLE " + table.getTableName() + " (id BIGINT PRIMARY KEY," + fields + ")");
    }

    @Test void reusesOriginalStoreFlashPriceAndAuthoritativeLockedStoreStock() {
        run((c, sql) -> {
            var port = c.getBean(DishOfferQueryPortImpl.class);
            var offer = port.getOffers("E", "S", List.of("SKU")).getFirst();
            assertThat(offer.priceMinor()).isEqualTo(500);
            assertThat(offer.currency()).isEqualTo("CNY");
            assertThat(offer.pricingStatus()).isEqualTo("KNOWN");
            assertThat(offer.available()).isEqualTo(8);
            assertThat(offer.stockStatus()).isEqualTo("KNOWN");
            // 门店价与店级库存同在 prd_store_sku 一行
            sql.update("INSERT INTO prd_store_sku(id,sku_no,entity_no,store_no,market,"
                    + "price,sellable_qty,locked_qty,deleted) VALUES(1,'SKU','E','S','CN',700,4,1,0)");
            assertThat(port.getOffers("E", "S", List.of("SKU")).getFirst().priceMinor()).isEqualTo(700);
            assertThat(port.getOffers("E", "S", List.of("SKU")).getFirst().available()).isEqualTo(3);
            when(c.getBean(CampaignPort.class).flashOffers(List.of("G")))
                    .thenReturn(Map.of("G", new CampaignPort.PriceOffer("FLASH1", 600L)));
            assertThat(port.getOffers("E", "S", List.of("SKU")).getFirst().priceMinor()).isEqualTo(600);
            assertThat(sql.queryForObject("SELECT sellable_qty FROM prd_store_sku WHERE id=1", Integer.class)).isEqualTo(4);
            sql.update("UPDATE prd_store_sku SET store_no='OTHER' WHERE id=1");
            assertThat(port.getOffers("E", "S", List.of("SKU")).getFirst().available()).isZero();
        });
    }

    /** 不记库存的菜不看商城库存：没有数也不算售完，与库存归库存服务管时一样 */
    @Test void untrackedDishIsNeverSoldOutByPlatformStock() {
        run((c, sql) -> {
            sql.update("UPDATE prd_store_sku SET sellable_qty=0,locked_qty=0");
            var port = c.getBean(DishOfferQueryPortImpl.class);
            assertThat(port.getOffers("E", "S", List.of("SKU")).getFirst().available()).isZero();
            doReturn(Set.of()).when(c.getBean(InvManagedPort.class)).managedSkus(any());
            var offer = port.getOffers("E", "S", List.of("SKU")).getFirst();
            assertThat(offer.available()).isNull();
            assertThat(offer.stockStatus()).isEqualTo("UNKNOWN");
            assertThat(offer.priceMinor()).isEqualTo(500);
        });
    }

    @Test void startingStoreStockInitializesMissingLockWithoutResettingReservations() {
        run((c, sql) -> {
            var stores = c.getBean(ai.neargo.shop.product.mapper.StoreSkuSqlMapper.class);
            var stock = new ai.neargo.shop.product.port.StockPortImpl(null, null, stores, null);
            stock.setStoreSkuWrites(
                    new ai.neargo.shop.product.service.impl.StoreSkuWrites(c.getBean(StoreSkuMapper.class), stores));
            sql.update("""
                    INSERT INTO prd_store_sku(id, sku_no, entity_no, store_no, market, price, deleted, version)
                    VALUES (3, 'SKU', 'E', 'S', 'CN', 700, 0, 0)
                    """);
            stock.startStoreStock("E", "S", "SKU");
            assertThat(sql.queryForObject("SELECT locked_qty FROM prd_store_sku WHERE id=3", Integer.class))
                    .isZero();
            sql.update("UPDATE prd_store_sku SET locked_qty=NULL WHERE id=3");
            assertThat(stores.setStock("S", "SKU", 8)).isOne();
            assertThat(stores.lockStock("S", "SKU", 2)).isOne();
            assertThat(stores.setStock("S", "SKU", 9)).isOne();
            assertThat(sql.queryForObject("SELECT locked_qty FROM prd_store_sku WHERE id=3", Integer.class))
                    .isEqualTo(2);
        });
    }

    @Test void entityBalanceLockConfirmReleaseAndRestoreLeaveStoreOverrideUntouched() {
        run((c, sql) -> {
            var stores = c.getBean(ai.neargo.shop.product.mapper.StoreSkuSqlMapper.class);
            sql.update("INSERT INTO prd_store_sku(id,sku_no,entity_no,store_no,market,price,sellable_qty,locked_qty,deleted)"
                    + " VALUES(1,'SKU','E','S','CN',700,3,1,0)");
            assertThat(stores.lockPool("SKU", 9)).isZero();
            assertThat(stores.lockPool("SKU", 8)).isOne();
            assertThat(stores.setPool("SKU", 9)).isZero();
            assertThat(stores.confirmPool("SKU", 3)).isOne();
            assertThat(stores.releasePool("SKU", 5)).isOne();
            assertThat(stores.restorePool("SKU", 4)).isOne();
            assertThat(sql.queryForMap("SELECT sellable_qty,locked_qty FROM prd_store_sku WHERE store_no=''"))
                    .containsEntry("sellable_qty", 11L).containsEntry("locked_qty", 2L);
            assertThat(stores.setStock("S", "SKU", 0)).isZero();
            assertThat(stores.setStock("S", "SKU", 6)).isOne();
            assertThat(sql.queryForMap("SELECT price,sellable_qty,locked_qty FROM prd_store_sku WHERE store_no='S'"))
                    .containsEntry("price", 700L).containsEntry("sellable_qty", 6L).containsEntry("locked_qty", 1L);
        });
    }

    @Test void noNullPriceOrForeignUnapprovedSkuCanBecomeAZeroPriceOffer() {
        run((c, sql) -> {
            var port = c.getBean(DishOfferQueryPortImpl.class);
            assertThat(port.getOffers("OTHER", "S", List.of("SKU"))).isEmpty();
            assertThat(port.getOffers("E", "OTHER", List.of("SKU"))).isEmpty();
            sql.update("UPDATE prd_sku SET price=NULL");
            var unknown = port.getOffers("E", "S", List.of("SKU")).getFirst();
            assertThat(unknown.priceMinor()).isNull();
            assertThat(unknown.currency()).isNull();
            assertThat(unknown.pricingStatus()).isEqualTo("UNAVAILABLE");
            sql.update("UPDATE prd_sku SET price=0");
            assertThat(port.getOffers("E", "S", List.of("SKU")).getFirst().priceMinor()).isZero();
            sql.update("UPDATE prd_goods SET audit_status='PENDING'");
            assertThat(port.getOffers("E", "S", List.of("SKU"))).isEmpty();
        });
    }

    @Test void ambiguousLegacyMultiMarketStockDoesNotMasqueradeAsCurrentCnAvailability() {
        run((c, sql) -> {
            sql.update("INSERT INTO prd_sku(id,sku_no,goods_no,entity_no,market,price,"
                    + "deleted) VALUES(2,'SKU','G','E','AE',900,0)");
            var offer = c.getBean(DishOfferQueryPortImpl.class).getOffers("E", "S", List.of("SKU")).getFirst();
            assertThat(offer.priceMinor()).isEqualTo(500);
            assertThat(offer.currency()).isEqualTo("CNY");
            assertThat(offer.stockStatus()).isEqualTo("UNKNOWN");
            assertThat(offer.available()).isNull();
        });
    }

    @Test void taiwanDeploymentLabelsItsOwnPriceRowInTaiwanDollarsAndNeverFallsBackToCny() {
        run((c, sql) -> {
            sql.update("INSERT INTO prd_sku(id,sku_no,goods_no,entity_no,market,price,"
                    + "deleted) VALUES(2,'SKU','G','E','TW',900,0)");
            var port = new DishOfferQueryPortImpl(c.getBean(SkuMapper.class), c.getBean(GoodsMapper.class),
                    c.getBean(GoodsQueryPortImpl.class), c.getBean(SkuListPrices.class),
                    c.getBean(StoreStockReader.class), c.getBean(InvManagedPort.class), "PLATFORM");
            ReflectionTestUtils.invokeMethod(c.getBean(GoodsQueryPortImpl.class), "setHomeMarket", "TW");
            ReflectionTestUtils.invokeMethod(port, "setHomeMarket", "TW");
            assertThatThrownBy(() -> port.getOffers("E", "S", List.of("SKU")))
                    .isInstanceOf(IllegalStateException.class);
            var markets = mock(MarketPort.class);
            when(markets.find("TW")).thenReturn(Optional.of(
                    new MarketPort.MarketBrief("TW", "Taiwan", "TWD", 2, "Asia/Taipei", 4.4, true)));
            ReflectionTestUtils.invokeMethod(port, "setMarkets", markets);
            var offer = port.getOffers("E", "S", List.of("SKU")).getFirst();
            assertThat(offer.priceMinor()).isEqualTo(900);
            assertThat(offer.currency()).isEqualTo("TWD");
        });
    }

    @Test void unknownAuthorityNeverUsesDefaultUnlimitedStockAndBoundsInput() {
        run((c, sql) -> {
            for (String authority : List.of("DUAL", "INVENTORY", "unexpected")) {
                var port = new DishOfferQueryPortImpl(c.getBean(SkuMapper.class), c.getBean(GoodsMapper.class),
                        c.getBean(GoodsQueryPortImpl.class), c.getBean(SkuListPrices.class),
                    c.getBean(StoreStockReader.class), c.getBean(InvManagedPort.class), authority);
                var offer = port.getOffers("E", "S", List.of("SKU")).getFirst();
                assertThat(offer.available()).isNull();
                assertThat(offer.stockStatus()).isEqualTo("UNKNOWN");
            }
            assertThatThrownBy(() -> c.getBean(DishOfferQueryPortImpl.class)
                    .getOffers("E", "S", List.of("SKU", "SKU"))).isInstanceOf(BizException.class);
            assertThatThrownBy(() -> c.getBean(DishOfferQueryPortImpl.class).getOffers("E", "S",
                    IntStream.range(0, 101).mapToObj(i -> "SKU" + i).toList()))
                    .isInstanceOf(BizException.class);
        });
    }

    @Configuration(proxyBeanMethods=false)
    @Import(PrimaryPersistenceConfiguration.class)
    static class Fixture {
        @Bean SqlSessionTemplate session(SqlSessionFactory factory) { return new SqlSessionTemplate(factory); }
        private static <T> MapperFactoryBean<T> mapper(Class<T> type, SqlSessionTemplate session) {
            var factory = new MapperFactoryBean<>(type); factory.setSqlSessionTemplate(session); return factory;
        }
        @Bean MapperFactoryBean<SkuMapper> skus(SqlSessionTemplate s) { return mapper(SkuMapper.class, s); }
        @Bean MapperFactoryBean<GoodsMapper> goods(SqlSessionTemplate s) { return mapper(GoodsMapper.class, s); }
        @Bean MapperFactoryBean<StoreSkuMapper> prices(SqlSessionTemplate s) {
            return mapper(StoreSkuMapper.class, s);
        }
        @Bean MapperFactoryBean<CatalogItemMapper> storeGoods(SqlSessionTemplate s) {
            return mapper(CatalogItemMapper.class, s);
        }
        @Bean MapperFactoryBean<StoreCatalogMapper> catalogs(SqlSessionTemplate s) {
            return mapper(StoreCatalogMapper.class, s);
        }
        @Bean MapperFactoryBean<CatalogPriceSqlMapper> catalogPrices(SqlSessionTemplate s) {
            return mapper(CatalogPriceSqlMapper.class, s);
        }
        @Bean SkuListPrices listPrices(StoreSkuMapper p, CatalogPriceSqlMapper c) { return new SkuListPrices(p, c); }
        @Bean CampaignPort campaigns() { return mock(CampaignPort.class); }
        @Bean MapperFactoryBean<ai.neargo.shop.product.mapper.StoreSkuSqlMapper> storeSkuSql(SqlSessionTemplate s) {
            return mapper(ai.neargo.shop.product.mapper.StoreSkuSqlMapper.class, s);
        }
        @Bean MapperFactoryBean<ai.neargo.shop.product.mapper.SkuSqlMapper> skuSql(SqlSessionTemplate s) {
            return mapper(ai.neargo.shop.product.mapper.SkuSqlMapper.class, s);
        }
        @Bean StoreStockReader stocks(ai.neargo.shop.product.mapper.SkuSqlMapper s, ai.neargo.shop.product.mapper.StoreSkuSqlMapper st) {
            return new StoreStockReader(s, st);
        }
        @Bean GoodsQueryPortImpl original(SkuMapper s, GoodsMapper g, SkuListPrices p, CatalogItemMapper sg,
                CampaignPort c, StoreStockReader st) {
            return new GoodsQueryPortImpl(s,g,new ObjectMapper(),p,sg,c,st);
        }
        @Bean DishOfferQueryPortImpl offers(SkuMapper s, GoodsMapper g, GoodsQueryPortImpl p, SkuListPrices l,
                StoreStockReader st, InvManagedPort managed) {
            return new DishOfferQueryPortImpl(s, g, p, l, st, managed, "PLATFORM");
        }
        /** 没另外说的都记库存 */
        @Bean InvManagedPort managed() {
            var managed = mock(InvManagedPort.class);
            when(managed.managedSkus(any())).thenAnswer(call -> Set.copyOf((Collection<String>) call.getArgument(0)));
            return managed;
        }
    }
}
