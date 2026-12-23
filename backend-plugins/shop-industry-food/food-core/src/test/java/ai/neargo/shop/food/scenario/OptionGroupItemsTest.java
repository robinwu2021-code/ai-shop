package ai.neargo.shop.food.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.food.dto.SetConfigStatusReq;
import ai.neargo.shop.food.dto.OptionItemInput;
import ai.neargo.shop.food.dto.CreateOptionGroupReq;
import ai.neargo.shop.food.dto.ReplaceOptionGroupItemsReq;
import ai.neargo.shop.food.dto.SelectionRules;
import ai.neargo.shop.food.dto.UpdateOptionGroupReq;
import ai.neargo.shop.food.service.OptionGroupService;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.assertj.AssertableApplicationContext;

class OptionGroupItemsTest extends FoodWriteGuardFixture {
    private Fixture fixture(AssertableApplicationContext c) {
        var f = new OptionGroupServiceTest().fixture(c);
        String common = "id BIGINT AUTO_INCREMENT PRIMARY KEY,entity_no VARCHAR(32),tenant_no VARCHAR(32),"
                + "created_at DATETIME,created_by VARCHAR(32),updated_at DATETIME,updated_by VARCHAR(32),"
                + "version BIGINT DEFAULT 0,deleted INT DEFAULT 0,";
        f.sql().execute("CREATE TABLE fnb_modifier(" + common + "modifier_no VARCHAR(32),name VARCHAR(64),"
                + "kind VARCHAR(16),sales_sku_no VARCHAR(32),inventory_mode VARCHAR(16),published_revision_no VARCHAR(32),status VARCHAR(16))");
        ProductTables.dish(f.sql(), "E", "G", "SINGLE");
        ProductTables.dish(f.sql(), "E", "X", "SINGLE");
        f.sql().update("INSERT INTO fnb_modifier(entity_no,modifier_no,name,kind,status) "
                + "VALUES('E','M','珍珠','ADDON','DRAFT'),('OTHER','FOREIGN','外主体','ADDON','ACTIVE')");
        return f;
    }
    private String create(OptionGroupService s) {
        return s.createOptionGroup("E", "A", "actor",
                new CreateOptionGroupReq("糖度", BigDecimal.ZERO, new BigDecimal("2")), "new")
                .configNo();
    }
    private ReplaceOptionGroupItemsReq req(long version, List<OptionItemInput> items, List<String> goods) {
        return new ReplaceOptionGroupItemsReq(version, items, goods, new SelectionRules(List.of(), List.of()));
    }
    @Test void saves64CharacterIdentityBindingsAndStableReplayWithCas() {
        runner().withUserConfiguration(StorePolicyPublicationTest.Publication.class,
                OptionGroupServiceTest.Groups.class).run(c -> {
            var f = fixture(c); var s = c.getBean(OptionGroupService.class); String group = create(s);
            var request = req(0, List.of(SelectionRuleTest.item("A", "V".repeat(64), "0", "1", "0")), List.of("G"));
            var result = s.replaceOptionGroupItems("E", "A", group, "actor", request, "items");
            assertThat(result.version()).isEqualTo(1);
            assertThat(s.replaceOptionGroupItems("E", "A", group, "actor", request, "items")).isEqualTo(result);
            assertThat(s.getOptionGroup("E", "A", group).config().data().items().getFirst().specValueNo())
                    .isEqualTo("V".repeat(64));
            assertThat(f.sql().queryForObject("SELECT scope_ref FROM prd_spec_usage", String.class)).isEqualTo("G");
            assertThatThrownBy(() -> s.replaceOptionGroupItems(
                    "E", "A", group, "actor", request, "stale"))
                    .isInstanceOf(BizException.class);
            assertThatThrownBy(() -> s.replaceOptionGroupItems("E", "A", group, "actor",
                    req(1, List.of(), List.of()), "items"))
                    .isInstanceOf(BizException.class);
            for (String table : List.of("fnb_operation_receipt", "sys_idempotent")) {
                assertThat(f.sql().queryForObject("SELECT COUNT(*) FROM " + table, Integer.class)).isEqualTo(2);
            }
            // 草稿写不再发事件（cf7eea13b 删了只存档的 OPTION_GROUP_CHANGED）
            assertThat(f.sql().queryForObject("SELECT COUNT(*) FROM sys_outbox", Integer.class)).isZero();
        });
    }
    @Test void clearsOnlyKnownCurrentStoreBindingsAndPreservesForeignOrUnknownOnes() {
        runner().withUserConfiguration(StorePolicyPublicationTest.Publication.class,
                OptionGroupServiceTest.Groups.class).run(c -> {
            var f = fixture(c); var s = c.getBean(OptionGroupService.class); String group = create(s);
            for (String goods : List.of("G", "X", "UNKNOWN")) {
                ProductTables.link(f.sql(), "E", goods, group, 0);
            }
            s.replaceOptionGroupItems("E", "A", group, "actor", req(0, List.of(), List.of()), "clear");
            assertThat(f.sql().queryForList("SELECT scope_ref FROM prd_spec_usage ORDER BY scope_ref", String.class))
                    .containsExactly("UNKNOWN", "X");
            assertThatThrownBy(() -> s.replaceOptionGroupItems("E", "A", group, "actor",
                    req(1, List.of(), List.of("X")), "foreign")).isInstanceOf(BizException.class);
        });
    }
    @Test void acceptsOwnedModifierDraftButRejectsForeignOrDisabledReferencesAndChangedItemIdentity() {
        runner().withUserConfiguration(StorePolicyPublicationTest.Publication.class,
                OptionGroupServiceTest.Groups.class).run(c -> {
            var f = fixture(c); var s = c.getBean(OptionGroupService.class); String group = create(s);
            var addon = new OptionItemInput("A", "MODIFIER", null, "M", BigDecimal.ZERO,
                    BigDecimal.ONE, BigDecimal.ZERO, 0);
            s.replaceOptionGroupItems("E", "A", group, "actor", req(0, List.of(addon), List.of()), "addon");
            assertThatThrownBy(() -> s.replaceOptionGroupItems("E", "A", group, "actor",
                    req(1, List.of(SelectionRuleTest.item("A", "V", "0", "1", "0")), List.of()), "identity"))
                    .isInstanceOf(BizException.class);
            f.sql().update("UPDATE fnb_modifier SET status='DISABLED' WHERE modifier_no='M'");
            assertThatThrownBy(() -> s.replaceOptionGroupItems("E", "A", group, "actor",
                    req(1, List.of(addon), List.of()), "disabled")).isInstanceOf(BizException.class);
            var foreign = new OptionItemInput("B", "MODIFIER", null, "FOREIGN", BigDecimal.ZERO,
                    BigDecimal.ONE, BigDecimal.ZERO, 0);
            assertThatThrownBy(() -> s.replaceOptionGroupItems("E", "A", group, "actor",
                    req(1, List.of(foreign), List.of()), "foreign")).isInstanceOf(BizException.class);
        });
    }
    @Test void rejectsUnavailableNonEnumOrForeignSpecificationFactsWithoutWrites() {
        runner().withUserConfiguration(StorePolicyPublicationTest.Publication.class,
                OptionGroupServiceTest.Groups.class).run(c -> {
            var f = fixture(c); var s = c.getBean(OptionGroupService.class); String group = create(s);
            for (String ref : List.of("MISSING", "QUANT", "FOREIGN")) {
                assertThatThrownBy(() -> s.replaceOptionGroupItems("E", "A", group, "actor",
                        req(0, List.of(SelectionRuleTest.item("A", ref, "0", "1", "0")), List.of()), ref))
                        .isInstanceOf(BizException.class);
            }
            assertThat(f.sql().queryForObject("SELECT COUNT(*) FROM prd_spec_value", Integer.class)).isZero();
            assertThat(f.sql().queryForObject("SELECT COUNT(*) FROM fnb_operation_receipt", Integer.class)).isOne();
        });
    }
    @Test void refusesAnItemNumberAlreadyOwnedByAnotherGroupWithoutChangingEitherHead() {
        runner().withUserConfiguration(StorePolicyPublicationTest.Publication.class,
                OptionGroupServiceTest.Groups.class).run(c -> {
            var f = fixture(c); var s = c.getBean(OptionGroupService.class); String first = create(s);
            var request = req(0, List.of(SelectionRuleTest.item("A", "V", "0", "1", "0")), List.of());
            s.replaceOptionGroupItems("E", "A", first, "actor", request, "first-items");
            String second = s.createOptionGroup("E", "A", "actor",
                    new CreateOptionGroupReq("第二组", BigDecimal.ZERO, BigDecimal.ONE), "second").configNo();
            assertThatThrownBy(() -> s.replaceOptionGroupItems("E", "A", second, "actor", request, "collision"))
                    .isInstanceOf(BizException.class);
            assertThat(s.getOptionGroup("E", "A", first).config().data().items()).hasSize(1);
            assertThat(s.getOptionGroup("E", "A", second).config().data().items()).isEmpty();
            assertThat(s.getOptionGroup("E", "A", second).config().revision()).isZero();
            assertThat(f.sql().queryForObject("SELECT COUNT(*) FROM fnb_operation_receipt", Integer.class)).isEqualTo(3);
        });
    }

    @Test void rollsBackTheCompleteDefinitionWhenOutboxFails() {
        runner().withUserConfiguration(StorePolicyPublicationTest.Publication.class,
                OptionGroupServiceTest.Groups.class).run(c -> {
            var f = fixture(c); var s = c.getBean(OptionGroupService.class); String group = create(s);
            c.getBean(OptionGroupServiceTest.Failure.class).enabled.set(true);
            assertThatThrownBy(() -> s.replaceOptionGroupItems("E", "A", group, "actor",
                    req(0, List.of(SelectionRuleTest.item("A", "V", "0", "1", "0")), List.of("G")), "rollback"))
                    .isInstanceOf(RuntimeException.class);
            assertThat(s.getOptionGroup("E", "A", group).config().revision()).isZero();
            for (String table : List.of("prd_spec_value", "prd_spec_usage")) {
                assertThat(f.sql().queryForObject("SELECT COUNT(*) FROM " + table, Integer.class)).isZero();
            }
            for (String table : List.of("fnb_operation_receipt", "sys_idempotent")) {
                assertThat(f.sql().queryForObject("SELECT COUNT(*) FROM " + table, Integer.class)).isOne();
            }
            // 草稿写不再发事件（cf7eea13b 删了只存档的 *_CHANGED），失败的发布也已回滚：发件箱一条都没有
            assertThat(f.sql().queryForObject("SELECT COUNT(*) FROM sys_outbox", Integer.class)).isZero();
        });
    }

    private UpdateOptionGroupReq update(String group, long version, String name, String min, String max) {
        return new UpdateOptionGroupReq(group, version, name, new BigDecimal(min), new BigDecimal(max));
    }
    private void refused(ErrorCode code, org.assertj.core.api.ThrowableAssert.ThrowingCallable call) {
        assertThatThrownBy(call).isInstanceOfSatisfying(BizException.class,
                e -> assertThat(e.errorCode()).isEqualTo(code));
    }
    @Test void updateChangesLimitsBackToDraftAndReplaysOnlyTheSameRequest() {
        runner().withUserConfiguration(StorePolicyPublicationTest.Publication.class,
                OptionGroupServiceTest.Groups.class).run(c -> {
            var f = fixture(c); var s = c.getBean(OptionGroupService.class); String group = create(s);
            s.replaceOptionGroupItems("E", "A", group, "actor",
                    req(0, List.of(SelectionRuleTest.item("A", "V", "0", "2", "1")), List.of("G")), "items");
            f.sql().update("UPDATE prd_spec_dim SET status='ACTIVE' WHERE dim_no=?", group);
            var request = update(group, 1, " 甜度 ", "1", "3");
            var result = s.updateOptionGroup("E", "A", "actor", request, "update");
            assertThat(result.version()).isEqualTo(2);
            assertThat(s.updateOptionGroup("E", "A", "actor", request, "update")).isEqualTo(result);
            var saved = s.getOptionGroup("E", "A", group).config();
            assertThat(saved.status()).isEqualTo("DRAFT");
            assertThat(saved.data().name()).isEqualTo("甜度");
            assertThat(saved.data().minQty()).isEqualByComparingTo("1");
            assertThat(saved.data().maxQty()).isEqualByComparingTo("3");
            assertThat(saved.data().items()).hasSize(1);
            assertThat(f.sql().queryForObject("SELECT COUNT(*) FROM fnb_operation_receipt WHERE action='UPDATE_OPTION_GROUP'",
                    Integer.class)).isOne();
            refused(ErrorCode.CONFLICT, () -> s.updateOptionGroup("E", "A", "actor", request, "stale"));
            assertThatThrownBy(() -> s.updateOptionGroup("E", "A", "actor",
                    update(group, 2, "甜度", "0", "3"), "update")).isInstanceOf(BizException.class);
        });
    }
    @Test void updateRefusesLimitsTooSmallForItemsForeignEntityAndDisabledGroup() {
        runner().withUserConfiguration(StorePolicyPublicationTest.Publication.class,
                OptionGroupServiceTest.Groups.class).run(c -> {
            var f = fixture(c); var s = c.getBean(OptionGroupService.class); String group = create(s);
            s.replaceOptionGroupItems("E", "A", group, "actor",
                    req(0, List.of(SelectionRuleTest.item("A", "V", "0", "2", "2")), List.of()), "items");
            refused(ErrorCode.BAD_REQUEST, () -> s.updateOptionGroup("E", "A", "actor",
                    update(group, 1, "甜度", "0", "1"), "small"));
            refused(ErrorCode.BAD_REQUEST, () -> s.updateOptionGroup("E", "A", "actor",
                    update(group, 1, "甜度", "3", "2"), "crossed"));
            refused(ErrorCode.NOT_FOUND, () -> s.updateOptionGroup("OTHER", "B", "actor",
                    update(group, 1, "甜度", "0", "2"), "foreign"));
            f.sql().update("UPDATE prd_spec_dim SET status='DISABLED' WHERE dim_no=?", group);
            refused(ErrorCode.CONFLICT, () -> s.updateOptionGroup("E", "A", "actor",
                    update(group, 1, "甜度", "0", "2"), "disabled"));
            assertThat(s.getOptionGroup("E", "A", group).config().revision()).isEqualTo(1);
        });
    }

    @Test void disableIsFinalForDraftsKeepsPublishedRevisionAndIgnoresExistingReferences() {
        runner().withUserConfiguration(StorePolicyPublicationTest.Publication.class,
                OptionGroupServiceTest.Groups.class).run(c -> {
            var f = fixture(c); var s = c.getBean(OptionGroupService.class); String group = create(s);
            s.replaceOptionGroupItems("E", "A", group, "actor",
                    req(0, List.of(SelectionRuleTest.item("A", "V", "0", "1", "0")), List.of("G")), "items");
            var request = new SetConfigStatusReq(group, 1L, "DISABLED", "换新口味");
            refused(ErrorCode.NOT_FOUND, () -> s.setStatusOptionGroup("OTHER", "B", "actor", request, "foreign"));
            refused(ErrorCode.CONFLICT, () -> s.setStatusOptionGroup("E", "A", "actor",
                    new SetConfigStatusReq(group, 0L, "DISABLED", "换新口味"), "stale"));
            refused(ErrorCode.BAD_REQUEST, () -> s.setStatusOptionGroup("E", "A", "actor",
                    new SetConfigStatusReq(group, 1L, "ACTIVE", "换新口味"), "target"));
            var result = s.setStatusOptionGroup("E", "A", "actor", request, "disable");
            assertThat(result.version()).isEqualTo(2);
            assertThat(s.setStatusOptionGroup("E", "A", "actor", request, "disable")).isEqualTo(result);
            var saved = s.getOptionGroup("E", "A", group).config();
            assertThat(saved.status()).isEqualTo("DISABLED");
            assertThat(saved.data().items()).hasSize(1);
            assertThat(f.sql().queryForObject("SELECT scope_ref FROM prd_spec_usage", String.class)).isEqualTo("G");
            assertThat(f.sql().queryForObject("SELECT reason FROM fnb_operation_receipt WHERE action='DISABLE_OPTION_GROUP'",
                    String.class)).isEqualTo("换新口味");
            refused(ErrorCode.CONFLICT, () -> s.replaceOptionGroupItems("E", "A", group, "actor",
                    req(2, List.of(), List.of()), "edit"));
        });
    }
}
