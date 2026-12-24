package ai.neargo.shop.food.scenario;

import ai.neargo.shop.food.service.support.ConfigReceipts;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.neargo.shop.spi.product.industry.OptionSpecPort;
import ai.neargo.shop.food.policy.DishProfiles;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.event.outbox.OutboxPublisher;
import ai.neargo.shop.event.outbox.runtime.UnifiedOutboxFacade;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import ai.neargo.shop.food.dto.DishPresentation;
import ai.neargo.shop.food.dto.MeasurementPolicy;
import ai.neargo.shop.food.dto.SaveDishReq;
import ai.neargo.shop.food.service.DishService;
import ai.neargo.shop.food.policy.DiningMeasurementPolicy;
import ai.neargo.shop.food.service.impl.DishServiceImpl;
import ai.neargo.shop.spi.idempotency.RequestIdempotencyPort;
import ai.neargo.shop.spi.product.GoodsCatalogQueryPort;
import ai.neargo.shop.spi.media.MediaAssetQueryPort;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import java.math.BigDecimal;
import java.util.List;
import java.util.HashSet;
import ai.neargo.shop.food.dto.ListDishesQuery;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.assertj.AssertableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.ObjectMapper;

/** Real primary Mapper, idempotency, audit and outbox; product facts remain the external authority. */
class DishServiceTest extends FoodWriteGuardFixture {
    private Fixture fixture(AssertableApplicationContext c) {
        var f = prepare(c);
        StorePolicyPublicationTest.createPolicyTables(f);
        ProductTables.create(f.sql());
        ProductTables.goods(f.sql(), "E", "G");
        return f;
    }

    private SaveDishReq req(Long version, String name) {
        return new SaveDishReq("SINGLE", 60,
                new DishPresentation(name, List.of(), List.of(), List.of("热饮"), List.of("含奶")),
                new MeasurementPolicy("EA", "COUNT", 0, null), version);
    }

    @Test void foreignDishSaveAndReadUseOriginalMarketGoodsAndKeepPresentation() {
        runner().withUserConfiguration(StorePolicyPublicationTest.Publication.class, Dishes.class).run(c -> {
            var f = fixture(c);
            var source = new CatalogCurrencyBusinessTest.Sources();
            var service = new DishServiceImpl(c.getBean(DishProfiles.class), c.getBean(ConfigReceipts.class),
                    c.getBean(RequestIdempotencyPort.class), c.getBean("foodOutboxPublisher", OutboxPublisher.class),
                    c.getBean(ObjectMapper.class), c.getBean(PlatformTransactionManager.class), source.goods,
                    c.getBean(OptionSpecPort.class), (entity, store, keys) -> List.of(), source.currencies);
            var saved = service.saveDish("E", "A", "G", "actor", req(null, "Tea"), "foreign-save");
            assertThat(service.getDish("E", "A", "G").dish()).isEqualTo(saved.dish());
            assertThat(f.sql().queryForObject("SELECT COUNT(*) FROM prd_goods WHERE industry_ext IS NOT NULL", Integer.class)).isOne();
            source.offline = true;
            assertThatThrownBy(() -> service.getDish("E", "A", "G")).isInstanceOf(IllegalStateException.class);
        });
    }

    @Test void savesVerifiedDishMediaWithoutChangingOriginalGoodsCover() {
        runner().withUserConfiguration(StorePolicyPublicationTest.Publication.class, Dishes.class).run(c -> {
            fixture(c);
            var base = req(null, "奶茶");
            var presentation = new DishPresentation(null, List.of(),
                    List.of("E/A/goods/dish.jpg"), List.of(), List.of());
            var saved = c.getBean(DishService.class).saveDish("E", "A", "G", "actor",
                    new SaveDishReq("SINGLE", 0, presentation, base.measurement(), null), "media-owned");
            assertThat(saved.dish().presentation().imageRefs()).containsExactly("E/A/goods/dish.jpg");
            assertThat(c.getBean(Facts.class).getGoods("E", "A", "G").cover()).isEqualTo("base-cover");
        });
    }

    @Test void refusesMissingForeignAndUnavailableMediaBeforeAnyLocalWrite() {
        runner().withUserConfiguration(StorePolicyPublicationTest.Publication.class, Dishes.class).run(c -> {
            var f = fixture(c);
            var facts = c.getBean(MediaFacts.class);
            var base = req(null, "奶茶");
            var presentation = new DishPresentation(null, List.of(),
                    List.of("E/A/goods/dish.jpg"), List.of(), List.of());
            var request = new SaveDishReq("SINGLE", 0, presentation, base.measurement(), null);
            facts.missing = true;
            assertThatThrownBy(() -> c.getBean(DishService.class)
                    .saveDish("E", "A", "G", "actor", request, "missing-media")).isInstanceOf(BizException.class);
            facts.missing = false; facts.foreign = true;
            assertThatThrownBy(() -> c.getBean(DishService.class)
                    .saveDish("E", "A", "G", "actor", request, "foreign-media"))
                    .isInstanceOf(IllegalStateException.class);
            facts.foreign = false; facts.unavailable = true;
            assertThatThrownBy(() -> c.getBean(DishService.class)
                    .saveDish("E", "A", "G", "actor", request, "offline-media"))
                    .isInstanceOf(IllegalStateException.class);
            for (String table : List.of("prd_goods WHERE industry_ext IS NOT NULL", "fnb_operation_receipt", "sys_idempotent",
                    "sys_outbox")) {
                assertThat(f.sql().queryForObject("SELECT COUNT(*) FROM " + table, Integer.class)).isZero();
            }
        });
    }

    @Test void createsAndEditsOnlyTheExtensionWithStableReplayAndCas() {
        runner().withUserConfiguration(StorePolicyPublicationTest.Publication.class, Dishes.class).run(c -> {
            var f = fixture(c);
            var s = c.getBean(DishService.class);
            var first = s.saveDish("E", "A", "G", "actor", req(null, " 奶茶 "), "create");
            assertThat(first.dish().goodsNo()).isEqualTo("G");
            assertThat(first.dish().presentation().displayName()).isEqualTo("奶茶");
            assertThat(first.dish().version()).isZero();
            assertThat(first.dish().configVersion()).isEqualTo(1);
            assertThat(s.saveDish("E", "A", "G", "actor", req(null, "奶茶"), "create")).isEqualTo(first);
            assertThatThrownBy(() -> s.saveDish("E", "A", "G", "actor", req(null, "奶茶"), "duplicate"))
                    .isInstanceOf(BizException.class);
            var edited = s.saveDish("E", "A", "G", "actor", req(0L, null), "edit");
            assertThat(edited.dish().version()).isEqualTo(1);
            assertThat(edited.dish().configVersion()).isEqualTo(2);
            assertThat(edited.dish().presentation().displayName()).isNull();
            assertThat(s.saveDish("E", "A", "G", "actor", req(0L, null), "edit")).isEqualTo(edited);
            assertThatThrownBy(() -> s.saveDish("E", "A", "G", "actor", req(0L, "旧版"), "stale"))
                    .isInstanceOf(BizException.class);
            assertThatThrownBy(() -> s.saveDish("E", "A", "G", "actor", req(1L, "异载荷"), "edit"))
                    .isInstanceOf(BizException.class);
            assertThat(f.sql().queryForObject("SELECT COUNT(*) FROM prd_goods WHERE industry_ext IS NOT NULL", Integer.class)).isOne();
            assertThat(f.sql().queryForObject("SELECT COUNT(*) FROM fnb_operation_receipt", Integer.class)).isEqualTo(2);
            assertThat(f.sql().queryForObject("SELECT COUNT(*) FROM sys_outbox", Integer.class)).isEqualTo(2);
            assertThat(f.sql().queryForObject("SELECT COUNT(*) FROM sys_idempotent", Integer.class)).isEqualTo(2);
        });
    }

    @Test void refusesForeignOrUnavailableFactsAndDoesNotInsertAnExtension() {
        runner().withUserConfiguration(StorePolicyPublicationTest.Publication.class, Dishes.class).run(c -> {
            var f = fixture(c);
            var s = c.getBean(DishService.class);
            c.getBean(Facts.class).foreign = true;
            assertThatThrownBy(() -> s.saveDish("E", "A", "G", "actor", req(null, "奶茶"), "foreign"))
                    .isInstanceOf(BizException.class);
            c.getBean(Facts.class).foreign = false;
            c.getBean(Facts.class).unavailable = true;
            assertThatThrownBy(() -> s.saveDish("E", "A", "G", "actor", req(null, "奶茶"), "failure"))
                    .isInstanceOf(IllegalStateException.class);
            assertThat(f.sql().queryForObject("SELECT COUNT(*) FROM prd_goods WHERE industry_ext IS NOT NULL", Integer.class)).isZero();
            assertThat(f.sql().queryForObject("SELECT COUNT(*) FROM sys_idempotent", Integer.class)).isZero();
        });
    }

    @Test void refusesUnverifiedMediaAndInvalidMeasurementPoliciesBeforeAnyWrite() {
        runner().withUserConfiguration(StorePolicyPublicationTest.Publication.class, Dishes.class).run(c -> {
            var f = fixture(c);
            var s = c.getBean(DishService.class);
            var base = req(null, "奶茶");
            var media = new DishPresentation(null, List.of(), List.of("foreign-asset"), List.of(), List.of());
            assertThatThrownBy(() -> s.saveDish("E", "A", "G", "actor",
                    new SaveDishReq("SINGLE", 0, media, base.measurement(), null), "media"))
                    .isInstanceOf(BizException.class);
            for (var measurement : List.of(new MeasurementPolicy("g", "WEIGHT", 1, new BigDecimal("0.1")),
                    new MeasurementPolicy("EA", "COUNT", 1, null),
                    new MeasurementPolicy("KG", "WEIGHT", 0, null),
                    new MeasurementPolicy("KG", "WEIGHT", 7, null),
                    new MeasurementPolicy("", "COUNT", 0, null))) {
                assertThatThrownBy(() -> s.saveDish("E", "A", "G", "actor",
                        new SaveDishReq("SINGLE", 0, base.presentation(), measurement, null), "unit"))
                        .isInstanceOf(BizException.class);
            }
            for (String table : List.of("prd_goods WHERE industry_ext IS NOT NULL", "fnb_operation_receipt", "sys_idempotent",
                    "sys_outbox"))
                assertThat(f.sql().queryForObject("SELECT COUNT(*) FROM " + table, Integer.class)).isZero();
        });
    }

    @Test void preservesExplicitSalesBaseUnitsAndDoesNotInferWeightOrPackageConversions() {
        runner().withUserConfiguration(StorePolicyPublicationTest.Publication.class, Dishes.class).run(c -> {
            var f = fixture(c); var service = c.getBean(DishService.class); var json = c.getBean(ObjectMapper.class);
            var measurements = List.of(new MeasurementPolicy("KG", "WEIGHT", 3, null),
                    new MeasurementPolicy("g", "WEIGHT", 1, null), new MeasurementPolicy("BOX", "COUNT", 0, null));
            var unrelatedStockUnits = List.of("g", "KG", "EA");
            for (int i = 0; i < measurements.size(); i++) {
                var measurement = measurements.get(i);
                var saved = service.saveDish("E", "A", "G", "actor", new SaveDishReq("SINGLE", 0,
                        req(null, "明确计量单位").presentation(), measurement, i == 0 ? null : (long) i - 1), "unit-" + i);
                assertThat(saved.dish().measurement()).isEqualTo(measurement);
                var persisted = c.getBean(DishProfiles.class).find("E", "G", false).measurement();
                assertThat(persisted).isEqualTo(measurement);
                assertThat(DiningMeasurementPolicy.sameBaseUnit(persisted, measurement.unit())).isTrue();
                // A declared sales base unit grants neither KG/g conversion nor BOX/EA packaging ratios.
                assertThat(DiningMeasurementPolicy.sameBaseUnit(persisted, unrelatedStockUnits.get(i))).isFalse();
            }
            assertThat(f.sql().queryForObject("SELECT COUNT(*) FROM prd_goods WHERE industry_ext IS NOT NULL", Integer.class)).isOne();
            assertThat(f.sql().queryForObject("SELECT COUNT(*) FROM fnb_operation_receipt", Integer.class)).isEqualTo(3);
            assertThat(f.sql().queryForObject("SELECT COUNT(*) FROM sys_outbox", Integer.class)).isEqualTo(3);
        });
    }

    @Test void outboxFailureRollsBackDishAuditAndIdempotencyTogether() {
        runner().withUserConfiguration(StorePolicyPublicationTest.Publication.class, Dishes.class).run(c -> {
            var f = fixture(c);
            c.getBean(FailAfterPublish.class).enabled.set(true);
            assertThatThrownBy(() -> c.getBean(DishService.class)
                    .saveDish("E", "A", "G", "actor", req(null, "奶茶"), "rollback"))
                    .isInstanceOf(RuntimeException.class);
            for (String table : List.of("prd_goods WHERE industry_ext IS NOT NULL", "fnb_operation_receipt", "sys_idempotent",
                    "sys_outbox"))
                assertThat(f.sql().queryForObject("SELECT COUNT(*) FROM " + table, Integer.class)).isZero();
        });
    }

    @Test void listCountsAuthorizedMatchesBeforePagingAndBatchesBeyond256() {
        runner().withUserConfiguration(StorePolicyPublicationTest.Publication.class, Dishes.class).run(c -> {
            var f = fixture(c); var service = c.getBean(DishService.class); var facts = c.getBean(Facts.class);
            for (int i=0; i<260; i++) {
                String number = String.format("G%03d",i);
                ProductTables.dish(f.sql(), "E", number, "SINGLE");
                if (i!=1) facts.visible.add(number);
            }
            var page = service.listDishes("E", "A", new ListDishesQuery(2,1,"餐饮",null));
            assertThat(page.total()).isEqualTo(259);
            assertThat(page.records()).extracting(x -> x.dish().goodsNo()).containsExactly("G002");
            assertThat(facts.batchCalls).isEqualTo(2);
            assertThat(service.listDishes("E","A",new ListDishesQuery(1,20,"基础名",null)).total()).isEqualTo(259);
            assertThat(service.listDishes("E","A",new ListDishesQuery(1,20,null,"BUNDLE")).total()).isZero();
            assertThat(f.sql().queryForObject("SELECT COUNT(*) FROM sys_idempotent",Integer.class)).isZero();
        });
    }

    @Test void detailReadsRealOptionBindingsAndRejectsBrokenOrForeignGroups() {
        runner().withUserConfiguration(StorePolicyPublicationTest.Publication.class, Dishes.class).run(c -> {
            var f=fixture(c); var service=c.getBean(DishService.class);
            service.saveDish("E","A","G","actor",req(null,"奶茶"),"new");
            assertThat(service.getDish("E","A","G").optionGroups()).isEmpty();
            ProductTables.link(f.sql(), "E", "G", "OG", 2);
            ProductTables.group(f.sql(), "E", "OG", "糖度", 1, 1, "DRAFT");
            ProductTables.specItem(f.sql(), "E", "OG", "OI", "SUGAR", 1);
            var detail=service.getDish("E","A","G");
            assertThat(detail.coreCatalog().cover()).isEqualTo("base-cover");
            assertThat(detail.optionGroups()).hasSize(1);
            assertThat(detail.optionGroups().getFirst().data().items()).extracting(x->x.optionItemNo()).containsExactly("OI");
            f.sql().update("UPDATE prd_spec_dim SET entity_no='OTHER'");
            assertThatThrownBy(()->service.getDish("E","A","G")).isInstanceOf(BizException.class);
        });
    }

    static class Facts implements GoodsCatalogQueryPort {
        final Set<String> visible = new HashSet<>(Set.of("G"));
        int batchCalls;
        boolean foreign;
        boolean unavailable;
        @Override public List<GoodsSummary> getGoodsBatch(String entity, String store, List<String> numbers) {
            batchCalls++;
            if (unavailable) throw new IllegalStateException("catalog-unavailable");
            return numbers.stream().filter(visible::contains).map(n -> new GoodsSummary(n, foreign ? "OTHER" : entity,
                    store, "基础名", "base-cover", false, "PENDING", 1)).toList();
        }
        @Override public GoodsFact getGoods(String entity, String store, String goods) {
            if (unavailable) throw new IllegalStateException("catalog-unavailable");
            return new GoodsFact(goods, foreign ? "OTHER" : entity, store, "基础名", "base-cover", false,
                    "PENDING", 1, List.of(new SkuFact("SKU", "中杯", 1)));
        }
    }

    static class MediaFacts implements MediaAssetQueryPort {
        boolean missing;
        boolean unavailable;
        boolean foreign;
        int calls;
        @Override public List<AssetFact> getAssets(String entity, String store, List<String> keys) {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            calls++;
            if (unavailable) throw new IllegalStateException("media-unavailable");
            if (missing) return List.of();
            return keys.stream().map(key -> new AssetFact(key, foreign ? "OTHER" : entity, store,
                    "GOODS", "ACTIVE")).toList();
        }
    }

    static class FailAfterPublish { final AtomicBoolean enabled = new AtomicBoolean(); }

    @Configuration(proxyBeanMethods = false)
    @Import(ProductTables.Ports.class)
    static class Dishes {
        @Bean FailAfterPublish failAfterPublish() { return new FailAfterPublish(); }
        @Bean Facts facts() { return new Facts(); }
        @Bean MediaFacts mediaFacts() { return new MediaFacts(); }
        @Bean DishService dishService(DishProfiles dishes, ConfigReceipts actions, RequestIdempotencyPort idem,
                @Qualifier("foodOutboxPublisher") OutboxPublisher publisher, ObjectMapper json,
                PlatformTransactionManager manager, Facts facts, FailAfterPublish fail, OptionSpecPort options,
                MediaFacts media) {
            OutboxPublisher checked = (event, publishing) -> {
                var receipt = publisher.publish(event, publishing);
                if (fail.enabled.get()) throw new IllegalStateException("after-dish-publish");
                return receipt;
            };
            return new DishServiceImpl(dishes, actions, idem, checked, json, manager, facts, options, media);
        }
    }
}
