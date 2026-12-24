package ai.neargo.shop.food.scenario;

import ai.neargo.shop.spi.product.industry.ModifierPort;
import ai.neargo.shop.food.service.support.ConfigReceipts;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.ArgumentMatchers.anyString;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.food.dto.SetConfigStatusReq;
import ai.neargo.shop.food.scenario.OptionGroupServiceTest.Groups;
import ai.neargo.shop.food.dto.CreateModifierReq;
import ai.neargo.shop.food.dto.UpdateModifierReq;
import ai.neargo.shop.food.dto.ModifierComponentInput;
import ai.neargo.shop.food.dto.ListModifiersQuery;
import ai.neargo.shop.food.mapper.FoodMappers.OperationReceiptMapper;
import ai.neargo.shop.food.service.ModifierService;
import ai.neargo.shop.food.service.impl.ModifierServiceImpl;
import ai.neargo.shop.spi.idempotency.RequestIdempotencyPort;
import ai.neargo.shop.spi.product.GoodsCatalogQueryPort;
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
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/** Real primary Mappers prove drafts never create prices or inventory side effects. */
class ModifierServiceTest extends FoodWriteGuardFixture {
    Fixture fixture(AssertableApplicationContext c) {
        return new OptionGroupServiceTest().fixture(c);
    }

    private CreateModifierReq addon(String sku) { return new CreateModifierReq(" 珍珠 ", "ADDON", sku, List.of()); }
    private ModifierComponentInput part(String number, String qty) {
        return new ModifierComponentInput(number, new BigDecimal(qty));
    }
    private void run(java.util.function.BiConsumer<AssertableApplicationContext,Fixture> test) {
        runner().withUserConfiguration(StorePolicyPublicationTest.Publication.class, Groups.class, Modifiers.class)
                .run(c -> test.accept(c, fixture(c)));
    }

    @Test void createsDraftAndReplaysWithoutDuplicatingFacts() {
        run((c,f) -> {
            var s = c.getBean(ModifierService.class);
            var first = s.createModifier("E", "A", "actor", addon("SKU"), "one");
            assertThat(first.configNo()).isNotBlank().hasSizeLessThanOrEqualTo(32);
            assertThat(first.status()).isEqualTo("DRAFT");
            assertThat(first.version()).isZero();
            assertThat(s.createModifier("E", "A", "actor", addon("SKU"), "one")).isEqualTo(first);
            var view = s.listModifiers("E", "A", null).records().getFirst();
            assertThat(view.data().name()).isEqualTo("珍珠");
            assertThat(view.data().salesSkuNo()).isEqualTo("SKU");
            assertThat(view.data().components()).isEmpty();
            for (String table : List.of("prd_spec_dim", "fnb_operation_receipt", "sys_idempotent")) {
                assertThat(f.sql().queryForObject("SELECT COUNT(*) FROM " + table, Integer.class)).as(table).isOne();
            }
        });
    }

    @Test void comboReferencesExistingSameEntityAddonsAndRejectsNestingDuplicatesAndPrecision() {
        run((c,f) -> {
            var s = c.getBean(ModifierService.class);
            var a = s.createModifier("E", "A", "actor", addon(null), "a");
            var combo = new CreateModifierReq("双拼", "COMBO", "SKU", List.of(part(a.configNo(), "1.500")));
            var result = s.createModifier("E", "A", "actor", combo, "combo");
            var page = s.listModifiers("E", "B", null);
            assertThat(page.total()).isEqualTo(2);
            var view = page.records().stream().filter(v -> v.configNo().equals(result.configNo())).findFirst().orElseThrow();
            assertThat(view.data().components()).hasSize(1);
            assertThat(view.data().components().getFirst().quantity()).isEqualByComparingTo("1.5");
            for (var bad : List.of(new CreateModifierReq("bad", "COMBO", null, List.of(part(result.configNo(), "1"))),
                    new CreateModifierReq("bad", "COMBO", null, List.of(part(a.configNo(), "1"), part(a.configNo(), "2"))),
                    new CreateModifierReq("bad", "COMBO", null, List.of(part(a.configNo(), "0"))),
                    new CreateModifierReq("bad", "COMBO", null, List.of(part(a.configNo(), "0.0001"))),
                    new CreateModifierReq("bad", "COMBO", null, List.of(part(a.configNo(), "1E+2147483647"))),
                    new CreateModifierReq("bad", "ADDON", null, List.of(part(a.configNo(), "1"))),
                    new CreateModifierReq("bad", "COMBO", null, List.of()))) {
                assertThatThrownBy(() -> s.createModifier("E", "A", "actor", bad, "bad"))
                        .isInstanceOf(BizException.class);
            }
            assertThatThrownBy(() -> s.createModifier("OTHER", "A", "actor", combo, "foreign"))
                    .isInstanceOf(BizException.class);
            f.sql().update("UPDATE prd_spec_dim SET status='DISABLED' WHERE dim_no=?", a.configNo());
            assertThatThrownBy(() -> s.createModifier("E", "A", "actor", combo, "disabled"))
                    .isInstanceOf(BizException.class);
            assertThat(f.sql().queryForObject("SELECT COUNT(*) FROM prd_spec_dim", Integer.class)).isEqualTo(2);
        });
    }

    @Test void updateClearsSkuPreservesPublishedRevisionAndUsesCasAndReplay() {
        run((c,f) -> {
            var s = c.getBean(ModifierService.class);
            var a = s.createModifier("E", "A", "actor", addon("SKU"), "a");
            f.sql().update("UPDATE prd_spec_dim SET status='ACTIVE' WHERE dim_no=?", a.configNo());
            ProductTables.rule(f.sql(), a.configNo(), "publishedRevisionNo", "REV");
            var req = new UpdateModifierReq("椰果", "ADDON", null, List.of(), 0L);
            var changed = s.updateModifier("E", "A", a.configNo(), "actor", req, "update");
            assertThat(changed.version()).isEqualTo(1);
            assertThat(s.updateModifier("E", "A", a.configNo(), "actor", req, "update")).isEqualTo(changed);
            var view = s.listModifiers("E", "A", null).records().getFirst();
            assertThat(view.data().salesSkuNo()).isNull();
            assertThat(view.data().publishedRevisionNo()).isEqualTo("REV");
            assertThat(view.status()).isEqualTo("DRAFT");
            code(() -> s.updateModifier("E", "A", a.configNo(), "actor", req, "stale"), ErrorCode.CONFLICT);
            code(() -> s.updateModifier("OTHER", "A", a.configNo(), "actor", req, "foreign"), ErrorCode.NOT_FOUND);
            code(() -> s.updateModifier("E", "A", a.configNo(), "actor",
                    new UpdateModifierReq("嵌套", "COMBO", null, List.of(part(a.configNo(), "1")), 1L), "kind"),
                    ErrorCode.CONFLICT);
        });
    }

    @Test void explicitModesAreValidatedAndComponentWritesPreserveTheirAuthority() {
        run((c, f) -> {
            var service = c.getBean(ModifierService.class);
            var leaf = service.createModifier("E", "A", "actor", addon("SKU"), "mode-leaf");
            var parts = List.of(part(leaf.configNo(), "1"));
            var combo = service.createModifier("E", "A", "actor",
                    new CreateModifierReq("combo", "COMBO", "SKU", parts, "SALES_SKU"), "sales-mode");
            assertThat(service.listModifiers("E", "A", null).records().stream()
                    .filter(item -> combo.configNo().equals(item.configNo())).findFirst().orElseThrow()
                    .data().inventoryMode()).isEqualTo("SALES_SKU");
            var components = service.createModifier("E", "A", "actor",
                    new CreateModifierReq("combo", "COMBO", "SKU", parts, "COMPONENTS"), "component-mode");
            assertThat(service.listModifiers("E", "A", null).records().stream()
                    .filter(item -> components.configNo().equals(item.configNo())).findFirst().orElseThrow()
                    .data().inventoryMode()).isEqualTo("COMPONENTS");
            assertThatThrownBy(() -> service.updateModifier("E", "A", combo.configNo(), "actor",
                    new UpdateModifierReq("combo", "COMBO", null, parts, 0L), "clear-required-sku"))
                    .isInstanceOf(BizException.class);
        });
    }

    @Test void legacyUpdatePreservesAnExistingExplicitInventoryMode() {
        run((c, f) -> {
            var service = c.getBean(ModifierService.class);
            var leaf = service.createModifier("E", "A", "actor", addon("SKU"), "leaf-mode");
            var parts = List.of(part(leaf.configNo(), "1"));
            var combo = service.createModifier("E", "A", "actor",
                    new CreateModifierReq("combo", "COMBO", "SKU", parts), "combo-mode");
            ProductTables.rule(f.sql(), combo.configNo(), "inventoryMode", "COMPONENTS");
            service.updateModifier("E", "A", combo.configNo(), "actor",
                    new UpdateModifierReq("renamed", "COMBO", "SKU", parts, 0L), "old-client");
            var view = service.listModifiers("E", "A", null).records().stream()
                    .filter(item -> combo.configNo().equals(item.configNo())).findFirst().orElseThrow();
            assertThat(view.data().inventoryMode()).isEqualTo("COMPONENTS");
            assertThat(view.data().name()).isEqualTo("renamed");
        });
    }

    @Test void skuAuthorityIsOutsideLocalTransactionAndForeignFactsFailClosed() {
        run((c,f) -> {
            var s = c.getBean(ModifierService.class);
            for (String sku : List.of("FOREIGN", "MISSING", "WRONG_STORE", "WRONG_SKU")) {
                assertThatThrownBy(() -> s.createModifier("E", "A", "actor", addon(sku), "bad"))
                        .isInstanceOf(RuntimeException.class);
            }
            assertThat(f.sql().queryForObject("SELECT COUNT(*) FROM prd_spec_dim", Integer.class)).isZero();
            assertThat(f.sql().queryForObject("SELECT COUNT(*) FROM sys_idempotent", Integer.class)).isZero();
        });
    }

    @Test void auditFailureRollsBackWorkingChildrenHeadAuditAndReplay() {
        run((c,f) -> {
            var s = c.getBean(ModifierService.class);
            var a = s.createModifier("E", "A", "actor", addon(null), "a");
            var combo = s.createModifier("E", "A", "actor", new CreateModifierReq("组合", "COMBO", null,
                    List.of(part(a.configNo(), "1"))), "combo");
            c.getBean(Fail.class).enabled.set(true);
            assertThatThrownBy(() -> s.updateModifier("E", "A", combo.configNo(), "actor",
                    new UpdateModifierReq("修改", "COMBO", null, List.of(part(a.configNo(), "2")), 0L), "fail"))
                    .isInstanceOf(IllegalStateException.class);
            assertThat(f.sql().queryForObject("SELECT default_qty FROM prd_spec_value", BigDecimal.class))
                    .isEqualByComparingTo("1");
            assertThat(f.sql().queryForObject("SELECT version FROM prd_spec_dim WHERE dim_no=?",
                    Long.class, combo.configNo())).isZero();
            for (String table : List.of("fnb_operation_receipt", "sys_idempotent")) {
                assertThat(f.sql().queryForObject("SELECT COUNT(*) FROM " + table, Integer.class)).as(table).isEqualTo(2);
            }
        });
    }

    @Test void twoAddonComboNormalizesMemberOrderForReplayAndRejectsOuterTransaction() {
        run((c,f) -> {
            var s = c.getBean(ModifierService.class);
            var a = s.createModifier("E", "A", "actor", addon(null), "a");
            var b = s.createModifier("E", "A", "actor", addon(null), "b");
            var first = s.createModifier("E", "A", "actor", new CreateModifierReq("双拼", "COMBO", null,
                    List.of(part(a.configNo(), "1.0"), part(b.configNo(), "2.00"))), "combo");
            assertThat(s.createModifier("E", "A", "actor", new CreateModifierReq("双拼", "COMBO", null,
                    List.of(part(b.configNo(), "2"), part(a.configNo(), "1"))), "combo")).isEqualTo(first);
            assertThat(f.sql().queryForObject("SELECT COUNT(*) FROM prd_spec_value", Integer.class))
                    .isEqualTo(2);
            var tx = new TransactionTemplate(
                    c.getBean(PlatformTransactionManager.class));
            assertThatThrownBy(() -> tx.execute(status -> s.createModifier("E", "A", "actor", addon(null), "outer")))
                    .isInstanceOf(IllegalStateException.class);
        });
    }

    @Test void listCountsOnlyEntityRowsAndValidatesPage() {
        run((c,f) -> {
            var s = c.getBean(ModifierService.class);
            for (int i = 0; i < 3; i++) s.createModifier("E", "A", "actor", addon(null), "a" + i);
            s.createModifier("OTHER", "A", "actor", addon(null), "foreign");
            var page = s.listModifiers("E", "A", new ListModifiersQuery(2, 1));
            assertThat(page.total()).isEqualTo(3);
            assertThat(page.page()).isEqualTo(2);
            assertThat(page.records()).hasSize(1);
            assertThat(s.listModifiers("E", "A", new ListModifiersQuery(10, 1)).records()).isEmpty();
            code(() -> s.listModifiers("E", "A", new ListModifiersQuery(1, 101)), ErrorCode.BAD_REQUEST);
        });
    }

    @Test void disableRecordsReasonReplaysAndBlocksNewComboReferences() {
        run((c, f) -> {
            var s = c.getBean(ModifierService.class);
            var number = s.createModifier("E", "A", "actor", addon("SKU"), "a").configNo();
            var request = new SetConfigStatusReq(number, 0L, "DISABLED", "缺货");
            code(() -> s.setStatusModifier("OTHER", "B", "actor", request, "foreign"), ErrorCode.NOT_FOUND);
            code(() -> s.setStatusModifier("E", "A", "actor",
                    new SetConfigStatusReq(number, 1L, "DISABLED", "缺货"), "stale"), ErrorCode.CONFLICT);
            code(() -> s.setStatusModifier("E", "A", "actor",
                    new SetConfigStatusReq(number, 0L, "DRAFT", "缺货"), "target"), ErrorCode.BAD_REQUEST);
            var result = s.setStatusModifier("E", "A", "actor", request, "disable");
            assertThat(result.version()).isEqualTo(1);
            assertThat(s.setStatusModifier("E", "A", "actor", request, "disable")).isEqualTo(result);
            var saved = s.listModifiers("E", "A", null).records().getFirst();
            assertThat(saved.status()).isEqualTo("DISABLED");
            assertThat(saved.data().salesSkuNo()).isEqualTo("SKU");
            assertThat(f.sql().queryForObject("SELECT reason FROM fnb_operation_receipt WHERE action='DISABLE_MODIFIER'",
                    String.class)).isEqualTo("缺货");
            code(() -> s.createModifier("E", "A", "actor", new CreateModifierReq("双拼", "COMBO", null,
                    List.of(part(number, "1"))), "combo"), ErrorCode.BAD_REQUEST);
        });
    }

    private static void code(Runnable call, ErrorCode expected) {
        assertThatThrownBy(call::run).isInstanceOfSatisfying(BizException.class,
                e -> assertThat(e.errorCode()).isEqualTo(expected));
    }
    static class Fail { final AtomicBoolean enabled = new AtomicBoolean(); }
    @Configuration(proxyBeanMethods = false)
    static class Modifiers {
        @Bean Fail modifierFailure() { return new Fail(); }
        @Bean ModifierService modifiers(ModifierPort drafts,
                OperationReceiptMapper actions, RequestIdempotencyPort idem, ObjectMapper json,
                PlatformTransactionManager manager, Fail fail) {
            var catalog = mock(GoodsCatalogQueryPort.class);
            when(catalog.getSku(anyString(),
                    anyString(), anyString())).thenAnswer(i -> {
                assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
                String sku = i.getArgument(2);
                if ("MISSING".equals(sku)) throw BizException.of(ErrorCode.NOT_FOUND);
                return new GoodsCatalogQueryPort.SkuIdentityFact("WRONG_SKU".equals(sku) ? "X" : sku, "G",
                        "FOREIGN".equals(sku) ? "OTHER" : i.getArgument(0),
                        "WRONG_STORE".equals(sku) ? "OTHER" : i.getArgument(1), 0);
            });
            var checked = new ConfigReceipts(FoodAuditFault.failAfterInsert(actions, fail.enabled::get, "after-modifier-audit"), manager);
            return new ModifierServiceImpl(drafts, checked, idem, json, manager, catalog);
        }
    }
}
