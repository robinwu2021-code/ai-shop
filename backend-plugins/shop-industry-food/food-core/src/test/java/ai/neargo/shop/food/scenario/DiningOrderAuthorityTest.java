package ai.neargo.shop.food.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.pricing.PricingSnapshotHash;
import ai.neargo.shop.food.dto.CartVO;
import ai.neargo.shop.food.dto.CatalogSkuVO;
import ai.neargo.shop.food.dto.ConfigRevisionContentVO;
import ai.neargo.shop.food.dto.ConfigRevisionVO;
import ai.neargo.shop.food.dto.RecipeLineVO;
import ai.neargo.shop.food.dto.RecipePublicationSnapshot;
import ai.neargo.shop.food.dto.RecipeVO;
import ai.neargo.shop.food.dto.CatalogItemVO;
import ai.neargo.shop.food.dto.DiningIdentityContracts.PartyVO;
import ai.neargo.shop.food.dto.DiningPriceFacts;
import ai.neargo.shop.food.dto.DishVO;
import ai.neargo.shop.food.dto.MeasurementPolicy;
import ai.neargo.shop.food.dto.OrderLineInput;
import ai.neargo.shop.food.service.ConfigRevisionService;
import ai.neargo.shop.food.service.DiningIdentityService;
import ai.neargo.shop.food.service.DiningPricingFactsService;
import ai.neargo.shop.food.policy.PublicationDocuments;
import ai.neargo.shop.food.service.impl.DiningOrderAuthorityServiceImpl;
import ai.neargo.shop.spi.inventory.InventoryDemandPlanFacts;
import ai.neargo.shop.spi.inventory.MaterialCatalogFacts;
import ai.neargo.shop.spi.inventory.MaterialCatalogQueryPort;
import ai.neargo.shop.spi.inventory.MaterialCatalogQueryPort.MaterialFact;
import ai.neargo.shop.spi.inventory.MaterialCatalogQueryPort.SkuMaterialFact;
import ai.neargo.shop.spi.product.GoodsCatalogQueryPort.SkuIdentityFact;
import ai.neargo.shop.spi.trade.IndustryOrderPort.Command;
import ai.neargo.shop.spi.trade.IndustryOrderPort.Identity;
import ai.neargo.shop.spi.trade.IndustryOrderPort.Mode;
import ai.neargo.shop.spi.trade.PricingSourceFactsPort.Credentials;
import ai.neargo.shop.spi.trade.PricingSourceRef;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

class DiningOrderAuthorityTest {
    private final DiningPricingFactsService facts = mock(DiningPricingFactsService.class);
    private final DiningIdentityService parties = mock(DiningIdentityService.class);
    private final MaterialCatalogQueryPort materials = mock(MaterialCatalogQueryPort.class);
    private final ConfigRevisionService revisions = mock(ConfigRevisionService.class);
    private final DiningOrderAuthorityServiceImpl service =
            new DiningOrderAuthorityServiceImpl(
                    facts,
                    parties,
                    revisions,
                    materials,
                    new ObjectMapper());
    private final PricingSourceRef source =
            new PricingSourceRef("FOOD", "CART", "C", 3, null, null);
    private final Command command =
            new Command(
                    new Identity("MAIN", "E", "S", "U", "STAFF"),
                    source,
                    null,
                    "Q",
                    "a".repeat(64),
                    Mode.POSTPAY,
                    null);

    private DiningPriceFacts source(
            List<DiningPriceFacts.Unit> units, MeasurementPolicy measure, String session) {
        return source(units, measure, session, List.of(), List.of());
    }

    private DiningPriceFacts source(
            List<DiningPriceFacts.Unit> units,
            MeasurementPolicy measure,
            String session,
            List<CatalogSkuVO> skus,
            List<DiningPriceFacts.DependencyRef> dependencies) {
        var line =
                new OrderLineInput(
                        "L",
                        "M",
                        "I",
                        "R",
                        "G",
                        "SKU",
                        units.getFirst().quantity(),
                        null,
                        null,
                        List.of(),
                        List.of());
        var cart =
                new CartVO(
                        "C",
                        "S",
                        null,
                        session,
                        session == null ? "U" : null,
                        "OPEN",
                        "POS",
                        "PICKUP",
                        null,
                        3L,
                        List.of(line));
        var item =
                new CatalogItemVO(
                        "M",
                        "I",
                        "CAT",
                        "Category",
                        "G",
                        "Dish",
                        null,
                        new DishVO("G", "SINGLE", 0, null, measure, 0, 0),
                        List.of(),
                        skus);
        var payload =
                new DiningPriceFacts.Payload(
                        "E",
                        null,
                        cart,
                        List.of(
                                new DiningPriceFacts.MenuRef(
                                        "M", "R", 1, "a".repeat(64), dependencies)),
                        List.of(),
                        List.of(),
                        List.of(),
                        units,
                        new DiningPriceFacts.Composition(List.of(), List.of(item)),
                        "CNY",
                        100L);
        var result = new DiningPriceFacts(1, payload, PricingSnapshotHash.of(payload));
        when(facts.staff("E", "S", "C", 3)).thenReturn(result);
        return result;
    }

    private DiningPriceFacts.Unit unit(String sku, String ref, String kind, String quantity) {
        return new DiningPriceFacts.Unit(
                "L", ref.repeat(64), kind, "G", sku, "v1", new BigDecimal(quantity), 100L, 100L);
    }

    private void material(String sku, String unit) {
        when(materials.getSkuMaterials("E", "S", List.of(sku)))
                .thenReturn(
                        List.of(
                                new SkuMaterialFact(
                                        sku,
                                        new MaterialFact(
                                                "ITEM_" + sku,
                                                "E",
                                                "Native material",
                                                unit,
                                                "KG".equals(unit) ? 1 : 0,
                                                "OWN",
                                                "BASE_ONLY",
                                                "INTEGER_ONLY",
                                                MaterialCatalogFacts.definitionHash(
                                                        "ITEM_" + sku,
                                                        "E",
                                                        "Native material",
                                                        unit,
                                                        "KG".equals(unit) ? 1 : 0,
                                                        "OWN")))));
    }

    @Test
    void nativePieceAliasRetainsActualInventoryUnitAndStableDemandIdentity() {
        source(
                List.of(unit("SKU", "a", "MAIN", "2")),
                new MeasurementPolicy("EA", "COUNT", 0, null),
                null);
        material("SKU", "PIECE");
        var plan = service.demandPlan(command, "ORDER", "SUB");
        assertThat(InventoryDemandPlanFacts.validate(plan)).isEqualTo(plan);
        assertThat(plan.branches())
                .singleElement()
                .satisfies(
                        branch -> {
                            assertThat(branch.unit()).isEqualTo("PIECE");
                            assertThat(branch.leaves().getFirst().quantity())
                                    .isEqualByComparingTo("2");
                            assertThat(branch.leaves().getFirst().definitionHash())
                                    .isEqualTo(
                                            MaterialCatalogFacts.definitionHash(
                                                    "ITEM_SKU",
                                                    "E",
                                                    "Native material",
                                                    "PIECE",
                                                    0,
                                                    "OWN"));
                        });
        assertThat(service.demandPlan(command, "ORDER", "SUB")).isEqualTo(plan);
    }

    /** 不记库存的菜：餐饮自己占的清单里没有它，全都不记就没有清单；给零售的那份照旧列全。 */
    @Test
    void untrackedDishIsLeftOutOfEveryPlan() {
        source(List.of(unit("SKU", "a", "MAIN", "1"), unit("SKU2", "b", "BUNDLE_INCLUDED", "1"),
                        unit("SKU3", "c", "BUNDLE_INCLUDED", "1")),
                new MeasurementPolicy("EA", "COUNT", 0, null), null);
        material("SKU2", "EA");
        material("SKU3", "EA");
        var tracked = new java.util.HashSet<>(List.of("SKU2"));
        service.withManaged(skus -> skus.stream().filter(tracked::contains)
                .collect(java.util.stream.Collectors.toSet()));

        assertThat(service.ownPlan(command, "B").branches()).singleElement()
                .satisfies(branch -> assertThat(branch.leaves().getFirst().itemRef()).isEqualTo("SKU2"));
        assertThat(service.demandPlan(command, "O", "S").branches()).singleElement()
                .satisfies(branch -> assertThat(branch.leaves().getFirst().itemRef()).isEqualTo("SKU2"));
        tracked.clear();
        assertThat(service.ownPlan(command, "B")).isNull();
        assertThat(service.demandPlan(command, "O", "S")).isNull();
    }

    @Test
    void untrackedDishWithARecipeStillTakesItsMaterials() {
        publishedRecipe("3", "1", "0.1");
        service.withManaged(skus -> java.util.Set.of());
        assertThat(service.ownPlan(command, "B").branches()).singleElement()
                .satisfies(branch -> assertThat(branch.kind()).isEqualTo("RECIPE_MATERIAL"));
        assertThat(service.dishesUsing(command, List.of("MAT"))).isEqualTo("Dish");
        assertThat(service.dishesUsing(prepay(), List.of("MAT"))).isEqualTo("Dish");
    }

    /** 缺库存资料、门店没开库存，都说得出原因；缺货的内部物料号能换回菜名。 */
    @Test
    void stockProblemsNameTheDish() {
        source(List.of(unit("SKU", "a", "MAIN", "1")), new MeasurementPolicy("EA", "COUNT", 0, null), null);
        when(materials.getSkuMaterials("E", "S", List.of("SKU"))).thenReturn(List.of());
        assertThatThrownBy(() -> service.demandPlan(command, "O", "S")).isInstanceOfSatisfying(BizException.class,
                refused -> {
                    assertThat(refused.errorCode()).isEqualTo(ErrorCode.FOOD_DISH_STOCK_UNREADY);
                    assertThat(refused.args()).containsExactly("Dish");
                });
        org.mockito.Mockito.doThrow(BizException.of(ErrorCode.FORBIDDEN)).when(materials)
                .getSkuMaterials("E", "S", List.of("SKU"));
        assertThatThrownBy(() -> service.demandPlan(command, "O", "S")).isInstanceOfSatisfying(BizException.class,
                refused -> assertThat(refused.errorCode()).isEqualTo(ErrorCode.FOOD_STORE_STOCK_UNREADY));
        org.mockito.Mockito.reset(materials);
        material("SKU", "EA");
        assertThat(service.dishesUsing(prepay(), List.of("ITEM_SKU"))).isEqualTo("Dish");
        assertThat(service.dishesUsing(command, List.of("ELSE"))).isEmpty();
    }

    /** Published recipe whose demand fraction does not terminate: 1 / (3 * (1 - 0.1)). */
    private void publishedRecipe(String yield, String net, String loss) {
        String materialHash =
                MaterialCatalogFacts.definitionHash("MAT", "E", "Flour", "EA", 0, "OWN");
        var recipe =
                new RecipeVO(
                        "REC",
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
                                        "MAT",
                                        new BigDecimal(net),
                                        "EA",
                                        new BigDecimal(loss),
                                        materialHash)),
                        List.of());
        var body =
                new RecipePublicationSnapshot(
                        3,
                        "RECIPE",
                        "REC",
                        1,
                        recipe,
                        List.of(new SkuIdentityFact("SKU", "G", "E", "S", 0)),
                        List.of(
                                new MaterialFact(
                                        "MAT", "E", "Flour", "EA", 0, "OWN", "BASE_ONLY",
                                        "INTEGER_ONLY", materialHash)),
                        List.of(),
                        null);
        var json = new ObjectMapper();
        String document = PublicationDocuments.freeze(json, body);
        String hash = PublicationDocuments.hash(json, document);
        when(revisions.getRevision("E", "S", "RECREV"))
                .thenReturn(
                        new ConfigRevisionContentVO(
                                new ConfigRevisionVO(
                                        "RECREV", "RECIPE", "REC", 1, null, hash, "ACTIVE"),
                                document));
        source(
                List.of(unit("SKU", "a", "MAIN", "1")),
                new MeasurementPolicy("EA", "COUNT", 0, null),
                null,
                List.of(
                        new CatalogSkuVO(
                                "SKU", null, "REC", 100L, "CNY", null, null, null, true, false,
                                null, true, false, null)),
                List.of(new DiningPriceFacts.DependencyRef("RECIPE", "REC", "RECREV", 1, hash)));
    }

    @Test
    void nonTerminatingRecipeDemandIsRoundedUpToInventoryScaleInsteadOfFailingTheOrder() {
        publishedRecipe("3", "1", "0.1");
        var plan = service.demandPlan(command, "ORDER", "SUB");
        assertThat(InventoryDemandPlanFacts.validate(plan)).isEqualTo(plan);
        var leaf = plan.branches().getFirst().leaves().getFirst();
        assertThat(plan.branches().getFirst().kind()).isEqualTo("RECIPE_MATERIAL");
        assertThat(leaf.itemRef()).isEqualTo("MAT");
        // 1 / 2.7 = 0.370370...: never under-consume, at the inventory DECIMAL(24,6) scale.
        assertThat(leaf.quantity()).isEqualByComparingTo("0.370371");
        assertThat(service.demandPlan(command, "ORDER", "SUB")).isEqualTo(plan);
    }

    private Command prepay() {
        return new Command(command.identity(), source, null, "Q", "a".repeat(64), Mode.PREPAY, null);
    }

    @Test
    void prepaidRecipeDishReservesMaterialsWithTheSamePlanAsPostpay() {
        publishedRecipe("3", "1", "0.1");
        var plan = service.demandPlan(prepay(), "ORDER", "SUB");
        assertThat(plan).isEqualTo(service.demandPlan(command, "ORDER", "SUB"));
        assertThat(plan.branches()).singleElement()
                .satisfies(branch -> assertThat(branch.kind()).isEqualTo("RECIPE_MATERIAL"));
    }

    @Test
    void prepaidOrderWithoutAnyRecipeKeepsTheFinishedGoodsReservation() {
        source(List.of(unit("SKU", "a", "MAIN", "2")), new MeasurementPolicy("EA", "COUNT", 0, null), null);
        assertThat(service.demandPlan(prepay(), "ORDER", "SUB")).isNull();
    }

    /** 套餐的可选菜各占各的货，与后付同一份清单；清单少了它，零售不收这张单。 */
    @Test
    void prepaidBundleWithoutAnyRecipeStillCarriesOneBranchPerChosenDish() {
        source(List.of(unit("SKU", "a", "MAIN", "1"), unit("CHILD", "b", "BUNDLE_INCLUDED", "2")),
                new MeasurementPolicy("EA", "COUNT", 0, null), null);
        material("CHILD", "EA");
        var plan = service.demandPlan(prepay(), "ORDER", "SUB");
        assertThat(plan).isEqualTo(service.demandPlan(command, "ORDER", "SUB"));
        assertThat(plan.branches()).singleElement().satisfies(branch -> {
            assertThat(branch.sourceComponentRef()).isEqualTo("b".repeat(64));
            assertThat(branch.quantity()).isEqualByComparingTo("2");
        });
    }

    @Test
    void bundleContainerHasNoPhysicalDemandButIncludedChildDoes() {
        source(
                List.of(
                        unit("SKU", "a", "MAIN", "1"),
                        unit("CHILD", "b", "BUNDLE_INCLUDED", "0.5")),
                new MeasurementPolicy("EA", "COUNT", 0, null),
                null);
        material("CHILD", "KG");
        var plan = service.demandPlan(command, "ORDER", "SUB");
        assertThat(plan.branches())
                .singleElement()
                .satisfies(
                        branch -> {
                            assertThat(branch.sourceComponentRef()).isEqualTo("b".repeat(64));
                            assertThat(branch.leaves().getFirst().itemRef()).isEqualTo("CHILD");
                            assertThat(branch.quantity()).isEqualByComparingTo("0.5");
                        });
    }

    /**
     * b91bcc006 起，加料单位必须对应恰好一个已选的加料选项，并按冻结的加料定义展开；
     * 只有一个裸 ADDON 单位、没有选项来源时不得凭空产生库存需求。
     * 加料按定义展开、叶子身份互不重复的正路由 {@code DiningChannelModifierDemandTest} 覆盖。
     */
    @Test
    void addonWithoutItsSelectedModifierIsRejectedInsteadOfInventingDemand() {
        source(
                List.of(unit("SKU", "a", "MAIN", "1"), unit("ADD", "b", "ADDON", "2")),
                new MeasurementPolicy("EA", "COUNT", 0, null),
                null);
        material("SKU", "EA");
        material("ADD", "EA");
        assertThatThrownBy(() -> service.demandPlan(command, "ORDER", "SUB"))
                .isInstanceOf(BizException.class);
        var mainOnly =
                source(
                        List.of(unit("SKU", "a", "MAIN", "1")),
                        new MeasurementPolicy("EA", "COUNT", 0, null),
                        null);
        assertThat(mainOnly).isNotNull();
        var plan = service.demandPlan(command, "ORDER", "SUB");
        assertThat(InventoryDemandPlanFacts.validate(plan).branches()).hasSize(1);
        assertThat(
                        plan.branches().stream()
                                .flatMap(branch -> branch.leaves().stream())
                                .map(leaf -> leaf.leafRef()))
                .doesNotHaveDuplicates()
                .allMatch(ref -> ref.length() == 64);
    }

    @Test
    void exactWeightNeverConvertsAgainstDifferentNativeUnit() {
        source(
                List.of(unit("SKU", "a", "MAIN", "1.275")),
                new MeasurementPolicy("KG", "WEIGHT", 3, null),
                null);
        material("SKU", "KG");
        assertThat(service.demandPlan(command, "ORDER", "SUB").branches().getFirst().quantity())
                .isEqualByComparingTo("1.275");
        material("SKU", "G");
        assertThatThrownBy(() -> service.demandPlan(command, "ORDER", "SUB"))
                .isInstanceOf(BizException.class);
    }

    @Test
    void anonymousPartyRequiresTheOriginalCartSessionAndCreatesNoAccountIdentity() {
        source(
                List.of(unit("SKU", "a", "MAIN", "1")),
                new MeasurementPolicy("EA", "COUNT", 0, null),
                "GUEST");
        when(parties.party("E", "S", "GUEST"))
                .thenReturn(
                        new PartyVO(
                                "GUEST",
                                "E",
                                "S",
                                "GUEST",
                                null,
                                "Guest",
                                Instant.now().plusSeconds(100),
                                List.of("STAFF_PARTY"),
                                null,
                                null,
                                0,
                                0));
        var guest =
                new Command(
                        new Identity("MAIN", "E", "S", null, "STAFF", "GUEST"),
                        source,
                        null,
                        "Q",
                        "a".repeat(64),
                        Mode.POSTPAY,
                        null);
        var party = service.party(guest);
        assertThat(party.partyNo()).isEqualTo("GUEST");
        assertThat(guest.identity().buyerNo()).isEmpty();
        assertThatThrownBy(() -> service.party(command)).isInstanceOf(BizException.class);
    }

    /** 散客桌：购物车没有会话，代客方必须属于同一张桌单，而且只能由店员下单（不带顾客凭证）。 */
    @Test
    void sessionlessTableCartAcceptsOnlyAPartyOfTheSameCheckPlacedByStaff() {
        var picked = source(
                List.of(unit("SKU", "a", "MAIN", "1")), new MeasurementPolicy("EA", "COUNT", 0, null), null).payload();
        var cart = new CartVO("C", "S", "CHECK", null, null, "OPEN", "POS", "DINE_IN", null, 3L, picked.cart().lines());
        var payload = new DiningPriceFacts.Payload("E", null, cart, picked.menus(), List.of(), List.of(), List.of(),
                picked.units(), picked.composition(), "CNY", 100L);
        when(facts.staff("E", "S", "C", 3))
                .thenReturn(new DiningPriceFacts(1, payload, PricingSnapshotHash.of(payload)));
        when(parties.party("E", "S", "TABLE")).thenReturn(tableParty("TABLE", "CHECK"));
        when(parties.party("E", "S", "OTHER")).thenReturn(tableParty("OTHER", "ELSEWHERE"));

        assertThat(service.party(placedFor("TABLE")).partyNo()).isEqualTo("TABLE");
        assertThatThrownBy(() -> service.party(placedFor("OTHER"))).isInstanceOf(BizException.class);
    }

    /** 先付散客：没有桌单也没有会话，只收店员下的先付单，代客方也不能挂着别的桌单。 */
    @Test
    void cartWithoutCheckOrSessionAcceptsAPartyOnlyForStaffPrepay() {
        var picked = source(
                List.of(unit("SKU", "a", "MAIN", "1")), new MeasurementPolicy("EA", "COUNT", 0, null), null).payload();
        var cart = new CartVO("C", "S", null, null, null, "OPEN", "POS", "DINE_IN", null, 3L, picked.cart().lines());
        var payload = new DiningPriceFacts.Payload("E", null, cart, picked.menus(), List.of(), List.of(), List.of(),
                picked.units(), picked.composition(), "CNY", 100L);
        when(facts.staff("E", "S", "C", 3))
                .thenReturn(new DiningPriceFacts(1, payload, PricingSnapshotHash.of(payload)));
        when(parties.party("E", "S", "WALK-IN")).thenReturn(tableParty("WALK-IN", null));
        when(parties.party("E", "S", "OTHER")).thenReturn(tableParty("OTHER", "ELSEWHERE"));

        assertThat(service.party(placedFor("WALK-IN", Mode.PREPAY)).partyNo()).isEqualTo("WALK-IN");
        assertThatThrownBy(() -> service.party(placedFor("OTHER", Mode.PREPAY))).isInstanceOf(BizException.class);
        assertThatThrownBy(() -> service.party(placedFor("WALK-IN", Mode.POSTPAY)))
                .isInstanceOf(BizException.class);

        // 外带没有桌，后付也收散客；不能挂着桌单的代客方
        var takeaway = new CartVO("C", "S", null, null, null, "OPEN", "POS", "PICKUP", null, 3L, picked.cart().lines());
        var pickup = new DiningPriceFacts.Payload("E", null, takeaway, picked.menus(), List.of(), List.of(), List.of(),
                picked.units(), picked.composition(), "CNY", 100L);
        when(facts.staff("E", "S", "C", 3))
                .thenReturn(new DiningPriceFacts(1, pickup, PricingSnapshotHash.of(pickup)));
        assertThat(service.party(placedFor("WALK-IN", Mode.POSTPAY)).partyNo()).isEqualTo("WALK-IN");
        assertThatThrownBy(() -> service.party(placedFor("OTHER", Mode.POSTPAY))).isInstanceOf(BizException.class);
    }

    /** 后付桌一张桌单一辆车（X69）：只看送的人在不在这张桌单上，不看车是谁建的、建车的人还在不在。 */
    @Test
    void sharedCheckCartIsPlacedByAnyGuestOfTheCheckOrStaffWhoeverOpenedIt() {
        var picked = source(
                List.of(unit("SKU", "a", "MAIN", "1")), new MeasurementPolicy("EA", "COUNT", 0, null), null).payload();
        var opened = new CartVO("C", "S", "CHECK", "GUEST-1", "MEMBER-1", "OPEN", "QR", "DINE_IN", null, 3L,
                picked.cart().lines());
        cart(picked, opened);
        when(parties.party("E", "S", "GUEST-1")).thenThrow(BizException.of(ErrorCode.FORBIDDEN));
        when(parties.party("E", "S", "GUEST-2")).thenReturn(tableParty("GUEST-2", "CHECK"));
        when(parties.party("E", "S", "TABLE")).thenReturn(tableParty("TABLE", "CHECK"));
        when(parties.party("E", "S", "OTHER")).thenReturn(tableParty("OTHER", "ELSEWHERE"));

        assertThat(service.party(guest("GUEST-2", "GUEST-2")).partyNo()).isEqualTo("GUEST-2");
        assertThat(service.party(placedFor("TABLE")).partyNo()).isEqualTo("TABLE");

        // 别桌的、已经离开的、拿别人会话的都不行
        assertThatThrownBy(() -> service.party(guest("OTHER", "OTHER"))).isInstanceOf(BizException.class);
        assertThatThrownBy(() -> service.party(guest("GUEST-1", "GUEST-1"))).isInstanceOf(BizException.class);
        assertThatThrownBy(() -> service.party(guest("GUEST-2", "TABLE"))).isInstanceOf(BizException.class);
        assertThatThrownBy(() -> service.party(placedFor("OTHER"))).isInstanceOf(BizException.class);

        // 没挂桌单的车照旧只认建车的会话
        cart(picked, new CartVO("C", "S", null, "GUEST-1", null, "OPEN", "H5", "PICKUP", null, 3L,
                picked.cart().lines()));
        when(parties.party("E", "S", "GUEST-2")).thenReturn(tableParty("GUEST-2", null));
        assertThatThrownBy(() -> service.party(guest("GUEST-2", "GUEST-2"))).isInstanceOf(BizException.class);
    }

    private void cart(DiningPriceFacts.Payload picked, CartVO cart) {
        var payload = new DiningPriceFacts.Payload("E", null, cart, picked.menus(), List.of(), List.of(), List.of(),
                picked.units(), picked.composition(), "CNY", 100L);
        var result = new DiningPriceFacts(1, payload, PricingSnapshotHash.of(payload));
        when(facts.staff("E", "S", "C", 3)).thenReturn(result);
        when(facts.customer(eq("C"), any(), eq(3L))).thenReturn(result);
    }

    private Command guest(String party, String session) {
        return new Command(new Identity("MAIN", "E", "S", null, party, party), source,
                new Credentials(session, "secret", null), "Q", "a".repeat(64), Mode.POSTPAY, "H5");
    }

    private Command placedFor(String party) {
        return placedFor(party, Mode.POSTPAY);
    }

    private Command placedFor(String party, Mode mode) {
        return new Command(new Identity("MAIN", "E", "S", null, "STAFF", party), source, null, "Q",
                "a".repeat(64), mode, null);
    }

    private static PartyVO tableParty(String number, String check) {
        return new PartyVO("GUEST", "E", "S", number, null, check, Instant.now().plusSeconds(100),
                List.of("STAFF_PARTY"), check, null, 0, 0);
    }
}
