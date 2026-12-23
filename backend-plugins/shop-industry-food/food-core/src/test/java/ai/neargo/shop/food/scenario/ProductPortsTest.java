package ai.neargo.shop.food.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.neargo.shop.product.mapper.StoreCatalogSqlMapper;
import ai.neargo.shop.product.port.SpecValueCatalogQueryPortImpl;
import ai.neargo.shop.product.service.impl.MerchantSpecReader;
import ai.neargo.shop.spi.product.industry.IndustryGoodsPort;
import ai.neargo.shop.spi.product.industry.OptionSpecPort;
import ai.neargo.shop.spi.product.industry.StoreMenuPort;
import ai.neargo.shop.store.mapper.GoodsMappers.GoodsMapper;
import ai.neargo.shop.store.mapper.SpecMappers.SpecDimMapper;
import ai.neargo.shop.store.mapper.SpecMappers.SpecValueMapper;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.transaction.IllegalTransactionStateException;

/** 餐饮档案与零售数据同表：互相看不见、互相改不到。 */
class ProductPortsTest extends FoodWriteGuardFixture {

    @Test void retailSpecLibraryDoesNotSeeOptionGroups() {
        runner().withUserConfiguration(ProductTables.Ports.class).run(c -> {
            var f = prepare(c);
            ProductTables.create(f.sql());
            var options = c.getBean(OptionSpecPort.class);
            f.tx().executeWithoutResult(s -> {
                options.insertGroup(new OptionSpecPort.Group("E", "OG", "糖度", BigDecimal.ZERO, BigDecimal.ONE,
                        "ACTIVE", "{}", null, 0));
                options.replaceItems("E", "OG", List.of(new OptionSpecPort.Item("OG", "OI", "MODIFIER", "MOD",
                        BigDecimal.ZERO, BigDecimal.ONE, BigDecimal.ZERO, 0)));
            });
            assertThat(options.items("E", List.of("OG"))).hasSize(1);
            var template = c.getBean(SqlSessionTemplate.class);
            var dims = ProductTables.mapper(template, SpecDimMapper.class);
            var values = ProductTables.mapper(template, SpecValueMapper.class);
            var retail = new MerchantSpecReader(dims, values, ProductTables.mapper(template, GoodsMapper.class));
            assertThat(retail.activeByName("MERCHANT", "E", "糖度")).isNull();
            assertThat(retail.valuesOf("E", "OG")).isEmpty();
            assertThatThrownBy(() -> retail.requireMine("E", "OG"));
            assertThat(new SpecValueCatalogQueryPortImpl(dims, values).getValues("E", List.of("OI"))).isEmpty();
        });
    }

    @Test void profileAndRetailWritesKeepEachOthersColumns() {
        runner().withUserConfiguration(ProductTables.Ports.class).run(c -> {
            var f = prepare(c);
            ProductTables.create(f.sql());
            ProductTables.goods(f.sql(), "E", "G");
            f.sql().update("UPDATE prd_goods SET title='拿铁',version=7");
            var port = c.getBean(IndustryGoodsPort.class);
            f.tx().executeWithoutResult(s -> assertThat(port.createProfile("FNB",
                    new IndustryGoodsPort.Profile("E", "G", "{\"dishKind\":\"SINGLE\"}", 0))).isTrue());
            assertThat(f.sql().queryForObject("SELECT version FROM prd_goods", Long.class)).isEqualTo(7);
            var goods = ProductTables.mapper(c.getBean(SqlSessionTemplate.class), GoodsMapper.class);
            var row = goods.selectList(null).getFirst();
            f.tx().executeWithoutResult(s -> assertThat(port.updateProfile("FNB",
                    new IndustryGoodsPort.Profile("E", "G", "{\"dishKind\":\"BUNDLE\"}", 0))).isTrue());
            row.setTitle("美式");
            row.setIndustryExt(null);
            assertThat(goods.updateById(row)).isOne();
            var stored = port.profile("E", "FNB", "G", false);
            assertThat(stored.content()).contains("BUNDLE");
            assertThat(stored.version()).isOne();
            assertThat(f.sql().queryForObject("SELECT title FROM prd_goods", String.class)).isEqualTo("美式");
            f.tx().executeWithoutResult(s -> assertThat(port.updateProfile("FNB",
                    new IndustryGoodsPort.Profile("E", "G", "{}", 0))).as("旧版本写不进").isFalse());
            assertThatThrownBy(() -> port.updateProfile("FNB",
                    new IndustryGoodsPort.Profile("E", "G", "{}", 1)))
                    .isInstanceOf(IllegalTransactionStateException.class);
        });
    }

    @Test void retailCatalogDoesNotSeeMenus() {
        runner().withUserConfiguration(ProductTables.Ports.class).run(c -> {
            var f = prepare(c);
            ProductTables.create(f.sql());
            var retail = ProductTables.mapper(c.getBean(SqlSessionTemplate.class), StoreCatalogSqlMapper.class);
            ProductTables.menu(f.sql(), "E", "A", "MENU", "DRAFT");
            var menus = c.getBean(StoreMenuPort.class);
            f.tx().executeWithoutResult(s -> menus.release(menus.menu("E", "A", "MENU", true), release("R1", 1)));
            assertThat(retail.lockLatest("E", "A")).isNull();
            f.sql().update("INSERT INTO prd_store_catalog(entity_no,store_no,catalog_no,catalog_version_no,version_no,"
                    + "stage,status) VALUES('E','A','RETAIL','PCV1',1,'PUBLISHED','ENABLED')");
            assertThat(retail.lockLatest("E", "A").getCatalogNo()).isEqualTo("RETAIL");
            assertThat(menus.activeMenuNos("E", "A")).containsExactly("MENU");
            assertThat(menus.menu("E", "A", "RETAIL", false)).isNull();
        });
    }

    @Test void releasedMenuKeepsItsContentWhileTheDraftChanges() {
        runner().withUserConfiguration(ProductTables.Ports.class).run(c -> {
            var f = prepare(c);
            ProductTables.create(f.sql());
            ProductTables.menu(f.sql(), "E", "A", "MENU", "DRAFT");
            var menus = c.getBean(StoreMenuPort.class);
            f.tx().executeWithoutResult(s -> menus.release(menus.menu("E", "A", "MENU", true), release("R1", 1)));
            var first = f.sql().queryForMap(RELEASED, "R1");
            f.tx().executeWithoutResult(s -> {
                menus.replaceCategories("E", "A", "MENU", List.of(new StoreMenuPort.Category("C1", "热饮", 0,
                        List.of(item("I1", "G", 0), item("I2", "G2", 1))), new StoreMenuPort.Category("C2", "推荐", 1,
                        List.of(item("I3", "G", 0)))));
                assertThat(menus.update(menus.menu("E", "A", "MENU", true), "actor")).isTrue();
            });
            assertThat(menus.categories("E", "MENU")).as("同一商品可以放进两个分类")
                    .flatExtracting(StoreMenuPort.Category::items).extracting(StoreMenuPort.Item::itemNo)
                    .containsExactly("I1", "I2", "I3");
            assertThat(menus.categories("E", "MENU").getFirst().items().getFirst().skus())
                    .containsExactly(new StoreMenuPort.Sku("S", true, 900L, null));
            assertThat(f.sql().queryForMap(RELEASED, "R1")).isEqualTo(first);
            for (int sequence = 2; sequence < 4; sequence++) {
                int number = sequence;
                f.tx().executeWithoutResult(s -> menus.release(menus.menu("E", "A", "MENU", true),
                        release("R" + number, number)));
            }
            assertThat(f.sql().queryForList("SELECT CONCAT(stage,':',COALESCE(version_no,0)) FROM prd_store_catalog "
                    + "ORDER BY id", String.class)).containsExactly("DRAFT:0", "PREVIOUS:2", "PUBLISHED:3");
        });
    }

    private static final String RELEASED = "SELECT stage,version_no,name,frozen_content,snapshot_hash,effective_at "
            + "FROM prd_store_catalog WHERE catalog_version_no=?";

    private static StoreMenuPort.Release release(String number, long sequence) {
        return new StoreMenuPort.Release(number, sequence, LocalDateTime.of(2026, 10, 1, 0, 0), "{\"v\":1}",
                "a".repeat(64));
    }

    private static StoreMenuPort.Item item(String number, String goods, int sort) {
        return new StoreMenuPort.Item(number, goods, sort, true, "EXPLICIT", "REPLACE", List.of(),
                List.of(new StoreMenuPort.Sku("S", true, 900L, null)));
    }
}
