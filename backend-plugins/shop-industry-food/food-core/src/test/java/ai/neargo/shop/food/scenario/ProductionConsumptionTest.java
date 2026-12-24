package ai.neargo.shop.food.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.pricing.PricingSnapshotHash;
import ai.neargo.shop.food.dto.CartSelectionInput;
import ai.neargo.shop.food.dto.CartVO;
import ai.neargo.shop.food.dto.CatalogItemVO;
import ai.neargo.shop.food.dto.CatalogMenuVO;
import ai.neargo.shop.food.dto.CatalogSkuVO;
import ai.neargo.shop.food.dto.CatalogVO;
import ai.neargo.shop.food.dto.DiningPriceFacts;
import ai.neargo.shop.food.dto.DishVO;
import ai.neargo.shop.food.dto.KitchenContracts.FrozenRoute;
import ai.neargo.shop.food.dto.KitchenContracts.FrozenRoutes;
import ai.neargo.shop.food.dto.MeasurementPolicy;
import ai.neargo.shop.food.dto.OptionGroupConfigVO;
import ai.neargo.shop.food.dto.OrderLineInput;
import ai.neargo.shop.food.dto.PublicationSnapshot;
import ai.neargo.shop.food.dto.PublicationSnapshot.Dependency;
import ai.neargo.shop.food.dto.RecipeAdjustmentVO;
import ai.neargo.shop.food.dto.RecipeLineVO;
import ai.neargo.shop.food.dto.RecipeOptionGroupSnapshot;
import ai.neargo.shop.food.dto.RecipePublicationSnapshot;
import ai.neargo.shop.food.dto.RecipeVO;
import ai.neargo.shop.food.entity.FnbKitchenTask;
import ai.neargo.shop.food.entity.FnbKitchenTicket;
import ai.neargo.shop.food.entity.FnbOrderBatch;
import ai.neargo.shop.food.entity.FnbOrderLine;
import ai.neargo.shop.food.entity.FnbKitchenEvent;
import ai.neargo.shop.food.mapper.FoodMappers.ConfigRevisionMapper;
import ai.neargo.shop.food.mapper.FoodMappers.KitchenTaskMapper;
import ai.neargo.shop.food.mapper.FoodMappers.KitchenTicketMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OrderBatchMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OrderLineMapper;
import ai.neargo.shop.food.mapper.FoodMappers.KitchenEventMapper;
import ai.neargo.shop.food.policy.DiningPriceSourcePolicy;
import ai.neargo.shop.food.policy.ProductionDemandPolicy;
import ai.neargo.shop.food.service.FoodMaintenanceService.Report;
import ai.neargo.shop.food.service.impl.ProductionConsumptionServiceImpl;
import ai.neargo.shop.spi.inventory.InventoryProductionPort;
import ai.neargo.shop.spi.inventory.InventoryProductionPort.Line;
import ai.neargo.shop.spi.inventory.InventoryProductionPort.Receipt;
import ai.neargo.shop.spi.product.DishOfferQueryPort.Offer;
import ai.neargo.shop.spi.product.GoodsCatalogQueryPort.SkuIdentityFact;
import ai.neargo.shop.spi.user.StoreCardQueryPort;
import ai.neargo.shop.spi.user.StoreDirectoryPort.StoreCard;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

class ProductionConsumptionTest {
    private static final String HASH = "a".repeat(64);

    private OrderLineInput selection() {
        return new OrderLineInput(
                "LINE",
                "MENU",
                "ITEM",
                "MR",
                "GOODS",
                "SKU",
                BigDecimal.ONE,
                null,
                null,
                List.of(),
                List.of());
    }

    private RecipePublicationSnapshot recipe(String net, String loss) {
        return recipe("2", net, loss);
    }

    private RecipePublicationSnapshot recipe(String yield, String net, String loss) {
        var recipe =
                new RecipeVO(
                        "RECIPE",
                        "S",
                        "SKU",
                        "DEFAULT",
                        new BigDecimal(yield),
                        "EA",
                        "ACTIVE",
                        1,
                        1,
                        List.of(
                                new RecipeLineVO(
                                        "RL",
                                        "MATERIAL",
                                        new BigDecimal(net),
                                        "EA",
                                        new BigDecimal(loss),
                                        HASH)));
        return new RecipePublicationSnapshot(
                3, "RECIPE", "RECIPE", 1, recipe, List.of(), List.of(), List.of(), null);
    }

    @Test
    void derivesExactGrossQuantityFromFrozenYieldAndLoss() {
        var lines =
                ProductionDemandPolicy.evaluate(
                        recipe("3", "0.25"), selection(), new BigDecimal("2"));
        assertThat(lines).containsExactly(new Line("MATERIAL", new BigDecimal("4"), "EA", HASH));
    }

    @Test
    void preservesExactFractionalDemandAndRoundsNonterminatingDemandUpToInventoryScale() {
        // Terminating demand is never rounded.
        assertThat(ProductionDemandPolicy.evaluate(recipe("1", "0"), selection(), BigDecimal.ONE))
                .containsExactly(new Line("MATERIAL", new BigDecimal("0.5"), "EA", HASH));
        // gross = net * started / (yield * (1 - lossRate)), rounded UP once at the inventory
        // exact-quantity scale (6): stock is never under-consumed and no order fails on division.
        assertThat(
                        ProductionDemandPolicy.evaluate(
                                recipe("1", "0.7"), selection(), BigDecimal.ONE))
                .containsExactly(new Line("MATERIAL", new BigDecimal("1.666667"), "EA", HASH));
        // 1 / 2.7 = 0.3703703...: HALF_UP would give 0.370370 and under-consume.
        assertThat(
                        ProductionDemandPolicy.evaluate(
                                recipe("3", "1", "0.1"), selection(), BigDecimal.ONE))
                .containsExactly(new Line("MATERIAL", new BigDecimal("0.370371"), "EA", HASH));
        // Terminating but finer than the inventory scale: 0.000001 / 2 = 0.0000005 -> 0.000001.
        assertThat(
                        ProductionDemandPolicy.evaluate(
                                recipe("0.000001", "0"), selection(), BigDecimal.ONE))
                .containsExactly(new Line("MATERIAL", new BigDecimal("0.000001"), "EA", HASH));
        // Common parameters all produce a demand line.
        for (var loss : List.of("0.1", "0.05", "0.02", "0.3"))
            for (var yield : List.of("3", "6", "7"))
                assertThat(
                                ProductionDemandPolicy.evaluate(
                                        recipe(yield, "1", loss), selection(), BigDecimal.ONE))
                        .singleElement()
                        .satisfies(
                                l ->
                                        assertThat(l.quantity().stripTrailingZeros().scale())
                                                .isLessThanOrEqualTo(6));
    }

    @Test
    void publishedTasteSelectionWithoutRecipeBindingDoesNotChangeMaterialDemand() {
        var taste =
                new OrderLineInput(
                        "LINE",
                        "MENU",
                        "ITEM",
                        "MR",
                        "GOODS",
                        "SKU",
                        BigDecimal.ONE,
                        null,
                        null,
                        List.of(
                                new CartSelectionInput(
                                        "SPICE", "SPEC_VALUE", "HOT", BigDecimal.ONE, 8L)),
                        List.of());
        assertThat(
                        ProductionDemandPolicy.evaluateComponent(
                                recipe("1", "0"), taste, BigDecimal.ONE))
                .containsExactly(new Line("MATERIAL", new BigDecimal("0.5"), "EA", HASH));
    }

    @Test
    void appliesUniqueSetBeforeAddAndRejectsRemoveConflict() {
        var optionItems =
                List.of(
                        new OptionGroupConfigVO.Item(
                                "O1",
                                "SPEC_VALUE",
                                "V1",
                                null,
                                BigDecimal.ZERO,
                                BigDecimal.ONE,
                                BigDecimal.ZERO,
                                1),
                        new OptionGroupConfigVO.Item(
                                "O2",
                                "SPEC_VALUE",
                                "V2",
                                null,
                                BigDecimal.ZERO,
                                BigDecimal.ONE,
                                BigDecimal.ZERO,
                                2));
        var group =
                new OptionGroupConfigVO(
                        "G",
                        "OPTION_GROUP",
                        1,
                        "ACTIVE",
                        new OptionGroupConfigVO.Data(
                                "Taste",
                                BigDecimal.ZERO,
                                new BigDecimal("2"),
                                null,
                                Map.of(),
                                optionItems));
        var doc =
                new PublicationSnapshot(
                        1,
                        "OPTION_GROUP",
                        "G",
                        1,
                        null,
                        group,
                        List.of(),
                        List.of(),
                        List.of(),
                        null);
        var groupSnapshot =
                new RecipeOptionGroupSnapshot(
                        "GOODS", new Dependency("GR", "OPTION_GROUP", "G", 1, HASH), doc);
        var selected =
                new OrderLineInput(
                        "LINE",
                        "MENU",
                        "ITEM",
                        "MR",
                        "GOODS",
                        "SKU",
                        BigDecimal.ONE,
                        null,
                        null,
                        List.of(
                                new CartSelectionInput("G", "SPEC_VALUE", "V1", BigDecimal.ONE, 1L),
                                new CartSelectionInput(
                                        "G", "SPEC_VALUE", "V2", BigDecimal.ONE, 1L)),
                        List.of());
        var base = recipe("1", "0");
        var adjustments =
                List.of(
                        new RecipeAdjustmentVO(
                                "A1", "O1", "RL", "SET", new BigDecimal("2"), "EA", HASH),
                        new RecipeAdjustmentVO(
                                "A2", "O2", "RL", "ADD", new BigDecimal("2"), "EA", HASH));
        var r = base.recipe();
        var adjusted =
                new RecipeVO(
                        r.recipeNo(),
                        r.storeNo(),
                        r.skuNo(),
                        r.recipeCode(),
                        r.yieldQty(),
                        r.yieldUnit(),
                        r.status(),
                        r.version(),
                        r.configVersion(),
                        r.lines(),
                        adjustments);
        var snapshot =
                new RecipePublicationSnapshot(
                        3,
                        "RECIPE",
                        "RECIPE",
                        1,
                        adjusted,
                        List.of(),
                        List.of(),
                        List.of(groupSnapshot),
                        null);
        assertThat(ProductionDemandPolicy.evaluate(snapshot, selected, BigDecimal.ONE))
                .containsExactly(new Line("MATERIAL", new BigDecimal("2"), "EA", HASH));
        var stale =
                new OrderLineInput(
                        "LINE",
                        "MENU",
                        "ITEM",
                        "MR",
                        "GOODS",
                        "SKU",
                        BigDecimal.ONE,
                        null,
                        null,
                        List.of(
                                new CartSelectionInput(
                                        "G", "SPEC_VALUE", "V1", BigDecimal.ONE, 2L)),
                        List.of());
        assertThatThrownBy(
                        () ->
                                ProductionDemandPolicy.evaluateComponent(
                                        snapshot, stale, BigDecimal.ONE))
                .isInstanceOf(BizException.class);
        var unknown =
                new OrderLineInput(
                        "LINE",
                        "MENU",
                        "ITEM",
                        "MR",
                        "GOODS",
                        "SKU",
                        BigDecimal.ONE,
                        null,
                        null,
                        List.of(
                                new CartSelectionInput(
                                        "G", "SPEC_VALUE", "UNKNOWN", BigDecimal.ONE, 1L)),
                        List.of());
        assertThatThrownBy(
                        () ->
                                ProductionDemandPolicy.evaluateComponent(
                                        snapshot, unknown, BigDecimal.ONE))
                .isInstanceOf(BizException.class);
        var conflictRecipe =
                new RecipeVO(
                        r.recipeNo(),
                        r.storeNo(),
                        r.skuNo(),
                        r.recipeCode(),
                        r.yieldQty(),
                        r.yieldUnit(),
                        r.status(),
                        r.version(),
                        r.configVersion(),
                        r.lines(),
                        List.of(
                                new RecipeAdjustmentVO(
                                        "A1", "O1", "RL", "REMOVE", null, "EA", HASH),
                                adjustments.getLast()));
        var conflicting =
                new RecipePublicationSnapshot(
                        3,
                        "RECIPE",
                        "RECIPE",
                        1,
                        conflictRecipe,
                        List.of(),
                        List.of(),
                        List.of(groupSnapshot),
                        null);
        assertThatThrownBy(
                        () ->
                                ProductionDemandPolicy.evaluate(
                                        conflicting, selected, BigDecimal.ONE))
                .isInstanceOfSatisfying(
                        BizException.class,
                        e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.CONFLICT));
    }

    /**
     * 3 份共用 2KG，分三次各开做 1 份：2×1/3 除不尽，原来开工成功、料却永远扣不到。
     * 按累计份数扣，每次补上与前面的差额，三次合起来正好 2KG。
     */
    @Test
    void partialStartsIssueTheCumulativeShareAndSumToThePlannedQuantity() {
        var f = new ProductionFixture("3", "2");
        var issued = new ArrayList<BigDecimal>();
        for (int i = 0; i < 3; i++) {
            f.start("1");
            assertThat(f.service.consume("E", "S", "A", f.created.get().getEventNo()).status()).isEqualTo("CONFIRMED");
            issued.add(f.command.get().lines().getFirst().quantity());
        }
        assertThat(issued).usingComparatorForType(BigDecimal::compareTo, BigDecimal.class).containsExactly(
                new BigDecimal("0.666667"), new BigDecimal("0.666667"), new BigDecimal("0.666666"));
    }

    /** 后来又开做了别的份，前一次的推算不能跟着变，否则重放会被当成内容不符。 */
    @Test
    void laterStartsDoNotChangeAnEarlierShare() {
        var f = new ProductionFixture("3", "2");
        f.start("1");
        var first = f.created.get();
        var before = f.service.consume("E", "S", "A", first.getEventNo());
        f.start("2");
        f.created.set(first);
        f.posted.set(f.receipt("CONFIRMED"));
        assertThat(f.service.consume("E", "S", "A", first.getEventNo()).lines()).isEqualTo(before.lines());
    }

    /** 用量小到前一次进位就扣完：这一次不用扣，也不该向库存服务要零数量。 */
    @Test
    void aShareAlreadyCoveredByEarlierRoundingNeedsNoIssue() {
        var f = new ProductionFixture("2", "0.000001");
        f.start("1");
        assertThat(f.service.consume("E", "S", "A", f.created.get().getEventNo()).status()).isEqualTo("CONFIRMED");
        clearInvocations(f.inventory);
        f.start("1");
        assertThat(f.service.consume("E", "S", "A", f.created.get().getEventNo()).status()).isEqualTo("NOT_REQUIRED");
        verify(f.inventory, never()).consume(any());
    }

    /** 补料、报废也会除不尽：事件已经记下，料要照样扣到，向上取整。 */
    @Test
    void indivisibleSupplementIsRoundedUpInsteadOfConflicting() {
        var f = new ProductionFixture("3", "2");
        var result = f.service.adjust("E", "S", "A", "TASK", new ai.neargo.shop.food.dto.ProductionContracts.AdjustmentReq(
                0L, "MATERIAL_SUPPLEMENT", BigDecimal.ONE, "补一份"), "adjust");
        assertThat(result.status()).isEqualTo("CONFIRMED");
        assertThat(f.command.get().lines().getFirst().quantity()).isEqualByComparingTo("0.666667");
    }

    /** 标记写着推不出的，重放只给推算，不去碰库存服务。 */
    @Test
    void blockedMarkStaysTheoreticalWithoutAnyInventoryCall() {
        var f = ProductionFixture.confirmed();
        f.db.update("UPDATE fnb_operation_receipt SET result_json=REPLACE(result_json,'CONFIRMED','BLOCKED')");
        var result = f.service.consume("E", "S", "A", "EVENT");
        assertThat(result.status()).isEqualTo("BLOCKED");
        assertThat(result.quantityEvidence()).isEqualTo("THEORETICAL_ONLY");
        assertThat(result.consumptionPending()).isTrue();
        assertThat(result.lines().getFirst().theoryQty()).isEqualByComparingTo("3");
        assertThat(result.lines().getFirst().inventoryIssuedQty()).isNull();
        assertThat(result.totalCostMinor()).isNull();
        verifyNoInteractions(f.inventory);
    }

    /** 实扣与成本现问库存服务；它问不到时状态照给，只少这两项，也不会再扣。 */
    @Test
    void confirmedConsumptionReadsQuantityFromInventoryAndSurvivesItsOutage() {
        var f = ProductionFixture.confirmed();
        var result = f.service.consume("E", "S", "A", "EVENT");
        assertThat(result.status()).isEqualTo("CONFIRMED");
        assertThat(result.consumptionPending()).isFalse();
        assertThat(result.quantityEvidence()).isEqualTo("INVENTORY_ISSUE_ONLY");
        assertThat(result.inventoryOperationRef()).isEqualTo("DOC");
        assertThat(result.lines().getFirst().inventoryIssuedQty()).isEqualByComparingTo("3");
        when(f.inventory.query(any())).thenThrow(new IllegalStateException("inventory down"));
        var offline = f.service.consume("E", "S", "A", "EVENT");
        assertThat(offline.status()).isEqualTo("CONFIRMED");
        assertThat(offline.lines().getFirst().inventoryIssuedQty()).isNull();
        verify(f.inventory, never()).consume(any());
    }

    @Test
    void lossReversalAcknowledgedAsReversedByInventoryServiceIsRecordedAsDisposed() {
        // 库存服务（d9cb8d9f0）对 LOSS 冲回仍回 REVERSED，另记一张报损单；本地按处置记 DISPOSED。
        var f = ProductionFixture.confirmed();
        var c = f.command.get();
        var costed = new Receipt(c.eventNo(), ProductionConsumptionServiceImpl.fingerprint(c), "REVERSED", "DOC",
                c.lines(), 250L, "AED", List.of(new InventoryProductionPort.IssuedLine(
                        "LEAF", "MATERIAL", new BigDecimal("3"), "KG", "DOC", "LEDGER", 250L, "AED", null, "KNOWN")));
        when(f.inventory.reverse(any())).thenReturn(costed);
        var result = f.service.reverse("E", "S", "U", "EVENT", new ai.neargo.shop.food.dto.ProductionContracts.ReverseReq(
                0L, "dropped", "LOSS", "DAMAGED"), "r");
        assertThat(result.status()).isEqualTo("DISPOSED");
        assertThat(f.status()).isEqualTo("DISPOSED");
        assertThat(result.consumptionPending()).isFalse();
        assertThat(result.quantityEvidence()).isEqualTo("INVENTORY_ISSUE_DISPOSED");
        assertThat(result.lines().getFirst().inventoryIssuedQty()).isEqualByComparingTo("3");
        assertThat(result.totalCostMinor()).isEqualTo(250L);
        assertThat(result.costCurrency()).isEqualTo("AED");
        verify(f.inventory, never()).consume(any());
    }

    @Test
    void legacyReversalSerializationDoesNotIntroduceNullFieldsIntoOriginalCommandIdentity() {
        var json=new ObjectMapper();
        var reverse=new InventoryProductionPort.Reverse(ProductionFixture.confirmed().command.get(),"REV","original reason");
        var node=json.readTree(json.writeValueAsString(reverse));
        assertThat(node.has("disposition")).isFalse();assertThat(node.has("reasonCode")).isFalse();
        assertThat(node.has("actorNo")).isFalse();
        var req=json.readTree(json.writeValueAsString(new ai.neargo.shop.food.dto.ProductionContracts.ReverseReq(0L,"reason")));
        assertThat(req.has("disposition")).isFalse();assertThat(req.has("reasonCode")).isFalse();
    }

    @Test
    void strictReceiptGuardRejectsUnmatchedMaterialQuantities() {
        var command = ProductionFixture.confirmed().command.get();
        var invalid = new Receipt(command.eventNo(), ProductionConsumptionServiceImpl.fingerprint(command), "CONFIRMED",
                "DOC", List.of(new Line("MATERIAL", new BigDecimal("99"), "KG", HASH)), null, null);
        assertThatThrownBy(() -> ProductionConsumptionServiceImpl.validate(command, invalid))
                .isInstanceOf(BizException.class);
    }

    @Test
    void validNoRecipeStartCreatesDurableBlockedReceiptInsteadOfPoisoningConsumer() {
        var fixture = new NewEventFixture();
        var first = fixture.service.consume("E", "S", "A", "EVENT");
        assertThat(first.status()).isEqualTo("BLOCKED");
        assertThat(first.quantityEvidence()).isEqualTo("THEORY_UNAVAILABLE:FROZEN_RECIPE_MISSING");
        assertThat(first.lines()).isEmpty();
        assertThat(first.consumptionPending()).isTrue();
        assertThat(first.inventoryOperationRef()).isNull();
        assertThat(first.totalCostMinor()).isNull();
        // Real consumer acknowledges a durable BLOCKED result; replay must return this same stored
        // intent.
        assertThat(fixture.service.consume("E", "S", "A", "EVENT").consumptionNo())
                .isEqualTo(first.consumptionNo());
        assertThat(fixture.marks()).isOne();
        verifyNoInteractions(fixture.inventory, fixture.revisions);
    }

    /** 没有用料清单，是因为菜都不用原料：建不建零售单，开工都不扣料，也不停在「缺配方」。 */
    @Test
    void orderWithoutAPlanNeedsNoMaterials() {
        for (String mode : List.of("POSTPAY", "PREPAY")) needsNoMaterials(mode);
    }

    private static void needsNoMaterials(String mode) {
        var fixture = new NewEventFixture();
        fixture.batch.setPayMode(mode);
        var used = fixture.service.consume("E", "S", "A", "EVENT");
        assertThat(used.status()).isEqualTo("NOT_REQUIRED");
        assertThat(used.lines()).isEmpty();
        assertThat(used.consumptionPending()).isFalse();
        assertThat(fixture.service.consume("E", "S", "A", "EVENT").consumptionNo()).isEqualTo(used.consumptionNo());
        verifyNoInteractions(fixture.inventory);
    }

    @Test
    void validMultipleMakeRoutesRetainReasonWithoutInventingDuplicateMaterialLines() {
        var fixture = new NewEventFixture();
        fixture.batch.setFrozenRequest(
                fixture.json.writeValueAsString(
                        Map.of(
                                "facts",
                                fixture.facts("E"),
                                "kitchenRoutes",
                                new FrozenRoutes(
                                        List.of(
                                                new FrozenRoute(
                                                        "SKU", "STATION", "MAKE", 1, "SR", HASH),
                                                new FrozenRoute(
                                                        "SKU", "SECOND", "MAKE", 1, "SR2",
                                                        HASH))))));
        var receipt = fixture.service.consume("E", "S", "A", "EVENT");
        assertThat(receipt.status()).isEqualTo("BLOCKED");
        assertThat(receipt.quantityEvidence()).isEqualTo("THEORY_UNAVAILABLE:MULTIPLE_MAKE_ROUTES");
        assertThat(receipt.lines()).isEmpty();
        verifyNoInteractions(fixture.inventory, fixture.revisions);
    }

    /** 库存把一件记成 PIECE，菜品按 EA 卖，是同一件：开工不能当成对不上 */
    @Test
    void pieceCountedByInventoryMatchesADishSoldByEach() {
        var withoutRecipe = new NewEventFixture();
        withoutRecipe.line.setUnit("PIECE");
        assertThat(withoutRecipe.service.consume("E", "S", "A", "EVENT").quantityEvidence())
                .isEqualTo("THEORY_UNAVAILABLE:FROZEN_RECIPE_MISSING");
        var withoutPlan = new NewEventFixture();
        withoutPlan.line.setUnit("PIECE");
        withoutPlan.batch.setPayMode("POSTPAY");
        assertThat(withoutPlan.service.consume("E", "S", "A", "EVENT").status()).isEqualTo("NOT_REQUIRED");
    }

    @Test
    void damagedStoredSaleUnitCannotBeDowngradedToBlocked() {
        var fixture = new NewEventFixture();
        fixture.line.setUnit("KG");
        assertThatThrownBy(() -> fixture.service.consume("E", "S", "A", "EVENT"))
                .isInstanceOf(BizException.class);
        assertThat(fixture.marks()).isZero();
        verifyNoInteractions(fixture.inventory, fixture.revisions);
    }

    @Test
    void crossEntityFrozenEvidenceStillFailsBeforeBlockedProjectionOrStockCall() {
        var fixture = new NewEventFixture();
        var snapshot = fixture.json.readTree(fixture.batch.getFrozenRequest());
        var foreign = fixture.facts("OTHER");
        fixture.batch.setFrozenRequest(
                fixture.json.writeValueAsString(
                        Map.of("facts", foreign, "kitchenRoutes", snapshot.get("kitchenRoutes"))));
        assertThatThrownBy(() -> fixture.service.consume("E", "S", "A", "EVENT"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(fixture.marks()).isZero();
        verifyNoInteractions(fixture.inventory, fixture.revisions);
    }

    @Test
    void corruptedFrozenSourceHashIsNotSilentlyDowngradedToBlocked() {
        var fixture = new NewEventFixture();
        var facts = fixture.facts("E");
        var invalid = new DiningPriceFacts(facts.schemaVersion(), facts.payload(), "0".repeat(64));
        var snapshot = fixture.json.readTree(fixture.batch.getFrozenRequest());
        fixture.batch.setFrozenRequest(
                fixture.json.writeValueAsString(
                        Map.of("facts", invalid, "kitchenRoutes", snapshot.get("kitchenRoutes"))));
        assertThatThrownBy(() -> fixture.service.consume("E", "S", "A", "EVENT"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(fixture.marks()).isZero();
        verifyNoInteractions(fixture.inventory, fixture.revisions);
    }

    @Test
    void recoveryFindsCommittedSourceBeforeFirstConsumptionWasPrepared() {
        var f = new NewEventFixture();
        when(f.sources.unconsumed(1)).thenReturn(List.of(
                new ai.neargo.shop.food.service.support.ProductionSourceQuery.Source("E", "S", "EVENT")), List.of());
        assertThat(f.service.recover(2)).isEqualTo(new Report(0, 1));
        assertThat(f.db.queryForObject("SELECT result_json FROM fnb_operation_receipt WHERE object_no='EVENT'",
                String.class)).contains("\"status\":\"BLOCKED\"");
        assertThat(f.service.recover(2)).isEqualTo(new Report(0, 0));
        assertThat(f.marks()).isOne();
        verifyNoInteractions(f.inventory);
    }

    @Test
    void existingPendingWorkAndMissingSourcesShareOneRecoveryBudget() {
        var f = new NewEventFixture();
        var service = org.mockito.Mockito.spy(f.service);
        f.db.update("INSERT INTO fnb_operation_receipt(entity_no,store_no,operation_no,object_type,object_no,action,"
                + "request_no,request_hash,result_json,operator_no) VALUES('E','S','F','PRODUCTION','OLD','CONSUME','OLD','h',"
                + "'{\"status\":\"UNKNOWN\"}','A')");
        var done = mock(ai.neargo.shop.food.dto.ProductionContracts.ConsumptionVO.class);
        org.mockito.Mockito.doReturn(done).when(service).consume("E", "S", "SYSTEM", "OLD");
        org.mockito.Mockito.doReturn(done).when(service).consume("E", "S2", "SYSTEM", "NEW");
        when(f.sources.unconsumed(1)).thenReturn(List.of(new ai.neargo.shop.food.service.support.ProductionSourceQuery.Source("E", "S2", "NEW")));
        assertThat(service.recover(2)).isEqualTo(new Report(2, 0));
        verify(f.sources).unconsumed(1);
        verify(service).consume("E", "S2", "SYSTEM", "NEW");
    }

    @Test
    void oneUnresolvedSourceDoesNotStopOtherSourcesInTheRecoveryBatch() {
        var f = new NewEventFixture();
        var service = org.mockito.Mockito.spy(f.service);
        when(f.sources.unconsumed(2)).thenReturn(List.of(
                new ai.neargo.shop.food.service.support.ProductionSourceQuery.Source("E", "S", "BAD"),
                new ai.neargo.shop.food.service.support.ProductionSourceQuery.Source("E", "S2", "GOOD")));
        org.mockito.Mockito.doThrow(new IllegalStateException("unavailable")).when(service).consume("E", "S", "SYSTEM", "BAD");
        org.mockito.Mockito.doReturn(mock(ai.neargo.shop.food.dto.ProductionContracts.ConsumptionVO.class))
                .when(service).consume("E", "S2", "SYSTEM", "GOOD");
        assertThat(service.recover(4)).isEqualTo(new Report(1, 1));
    }

    private static class NewEventFixture {
        final ObjectMapper json = new ObjectMapper();
        final InventoryProductionPort inventory = mock(InventoryProductionPort.class);
        final ConfigRevisionMapper revisions = mock(ConfigRevisionMapper.class);
        final org.springframework.jdbc.core.JdbcTemplate db;
        final FnbOrderBatch batch = new FnbOrderBatch();
        final FnbOrderLine line = new FnbOrderLine();
        final KitchenEventMapper events = mock(KitchenEventMapper.class);
        final ai.neargo.shop.food.service.support.ProductionSourceQuery sources =
                mock(ai.neargo.shop.food.service.support.ProductionSourceQuery.class);
        final ProductionConsumptionServiceImpl service;

        NewEventFixture() {
            var source = new org.springframework.jdbc.datasource.DriverManagerDataSource(
                    "jdbc:h2:mem:production_" + java.util.UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", "");
            db = new org.springframework.jdbc.core.JdbcTemplate(source);
            ReceiptTable.create(db);
            var event = new FnbKitchenEvent();
            event.setEntityNo("E");
            event.setEventNo("EVENT");
            event.setTaskNo("TASK");
            event.setAction("START");
            event.setQty(BigDecimal.ONE);
            event.setCreatedAt(LocalDateTime.of(2026, 10, 24, 0, 0));
            when(events.selectOne(any())).thenReturn(event);
            var tasks = mock(KitchenTaskMapper.class);
            var task = new FnbKitchenTask();
            task.setEntityNo("E");
            task.setTaskNo("TASK");
            task.setTicketNo("TICKET");
            task.setFoodLineNo("FL");
            task.setStationNo("STATION");
            task.setRouteVersion(1L);
            task.setTaskRole("MAKE");
            task.setQty(BigDecimal.ONE);
            when(tasks.selectOne(any())).thenReturn(task);
            var tickets = mock(KitchenTicketMapper.class);
            var ticket = new FnbKitchenTicket();
            ticket.setEntityNo("E");
            ticket.setTicketNo("TICKET");
            ticket.setBatchNo("BATCH");
            ticket.setKind("MAKE");
            when(tickets.selectOne(any())).thenReturn(ticket);
            var batches = mock(OrderBatchMapper.class);
            batch.setEntityNo("E");
            batch.setStoreNo("S");
            batch.setBatchNo("BATCH");
            batch.setStatus("ACCEPTED");
            batch.setBusinessDate(LocalDate.of(2026, 10, 24));
            batch.setFrozenRequest(
                    json.writeValueAsString(
                            Map.of(
                                    "facts",
                                    facts("E"),
                                    "kitchenRoutes",
                                    new FrozenRoutes(
                                            List.of(
                                                    new FrozenRoute(
                                                            "SKU", "STATION", "MAKE", 1, "SR",
                                                            HASH))))));
            when(batches.selectOne(any())).thenReturn(batch);
            var orderLines = mock(OrderLineMapper.class);
            line.setEntityNo("E");
            line.setBatchNo("BATCH");
            line.setFoodLineNo("FL");
            line.setGoodsNo("GOODS");
            line.setSkuNo("SKU");
            line.setSourceLineRef("LINE");
            line.setQty(BigDecimal.ONE);
            line.setUnit("EA");
            when(orderLines.selectOne(any())).thenReturn(line);
            var stores = mock(StoreCardQueryPort.class);
            when(stores.cards(any()))
                    .thenReturn(
                            Map.of(
                                    "S",
                                    new StoreCard(
                                            "S", "Store", "E", null, "ACTIVE", true, null, null,
                                            null, null, 0, 0)));
            service =
                    new ProductionConsumptionServiceImpl(
                            ProductionFixture.receipts(source),
                            batches,
                            orderLines,
                            tickets,
                            tasks,
                            events,
                            revisions,
                            stores,
                            inventory,
                            json,
                            new org.springframework.jdbc.datasource.DataSourceTransactionManager(source))
                            .withSourceQuery(sources);
        }

        int marks() {
            return db.queryForObject("SELECT COUNT(*) FROM fnb_operation_receipt", Integer.class);
        }

        DiningPriceFacts facts(String entity) {
            var selected =
                    new OrderLineInput(
                            "LINE",
                            "MENU",
                            "ITEM",
                            "MR",
                            "GOODS",
                            "SKU",
                            BigDecimal.ONE,
                            null,
                            null,
                            List.of(),
                            List.of());
            var cart =
                    new CartVO(
                            "CART",
                            "S",
                            null,
                            null,
                            null,
                            "OPEN",
                            "H5",
                            "PICKUP",
                            null,
                            1L,
                            List.of(selected));
            var menu = new CatalogMenuVO("MENU", "MR", 1L, "Menu", 0, null, List.of());
            var item =
                    new CatalogItemVO(
                            "MENU",
                            "ITEM",
                            "CATEGORY",
                            "Category",
                            "GOODS",
                            "Dish",
                            null,
                            new DishVO(
                                    "GOODS",
                                    "SINGLE",
                                    0,
                                    null,
                                    new MeasurementPolicy("EA", "COUNT", 0, null),
                                    0,
                                    0),
                            List.of(),
                            List.of(
                                    new CatalogSkuVO(
                                            "SKU", null, null, 100L, "CNY", "KNOWN", 10, "KNOWN",
                                            true, false, null, true, false, null)));
            var catalog = new CatalogVO("S", "H5", "PICKUP", null, List.of(menu), List.of(item));
            var offer =
                    new Offer("SKU", "GOODS", entity, "S", 100L, "CNY", "KNOWN", 10, "KNOWN", true);
            var units = DiningPriceSourcePolicy.compose(cart, catalog, Map.of("SKU", offer), json);
            var payload =
                    new DiningPriceFacts.Payload(
                            entity,
                            null,
                            cart,
                            List.of(new DiningPriceFacts.MenuRef("MENU", "MR", 1, HASH, List.of())),
                            List.of(new SkuIdentityFact("SKU", "GOODS", entity, "S", 0)),
                            List.of(offer),
                            List.of(
                                    new DiningPriceFacts.Restriction(
                                            "SKU", false, null, true, List.of())),
                            units,
                            new DiningPriceFacts.Composition(List.of(menu), List.of(item)),
                            "CNY",
                            100L);
            return new DiningPriceFacts(1, payload, PricingSnapshotHash.of(payload));
        }
    }
}
