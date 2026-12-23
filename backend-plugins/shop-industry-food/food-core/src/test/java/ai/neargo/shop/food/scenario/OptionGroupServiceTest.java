package ai.neargo.shop.food.scenario;

import ai.neargo.shop.food.service.support.ConfigReceipts;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.neargo.shop.spi.product.industry.OptionSpecPort;
import ai.neargo.shop.food.policy.DishProfiles;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.food.dto.CreateOptionGroupReq;
import ai.neargo.shop.food.dto.ListOptionGroupsQuery;
import ai.neargo.shop.food.mapper.FoodMappers.OperationReceiptMapper;
import ai.neargo.shop.food.mapper.FoodMappers.ModifierMapper;
import ai.neargo.shop.spi.product.GoodsCatalogQueryPort;
import ai.neargo.shop.spi.product.SpecValueCatalogQueryPort;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import ai.neargo.shop.food.service.OptionGroupService;
import ai.neargo.shop.food.service.impl.OptionGroupServiceImpl;
import ai.neargo.shop.spi.idempotency.RequestIdempotencyPort;
import java.math.BigDecimal;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.mybatis.spring.mapper.MapperFactoryBean;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.assertj.AssertableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/** Exercises real primary Mappers and the original idempotency/audit transaction. */
class OptionGroupServiceTest extends FoodWriteGuardFixture {
    Fixture fixture(AssertableApplicationContext c) {
        var f = prepare(c);
        StorePolicyPublicationTest.createPolicyTables(f);
        ProductTables.create(f.sql());
        return f;
    }

    private static CreateOptionGroupReq req(String name, String min, String max) {
        return new CreateOptionGroupReq(name, new BigDecimal(min), new BigDecimal(max));
    }

    @Test void createsOneDraftAndReplaysNormalizedQuantitiesWithAtomicFacts() {
        runner().withUserConfiguration(StorePolicyPublicationTest.Publication.class, Groups.class).run(c -> {
            var f = fixture(c);
            var service = c.getBean(OptionGroupService.class);
            var first = service.createOptionGroup("E", "A", "actor", req(" 糖度 ", "1.0", "2.00"), "new");
            assertThat(first.configNo()).isNotBlank().hasSizeLessThanOrEqualTo(32);
            assertThat(first.version()).isZero();
            assertThat(first.status()).isEqualTo("DRAFT");
            assertThat(service.createOptionGroup("E", "A", "actor", req("糖度", "1", "2"), "new"))
                    .isEqualTo(first);
            var group = service.getOptionGroup("E", "A", first.configNo()).config();
            assertThat(group.data().name()).isEqualTo("糖度");
            assertThat(group.data().items()).isEmpty();
            assertThat(group.data().selectionRules()).isEmpty();
            assertThat(group.data().publishedRevisionNo()).isNull();
            assertThatThrownBy(() -> service.createOptionGroup("E", "A", "actor", req("冰度", "1", "2"), "new"))
                    .isInstanceOf(BizException.class);
            for (String table : List.of("prd_spec_dim", "fnb_operation_receipt", "sys_idempotent")) {
                assertThat(f.sql().queryForObject("SELECT COUNT(*) FROM " + table, Integer.class)).as(table).isOne();
            }
            assertThat(f.sql().queryForObject("SELECT object_no FROM fnb_operation_receipt", String.class))
                    .isEqualTo(first.configNo());
            assertThat(f.sql().queryForObject("SELECT store_no FROM fnb_operation_receipt", String.class)).isEqualTo("A");
        });
    }

    @Test void rejectsInvalidQuantitiesAndIdentityBeforeAnyDurableWrite() {
        runner().withUserConfiguration(StorePolicyPublicationTest.Publication.class, Groups.class).run(c -> {
            var f = fixture(c);
            var service = c.getBean(OptionGroupService.class);
            for (var request : List.of(req(" ", "0", "1"), req("x".repeat(65), "0", "1"),
                    req("糖度", "-1", "1"), req("糖度", "2", "1"), req("糖度", "0", "0.0000001"),
                    req("糖度", "0", "1000000000000"), req("糖度", "0", "1E+2147483647"))) {
                assertThatThrownBy(() -> service.createOptionGroup("E", "A", "actor", request, "bad"))
                        .isInstanceOf(BizException.class);
            }
            assertThatThrownBy(() -> service.createOptionGroup(" E", "A", "actor", req("糖度", "0", "1"), "bad"))
                    .isInstanceOf(BizException.class);
            assertThatThrownBy(() -> service.createOptionGroup("E", "A", " ", req("糖度", "0", "1"), "bad"))
                    .isInstanceOf(BizException.class);
            assertThat(f.sql().queryForObject("SELECT COUNT(*) FROM sys_idempotent", Integer.class)).isZero();
            assertThat(f.sql().queryForObject("SELECT COUNT(*) FROM prd_spec_dim", Integer.class)).isZero();
        });
    }

    @Test void pagesOnlyTheEntityLibraryAndReadsRealOrderedChildren() {
        runner().withUserConfiguration(StorePolicyPublicationTest.Publication.class, Groups.class).run(c -> {
            var f = fixture(c);
            var service = c.getBean(OptionGroupService.class);
            for (String number : List.of("A", "B", "C")) {
                ProductTables.group(f.sql(), "E", number, number, 0, 2, "DRAFT");
            }
            ProductTables.group(f.sql(), "OTHER", "FOREIGN", "foreign", 0, 1, "DRAFT");
            for (String number : List.of("I2", "I1")) {
                ProductTables.specItem(f.sql(), "E", "B", number, number, 0);
            }
            var page = service.listOptionGroups("E", "A", new ListOptionGroupsQuery(2, 1));
            assertThat(page.total()).isEqualTo(3);
            assertThat(page.records()).extracting(x -> x.configNo()).containsExactly("B");
            assertThat(page.records().getFirst().data().items()).extracting(x -> x.optionItemNo())
                    .containsExactly("I1", "I2");
            // Shared entity configuration is visible through another authorized store, not falsely store-owned.
            assertThat(service.getOptionGroup("E", "B", "B").config()).isEqualTo(page.records().getFirst());
            assertThatThrownBy(() -> service.getOptionGroup("E", "A", "FOREIGN"))
                    .isInstanceOfSatisfying(BizException.class,
                            e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.NOT_FOUND));
            assertThat(service.listOptionGroups("E", "A", new ListOptionGroupsQuery(10, 1)).records()).isEmpty();
            assertThatThrownBy(() -> service.listOptionGroups("E", "A", new ListOptionGroupsQuery(1, 101)))
                    .isInstanceOf(BizException.class);
            assertThat(f.sql().queryForObject("SELECT COUNT(*) FROM fnb_operation_receipt", Integer.class)).isZero();
        });
    }

    @Test void auditFailureRollsBackGroupAuditAndReplayTogether() {
        runner().withUserConfiguration(StorePolicyPublicationTest.Publication.class, Groups.class).run(c -> {
            var f = fixture(c);
            c.getBean(Failure.class).enabled.set(true);
            assertThatThrownBy(() -> c.getBean(OptionGroupService.class)
                    .createOptionGroup("E", "A", "actor", req("糖度", "0", "1"), "rollback"))
                    .isInstanceOf(RuntimeException.class);
            for (String table : List.of("prd_spec_dim", "fnb_operation_receipt", "sys_idempotent")) {
                assertThat(f.sql().queryForObject("SELECT COUNT(*) FROM " + table, Integer.class)).as(table).isZero();
            }
        });
    }

    @Test void refusesJoiningOuterTransaction() {
        runner().withUserConfiguration(StorePolicyPublicationTest.Publication.class, Groups.class).run(c -> {
            fixture(c);
            var tx = new TransactionTemplate(c.getBean(PlatformTransactionManager.class));
            assertThatThrownBy(() -> tx.execute(s -> c.getBean(OptionGroupService.class)
                    .createOptionGroup("E", "A", "actor", req("糖度", "0", "1"), "outer")))
                    .isInstanceOf(IllegalStateException.class);
        });
    }

    static class Sources implements GoodsCatalogQueryPort, SpecValueCatalogQueryPort {
        @Override public GoodsFact getGoods(String entity, String store, String goods) {
            throw new UnsupportedOperationException("Only the tested batch protocol is required");
        }
        @Override public List<GoodsSummary> getGoodsBatch(String entity, String store, List<String> goods) {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            return goods.stream().filter(g -> "G".equals(g) && "A".equals(store)
                    || "X".equals(g) && "B".equals(store)).map(g ->
                    new GoodsSummary(g, entity, store, g, null, false, "PENDING", 0)).toList();
        }
        @Override public List<SpecValueFact> getValues(String entity, List<String> values) {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            return values.stream().filter(v -> !"MISSING".equals(v)).map(v -> new SpecValueFact(v, "D", "半糖",
                    "糖度", "QUANT".equals(v) ? "QUANT" : "ENUM", "PROP", "MERCHANT",
                    "FOREIGN".equals(v) ? "OTHER" : entity, "PLATFORM", null, 0, 0)).toList();
        }
    }

    static class Failure { final AtomicBoolean enabled = new AtomicBoolean(); }

    @Configuration(proxyBeanMethods = false)
    @Import(ProductTables.Ports.class)
    static class Groups {
        @Bean Sources optionSources() { return new Sources(); }
        @Bean MapperFactoryBean<ModifierMapper> optionModifiers(
                @Qualifier("foodSqlSessionTemplate") SqlSessionTemplate t) {
            var f = new MapperFactoryBean<>(ModifierMapper.class); f.setSqlSessionTemplate(t); return f;
        }
        @Bean Failure optionGroupFailure() { return new Failure(); }
        @Bean OptionGroupService optionGroupService(OptionSpecPort options, OperationReceiptMapper actions, RequestIdempotencyPort idem, ObjectMapper json,
                PlatformTransactionManager manager, Failure failure, DishProfiles dishes,
                ModifierMapper modifiers, Sources sources) {
            var checked = new ConfigReceipts(FoodAuditFault.failAfterInsert(actions, failure.enabled::get,
                    "after-group-audit"), manager);
            return new OptionGroupServiceImpl(options, checked, idem, json, manager,
                    dishes, modifiers, sources, sources);
        }
    }
}
