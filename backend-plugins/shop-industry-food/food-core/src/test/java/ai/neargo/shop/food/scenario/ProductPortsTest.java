package ai.neargo.shop.food.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.neargo.shop.product.port.SpecValueCatalogQueryPortImpl;
import ai.neargo.shop.product.service.impl.MerchantSpecReader;
import ai.neargo.shop.spi.product.industry.IndustryGoodsPort;
import ai.neargo.shop.spi.product.industry.OptionSpecPort;
import ai.neargo.shop.store.mapper.GoodsMappers.GoodsMapper;
import ai.neargo.shop.store.mapper.SpecMappers.SpecDimMapper;
import ai.neargo.shop.store.mapper.SpecMappers.SpecValueMapper;
import java.math.BigDecimal;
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
}
