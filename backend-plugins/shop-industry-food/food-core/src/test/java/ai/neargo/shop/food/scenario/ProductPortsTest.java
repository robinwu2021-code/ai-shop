package ai.neargo.shop.food.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.neargo.shop.product.mapper.StoreCatalogSqlMapper;
import ai.neargo.shop.product.port.SpecValueCatalogQueryPortImpl;
import ai.neargo.shop.product.service.impl.MerchantSpecReader;
import ai.neargo.shop.spi.product.industry.BundlePort;
import ai.neargo.shop.spi.product.industry.IndustryGoodsPort;
import ai.neargo.shop.spi.product.industry.ModifierPort;
import ai.neargo.shop.spi.product.industry.OptionSpecPort;
import ai.neargo.shop.spi.product.industry.SalesQuotaPort;
import ai.neargo.shop.spi.product.industry.StationRoutePort;
import ai.neargo.shop.spi.product.industry.StoreMenuPort;
import ai.neargo.shop.store.entity.PrdSpecDim;
import ai.neargo.shop.store.mapper.GoodsMappers.GoodsMapper;
import ai.neargo.shop.store.mapper.SpecMappers.SpecDimMapper;
import ai.neargo.shop.store.mapper.SpecMappers.SpecValueMapper;
import java.math.BigDecimal;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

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

    /** 加锁的读出了事务锁就放掉，等于没锁：没开商品事务要当场报错，不加锁的照读 */
    @Test void lockingReadsNeedTheCallersTransaction() {
        runner().withUserConfiguration(ProductTables.Ports.class).run(c -> {
            var f = prepare(c);
            ProductTables.create(f.sql());
            var options = c.getBean(OptionSpecPort.class);
            var menus = c.getBean(StoreMenuPort.class);
            var goods = c.getBean(IndustryGoodsPort.class);
            var routes = c.getBean(StationRoutePort.class);
            var quotas = c.getBean(SalesQuotaPort.class);
            Map<String, Consumer<Boolean>> reads = new LinkedHashMap<>();
            reads.put("选项组", lock -> options.group("E", "OG", lock));
            reads.put("选项", lock -> options.item("E", "OI", lock));
            reads.put("商品挂的组", lock -> options.linksOfGoods("E", "G", lock));
            reads.put("组挂的商品", lock -> options.linksOfGroup("E", "OG", lock));
            reads.put("菜单", lock -> menus.menu("E", "S", "M", lock));
            reads.put("行业档案", lock -> goods.profile("E", "FOOD", "G", lock));
            reads.put("出品站路由", lock -> routes.routesOfSku("E", "S", "SKU", lock));
            reads.put("限量", lock -> quotas.uncleared("E", "S", List.of("SKU"), lock));
            reads.forEach((name, read) -> {
                assertThatThrownBy(() -> read.accept(true)).as(name)
                        .isInstanceOf(IllegalTransactionStateException.class);
                read.accept(false);
                f.tx().executeWithoutResult(s -> read.accept(true));
            });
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

    @Test void bundleDraftKeepsItsOwnVersionAndRefusesForeignNumbers() {
        runner().withUserConfiguration(ProductTables.Ports.class).run(c -> {
            var f = prepare(c);
            ProductTables.create(f.sql());
            var bundles = c.getBean(BundlePort.class);
            var definition = new BundlePort.Definition(
                    List.of(new BundlePort.Group("BG", "主食", BigDecimal.ZERO, BigDecimal.ONE, "BASE", 0)),
                    List.of(new BundlePort.Choice("BC", "BG", "SIDE", new BigDecimal("1.500"), "DIFF_BASE",
                            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ONE, 0)));
            f.tx().executeWithoutResult(s -> {
                bundles.insertHead(new BundlePort.Head("E", "MEAL", 0, "DRAFT", null, 0));
                bundles.insertHead(new BundlePort.Head("E", "OTHER", 0, "DRAFT", null, 0));
                bundles.replaceDefinition("E", "MEAL", definition);
                assertThat(bundles.updateHead(new BundlePort.Head("E", "MEAL", 1, "ACTIVE", "REV", 0))).isTrue();
                assertThat(bundles.updateHead(new BundlePort.Head("E", "MEAL", 9, "DRAFT", null, 0)))
                        .as("旧版本写不进").isFalse();
                assertThat(bundles.usedAsMember("E", "SIDE")).isTrue();
                assertThat(bundles.usedAsMember("E", "BASE")).isTrue();
                assertThat(bundles.usedAsMember("X", "SIDE")).isFalse();
            });
            assertThat(bundles.head("E", "MEAL", false))
                    .isEqualTo(new BundlePort.Head("E", "MEAL", 1, "ACTIVE", "REV", 1));
            assertThat(bundles.definition("E", "MEAL")).usingRecursiveComparison()
                    .withComparatorForType(BigDecimal::compareTo, BigDecimal.class).isEqualTo(definition);
            assertThat(bundles.definition("E", "MEAL").choices().getFirst().unitsPerPick()).hasToString("1.500");
            assertThat(bundles.page("E", 2, 1).rows()).extracting(BundlePort.Head::skuNo).containsExactly("OTHER");
            assertThat(bundles.page("E", 1, 1).total()).isEqualTo(2);
            assertThat(bundles.heads("E", List.of("OTHER", "SIDE", "MEAL"), false))
                    .extracting(BundlePort.Head::skuNo).containsExactly("MEAL", "OTHER");
            assertThat(bundles.head("X", "MEAL", false)).isNull();
            assertThat(bundles.definition("X", "MEAL").groups()).isEmpty();
            for (String[] thief : new String[][] {{"E", "OTHER"}, {"X", "MEAL"}}) {
                assertThatThrownBy(() -> f.tx().executeWithoutResult(s ->
                        bundles.replaceDefinition(thief[0], thief[1], definition)))
                        .isInstanceOf(DuplicateKeyException.class);
            }
            assertThatThrownBy(() -> bundles.replaceDefinition("E", "MEAL", definition))
                    .isInstanceOf(IllegalTransactionStateException.class);
            assertThatThrownBy(() -> bundles.head("E", "MEAL", true)).as("没有事务就锁不住")
                    .isInstanceOf(IllegalTransactionStateException.class);
            assertThatThrownBy(() -> bundles.heads("E", List.of("MEAL"), true))
                    .isInstanceOf(IllegalTransactionStateException.class);
            f.tx().executeWithoutResult(s -> bundles.replaceDefinition("E", "MEAL",
                    new BundlePort.Definition(List.of(), List.of())));
            assertThat(f.sql().queryForObject("SELECT COUNT(*) FROM prd_bundle_choice", Integer.class))
                    .as("真删，编号能再用").isZero();
            assertThat(ProductTables.mapper(c.getBean(SqlSessionTemplate.class), SpecDimMapper.class)
                    .selectList(null)).extracting(PrdSpecDim::getScope).containsOnly("MCH_BUNDLE");
        });
    }

    @Test void bundleDefinitionOfAnotherTenantIsNeitherReadNorDeleted() {
        runner().withUserConfiguration(ProductTables.Ports.class).run(c -> {
            var f = prepare(c);
            ProductTables.create(f.sql());
            var bundles = c.getBean(BundlePort.class);
            f.tx().executeWithoutResult(s -> bundles.replaceDefinition("E", "MEAL", new BundlePort.Definition(
                    List.of(new BundlePort.Group("BG", "主食", BigDecimal.ZERO, BigDecimal.ONE, "BASE", 0)),
                    List.of(new BundlePort.Choice("BC", "BG", "SIDE", BigDecimal.ONE, "INCLUDED",
                            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ONE, 0)))));
            f.sql().update("UPDATE prd_bundle_group SET tenant_no='OTHER'");
            f.sql().update("UPDATE prd_bundle_choice SET tenant_no='OTHER'");
            assertThat(bundles.definition("E", "MEAL").groups()).isEmpty();
            f.tx().executeWithoutResult(s -> {
                assertThat(bundles.usedAsMember("E", "SIDE")).isFalse();
                assertThat(bundles.usedAsMember("E", "BASE")).isFalse();
                bundles.replaceDefinition("E", "MEAL", new BundlePort.Definition(List.of(), List.of()));
            });
            assertThat(f.sql().queryForObject("SELECT COUNT(*) FROM prd_bundle_group", Integer.class)).isOne();
            f.sql().update("UPDATE prd_bundle_group SET tenant_no='MAIN'");
            assertThat(bundles.definition("E", "MEAL").choices()).as("组是自己的，可选项不是").isEmpty();
            f.tx().executeWithoutResult(s -> bundles.replaceDefinition("E", "MEAL",
                    new BundlePort.Definition(List.of(), List.of())));
            assertThat(f.sql().queryForObject("SELECT COUNT(*) FROM prd_bundle_choice", Integer.class)).isOne();
        });
    }

    @Test void modifierDraftClearsItsSkuAndKeepsMembersUnique() {
        runner().withUserConfiguration(ProductTables.Ports.class).run(c -> {
            var f = prepare(c);
            ProductTables.create(f.sql());
            var modifiers = c.getBean(ModifierPort.class);
            f.tx().executeWithoutResult(s -> {
                modifiers.insert(new ModifierPort.Modifier("E", "M1", "珍珠", "ADDON", "SKU", "SALES_SKU", "DRAFT",
                        null, 0));
                modifiers.insert(new ModifierPort.Modifier("E", "M2", "双拼", "COMBO", null, null, "DRAFT", null, 0));
                modifiers.replaceMembers("E", "M2", List.of(
                        new ModifierPort.Member("M2", "P1", "M1", new BigDecimal("2"))));
                assertThat(modifiers.update(new ModifierPort.Modifier("E", "M1", "珍珠", "ADDON", null, null,
                        "ACTIVE", "REV", 0))).isTrue();
                assertThat(modifiers.update(new ModifierPort.Modifier("E", "M1", "旧", "ADDON", null, null,
                        "DRAFT", null, 0))).as("旧版本写不进").isFalse();
            });
            assertThat(modifiers.modifier("E", "M1", false)).isEqualTo(
                    new ModifierPort.Modifier("E", "M1", "珍珠", "ADDON", null, null, "ACTIVE", "REV", 1));
            assertThat(modifiers.modifier("X", "M1", false)).isNull();
            assertThat(modifiers.members("E", List.of("M1", "M2")))
                    .containsExactly(new ModifierPort.Member("M2", "P1", "M1", new BigDecimal("2.000")));
            assertThat(modifiers.members("X", List.of("M2"))).isEmpty();
            assertThat(modifiers.page("E", 1, 1).total()).isEqualTo(2);
            assertThatThrownBy(() -> f.tx().executeWithoutResult(s -> modifiers.replaceMembers("E", "M2", List.of(
                    new ModifierPort.Member("M2", "P2", "M1", BigDecimal.ONE),
                    new ModifierPort.Member("M2", "P3", "M1", BigDecimal.ONE)))))
                    .isInstanceOf(DuplicateKeyException.class);
            assertThatThrownBy(() -> modifiers.insert(modifiers.modifier("E", "M2", false)))
                    .isInstanceOf(IllegalTransactionStateException.class);
            assertThatThrownBy(() -> modifiers.modifier("E", "M2", true)).as("没有事务就锁不住")
                    .isInstanceOf(IllegalTransactionStateException.class);
            var template = c.getBean(SqlSessionTemplate.class);
            var retail = new MerchantSpecReader(ProductTables.mapper(template, SpecDimMapper.class),
                    ProductTables.mapper(template, SpecValueMapper.class),
                    ProductTables.mapper(template, GoodsMapper.class));
            assertThat(retail.activeByName("MERCHANT", "E", "珍珠")).isNull();
            assertThat(retail.valuesOf("E", "M2")).isEmpty();
        });
    }

    /**
     * 查「成员是不是另一个套餐」查的是还不存在的编号。最高隔离级别会锁住那段空档，商家自建规格的编号
     * （SD_M_ 开头）正好落在里面，要等套餐提交；读已提交不锁空档。
     */
    @Test
    @EnabledIfEnvironmentVariable(named = "FOOD_TEST_DISPOSABLE", matches = "true")
    void savingABundleOnlyBlocksRetailSpecsUnderSerializable() {
        runner().withUserConfiguration(ProductTables.Ports.class).run(c -> {
            var f = prepare(c);
            ProductTables.create(f.sql());
            f.sql().execute("CREATE INDEX idx_spec_dim_scope ON prd_spec_dim(scope,entity_no)");
            var bundles = c.getBean(BundlePort.class);
            f.tx().executeWithoutResult(s -> bundles.insertHead(
                    new BundlePort.Head("E", "SK500", 0, "DRAFT", null, 0)));
            assertThat(retailWaits(f, bundles, TransactionDefinition.ISOLATION_SERIALIZABLE, "SD_M_1")).isTrue();
            assertThat(retailWaits(f, bundles, TransactionDefinition.ISOLATION_READ_COMMITTED, "SD_M_2")).isFalse();
        });
    }

    /** 套餐事务开着时，另一个连接新建商家规格要不要等 */
    private static boolean retailWaits(Fixture f, BundlePort bundles, int isolation, String dim) {
        var save = new TransactionTemplate(f.tx().getTransactionManager());
        save.setIsolationLevel(isolation);
        return Boolean.TRUE.equals(save.execute(s -> {
            bundles.head("E", "SK500", true);
            assertThat(bundles.heads("E", List.of("SK100", "SK200"), true)).isEmpty();
            try (var other = f.source().getConnection(); var statement = other.createStatement()) {
                statement.execute("SET innodb_lock_wait_timeout=1");
                statement.execute("INSERT INTO prd_spec_dim(tenant_no,entity_no,dim_no,code,scope) "
                        + "VALUES('MAIN','M','" + dim + "','" + dim + "','MERCHANT')");
                return false;
            } catch (SQLException failure) {
                assertThat(failure.getErrorCode()).as(failure.getMessage()).isEqualTo(1205);
                return true;
            }
        }));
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
