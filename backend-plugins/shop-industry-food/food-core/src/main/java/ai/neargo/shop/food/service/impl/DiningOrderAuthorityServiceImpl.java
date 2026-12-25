package ai.neargo.shop.food.service.impl;

import ai.neargo.shop.food.service.support.DiningChannelModifierDemand;
import ai.neargo.shop.food.service.support.PriceFactsReuse;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.pricing.PricingSnapshotHash;
import ai.neargo.shop.food.dto.CartAccess;
import ai.neargo.shop.food.dto.DiningPriceFacts;
import ai.neargo.shop.food.dto.OrderLineInput;
import ai.neargo.shop.food.policy.DiningMeasurementPolicy;
import ai.neargo.shop.food.policy.DishNames;
import ai.neargo.shop.food.policy.ProductionDemandPolicy;
import ai.neargo.shop.food.policy.PublicationDocuments;
import ai.neargo.shop.food.policy.RecipePublicationDocuments;
import ai.neargo.shop.food.service.ConfigRevisionService;
import ai.neargo.shop.food.service.DiningIdentityService;
import ai.neargo.shop.food.service.DiningOrderAuthorityService;
import ai.neargo.shop.food.service.DiningPricingFactsService;
import ai.neargo.shop.spi.inventory.InventoryDemandPlanFacts;
import ai.neargo.shop.spi.inventory.InventoryDemandPlanPort.Branch;
import ai.neargo.shop.spi.inventory.InventoryDemandPlanPort.Leaf;
import ai.neargo.shop.spi.inventory.InventoryDemandPlanPort.Plan;
import ai.neargo.shop.spi.inventory.InventoryReservationPort;
import ai.neargo.shop.spi.inventory.MaterialCatalogFacts;
import ai.neargo.shop.spi.inventory.MaterialCatalogQueryPort;
import ai.neargo.shop.spi.inventory.MaterialCatalogQueryPort.MaterialFact;
import ai.neargo.shop.spi.inventory.MaterialCatalogQueryPort.SkuMaterialFact;
import ai.neargo.shop.spi.product.InvManagedPort;
import ai.neargo.shop.spi.trade.IndustryOrderPort.Command;
import ai.neargo.shop.spi.trade.IndustryOrderPort.Mode;
import ai.neargo.shop.spi.trade.PricingSourceFactsPort.Delivery;
import ai.neargo.shop.spi.trade.PricingSourceFactsPort.Party;
import ai.neargo.shop.spi.trade.PricingSourceFactsPort.Scope;

import tools.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * Builds one immutable physical branch per selected component using the original published
 * definitions.
 */
public class DiningOrderAuthorityServiceImpl implements DiningOrderAuthorityService {
    private final DiningPricingFactsService facts;
    private final DiningIdentityService identities;
    private final ConfigRevisionService revisions;
    private final MaterialCatalogQueryPort materials;
    private final ObjectMapper json;

    public DiningOrderAuthorityServiceImpl(
            DiningPricingFactsService facts,
            DiningIdentityService identities,
            ConfigRevisionService revisions,
            MaterialCatalogQueryPort materials,
            ObjectMapper json) {
        this.facts = facts;
        this.identities = identities;
        this.revisions = revisions;
        this.materials = materials;
        this.json = json;
    }

    private InvManagedPort managed;

    /** 哪些菜记库存；没有这个端口时一律当作记 */
    public DiningOrderAuthorityServiceImpl withManaged(InvManagedPort managed) {
        this.managed = managed;
        return this;
    }

    private DiningPriceFacts authorize(Command command) {
        if (command == null
                || command.identity() == null
                || command.source() == null
                || !"FOOD".equals(command.source().sourceSystem())) throw forbidden();
        var id = command.identity();
        var source = command.source();
        var result =
                command.credentials() == null
                        ? facts.staff(
                                id.entityNo(),
                                id.storeNo(),
                                source.sourceNo(),
                                source.sourceVersion())
                        : facts.customer(
                                source.sourceNo(),
                                new CartAccess(
                                        command.credentials().sessionNo(),
                                        command.credentials().accessToken(),
                                        command.credentials().buyerNo()),
                                source.sourceVersion());
        if (!id.entityNo().equals(result.payload().entityNo())
                || !id.storeNo().equals(result.payload().cart().storeNo())) throw forbidden();
        return result;
    }

    @Override
    public Party party(Command command) {
        var result = authorize(command);
        var id = command.identity();
        var cart = result.payload().cart();
        // 购物车没有会话时只收店员送的桌单、先付单与外带单（后付外带能不能下由送单入口的开关管）：代客方由服务端建，桌单是否一致在下面核对
        boolean tableParty = cart.sessionNo() == null && command.credentials() == null
                && (cart.checkNo() != null || command.mode() == Mode.PREPAY
                        || "PICKUP".equals(cart.fulfillment()));
        // 挂着桌单的堂食车是整桌共用的（X69）：不看谁建的，顾客要是出示凭证的那个会话；在不在这张桌单上在下面核对
        boolean shared = cart.checkNo() != null && "DINE_IN".equals(cart.fulfillment()) && command.mode() == Mode.POSTPAY;
        if (id.partyNo() == null) throw forbidden();
        boolean owner = shared
                ? command.credentials() == null || id.partyNo().equals(command.credentials().sessionNo())
                : tableParty || id.partyNo().equals(cart.sessionNo()) && cart.buyerNo() == null;
        if (!owner || id.buyerNo() != null && !id.buyerNo().isEmpty()) throw forbidden();
        var party = identities.party(id.entityNo(), id.storeNo(), id.partyNo());
        if (!id.entityNo().equals(party.entityNo())
                || !id.storeNo().equals(party.storeNo())
                || !Objects.equals(cart.checkNo(), party.checkNo())) throw forbidden();
        return new Party(
                new Scope(id.tenantNo(), id.entityNo(), id.storeNo()),
                id.partyNo(),
                party.deviceNo() == null ? "GUEST" : "DEVICE",
                party.displayName(),
                party.sessionNo(),
                party.deviceNo(),
                command.source().sourceNo(),
                command.source().sourceVersion());
    }

    @Override
    public Delivery delivery(Command command) {
        var result = authorize(command);
        var delivery = result.payload().delivery();
        if (delivery == null || !"DELIVERY".equals(result.payload().cart().fulfillment()))
            throw forbidden();
        var id = command.identity();
        return new Delivery(
                new Scope(id.tenantNo(), id.entityNo(), id.storeNo()),
                command.source().sourceNo(),
                command.source().sourceVersion(),
                delivery.revision(),
                delivery.receiverName(),
                delivery.receiverPhone(),
                delivery.address(),
                delivery.deliveryInstruction(),
                delivery.latE6(),
                delivery.lngE6());
    }

    @Override
    public Plan ownPlan(Command command, String batchNo) {
        return plan(command, batchNo, batchNo);
    }

    @Override
    public Plan demandPlan(Command command, String orderNo, String subOrderNo) {
        try {
            return plan(command, orderNo, subOrderNo);
        } finally {
            // 零售拿清单去占库存，占完要再核对一遍才落单：那一遍必须是现查的
            PriceFactsReuse.renew();
        }
    }

    @Override
    public String dishesUsing(Command command, Collection<String> itemRefs) {
        var payload = authorize(command).payload();
        var plan = plan(command, payload, "DISHES", "DISHES");
        if (plan == null) return "";
        return payload.units().stream()
                .filter(unit -> plan.branches().stream()
                        .filter(branch -> branch.sourceComponentRef().equals(unit.componentRef()))
                        .anyMatch(branch -> uses(command, branch, unit.skuNo(), itemRefs)))
                .map(unit -> DishNames.of(payload, unit.sourceLineNo(), unit.skuNo())).distinct()
                .collect(Collectors.joining(", "));
    }

    /** 成品在清单里记的是规格，缺货报的可能是它对应的物料 */
    private boolean uses(Command command, Branch branch, String sku, Collection<String> itemRefs) {
        if (branch.leaves().stream().anyMatch(leaf -> itemRefs.contains(leaf.itemRef()))) return true;
        return "FINISHED_SKU".equals(branch.kind())
                && stockOf(command.identity().entityNo(), command.identity().storeNo(), sku).stream()
                        .anyMatch(fact -> itemRefs.contains(fact.material().itemId()));
    }

    private Plan plan(Command command, String orderNo, String subOrderNo) {
        var payload = authorize(command).payload();
        // 先付单只有配方菜、套餐与加料才需要清单；全是单点的成品时照旧按成品件数预留
        if (command.mode() == Mode.PREPAY && !anyRecipe(payload)
                && payload.units().stream().allMatch(unit -> "MAIN".equals(unit.kind()))) return null;
        if (command.mode() != Mode.PREPAY && command.mode() != Mode.POSTPAY) return null;
        return plan(command, payload, orderNo, subOrderNo);
    }

    private Plan plan(Command command, DiningPriceFacts.Payload payload, String orderNo, String subOrderNo) {
        var id = command.identity();
        // 没配方又不记库存的菜不进清单
        var tracked = managed == null ? null
                : managed.managedSkus(payload.units().stream().map(DiningPriceFacts.Unit::skuNo).distinct().toList());
        var branches = new ArrayList<Branch>();
        for (var unit : payload.units()) {
            boolean container =
                    "MAIN".equals(unit.kind())
                            && payload.units().stream()
                                    .anyMatch(
                                            other ->
                                                    unit.sourceLineNo().equals(other.sourceLineNo())
                                                            && other.kind().startsWith("BUNDLE_"));
            if (container) continue;
            var selected =
                    payload.cart().lines().stream()
                            .filter(line -> unit.sourceLineNo().equals(line.sourceLineRef()))
                            .findFirst()
                            .orElseThrow(DiningOrderAuthorityServiceImpl::forbidden);
            var menu =
                    payload.menus().stream()
                            .filter(m -> selected.menuNo().equals(m.menuNo()))
                            .findFirst()
                            .orElseThrow(DiningOrderAuthorityServiceImpl::forbidden);
            var menuItem =
                    payload.composition().items().stream()
                            .filter(
                                    item ->
                                            selected.menuNo().equals(item.menuNo())
                                                    && selected.menuItemNo()
                                                            .equals(item.menuItemNo()))
                            .findFirst()
                            .orElseThrow(DiningOrderAuthorityServiceImpl::forbidden);
            String selectedRecipe =
                    "MAIN".equals(unit.kind())
                            ? menuItem.skus().stream()
                                    .filter(sku -> unit.skuNo().equals(sku.skuNo()))
                                    .map(sku -> sku.recipeNo())
                                    .filter(Objects::nonNull)
                                    .findFirst()
                                    .orElse(null)
                            : null;
            var candidates = new ArrayList<DiningPriceFacts.DependencyRef>();
            for (var dependency : menu.dependencies()) {
                if (!"RECIPE".equals(dependency.kind())
                        || "MAIN".equals(unit.kind())
                                && !Objects.equals(selectedRecipe, dependency.configNo())) continue;
                var revision =
                        revisions.getRevision(id.entityNo(), id.storeNo(), dependency.revisionNo());
                if (revision == null
                        || revision.publication() == null
                        || !dependency
                                .contentHash()
                                .equals(
                                        PublicationDocuments.hash(
                                                json, revision.definitionSnapshot())))
                    throw forbidden();
                var recipe =
                        RecipePublicationDocuments.validate(
                                json, dependency.configNo(), revision.definitionSnapshot());
                RecipePublicationDocuments.scope(recipe, id.entityNo(), id.storeNo());
                if (unit.skuNo().equals(recipe.recipe().skuNo())) candidates.add(dependency);
            }
            if (candidates.size() > 1) throw forbidden();
            if("ADDON".equals(unit.kind())) {
                var selectedModifiers=selected.selections().stream().filter(option->"MODIFIER".equals(option.sourceKind()))
                        .filter(option->{var key=List.of("OPTION",option.groupNo(),option.sourceNo());return unit.componentRef().equals(PricingSnapshotHash.of(key))
                                ||unit.componentRef().equals(PricingSnapshotHash.of(List.of(selected.sourceLineRef(),key)));}).toList();
                if(selectedModifiers.size()!=1)throw forbidden();var option=selectedModifiers.getFirst();
                var refs=menu.dependencies().stream().filter(d->"MODIFIER".equals(d.kind())&&option.sourceNo().equals(d.configNo())).toList();
                if(refs.size()!=1)throw forbidden();var definitions=frozenModifierDefinitions(id.entityNo(),id.storeNo(),refs.getFirst());
                var root=definitions.stream().filter(d->refs.getFirst().revisionNo().equals(d.revisionNo())).findFirst().orElseThrow(DiningOrderAuthorityServiceImpl::forbidden);
                var composite=DiningChannelModifierDemand.compilePriced(id.entityNo(),id.storeNo(),unit.componentRef(),unit.quantity(),root,definitions,materials,json);
                if(composite!=null) {
                    var identities=materials.getSkuMaterials(id.entityNo(),id.storeNo(),List.of(unit.skuNo()));
                    if(identities==null||identities.size()!=1||!unit.skuNo().equals(identities.getFirst().skuNo())
                            ||!ai.neargo.shop.food.policy.FoodMaterialFacts.validFact(identities.getFirst().material())
                            ||!id.entityNo().equals(identities.getFirst().material().entityNo()))throw forbidden();
                    String unitName=identities.getFirst().material().baseUom();
                    branches.add(new Branch(unit.componentRef(),subOrderNo,id.storeNo(),"RECIPE_MATERIAL",unit.quantity(),unitName,composite));
                    continue;
                }
            }
            List<Leaf> leaves;
            String kind;
            String revisionNo = null;
            String quantityUnit;
            if (!candidates.isEmpty()) {
                var dep = candidates.getFirst();
                var revision = revisions.getRevision(id.entityNo(), id.storeNo(), dep.revisionNo());
                var recipe =
                        RecipePublicationDocuments.validate(
                                json, dep.configNo(), revision.definitionSnapshot());
                var selection =
                        new OrderLineInput(
                                selected.sourceLineRef(),
                                selected.menuNo(),
                                selected.menuItemNo(),
                                selected.menuRevisionNo(),
                                unit.goodsNo(),
                                unit.skuNo(),
                                unit.quantity(),
                                selected.seatNo(),
                                selected.courseNo(),
                                "MAIN".equals(unit.kind())
                                        ? selected.selections().stream()
                                                .filter(s -> "SPEC_VALUE".equals(s.sourceKind()))
                                                .toList()
                                        : List.of(),
                                List.of());
                var demand =
                        ProductionDemandPolicy.evaluateComponent(
                                recipe, selection, unit.quantity());
                leaves =
                        demand.stream()
                                .map(
                                        l ->
                                                new Leaf(
                                                        PricingSnapshotHash.of(
                                                                List.of(
                                                                        unit.componentRef(),
                                                                        l.itemRef())),
                                                        l.itemRef(),
                                                        l.quantity(),
                                                        l.unit(),
                                                        l.definitionHash()))
                                .toList();
                kind = "RECIPE_MATERIAL";
                revisionNo = dep.revisionNo();
                quantityUnit = recipe.recipe().yieldUnit();
            } else if (tracked != null && !tracked.contains(unit.skuNo())) {
                continue;
            } else {
                var matching = stockOf(id.entityNo(), id.storeNo(), unit.skuNo());
                if (matching == null
                        || matching.size() != 1
                        || !unit.skuNo().equals(matching.getFirst().skuNo()))
                    throw BizException.of(ErrorCode.FOOD_DISH_STOCK_UNREADY,
                            DishNames.of(payload, unit.sourceLineNo(), unit.skuNo()));
                MaterialFact material = matching.getFirst().material();
                if (!ai.neargo.shop.food.policy.FoodMaterialFacts.validFact(material)
                        || !id.entityNo().equals(material.entityNo())) throw forbidden();
                quantityUnit = material.baseUom();
                leaves =
                        List.of(
                                new Leaf(
                                        PricingSnapshotHash.of(List.of(unit.componentRef(), "SKU")),
                                        unit.skuNo(),
                                        unit.quantity(),
                                        quantityUnit,
                                        material.definitionHash(),null,
                                        null));
                kind = "FINISHED_SKU";
            }
            if ("MAIN".equals(unit.kind())) {
                if (!DiningMeasurementPolicy.sameBaseUnit(
                        menuItem.dish().measurement(), quantityUnit)) throw forbidden();
            }
            branches.add(
                    new Branch(
                            unit.componentRef(),
                            subOrderNo,
                            id.storeNo(),
                            kind,
                            unit.quantity(),
                            quantityUnit,
                            leaves,
                            revisionNo));
        }
        if (branches.isEmpty()) return null;
        var scope = new InventoryReservationPort.Scope(id.tenantNo(), id.entityNo(), orderNo);
        var plan = new Plan(scope, orderNo, null, branches);
        return new Plan(scope, orderNo, InventoryDemandPlanFacts.hash(plan), branches);
    }

    /** 库存服务说没有权限，只有一种情况：这家店还没有库位 */
    private List<SkuMaterialFact> stockOf(String entity, String store, String sku) {
        try {
            return materials.getSkuMaterials(entity, store, List.of(sku));
        } catch (BizException refused) {
            if (refused.errorCode() != ErrorCode.FORBIDDEN) throw refused;
            throw BizException.of(ErrorCode.FOOD_STORE_STOCK_UNREADY);
        }
    }

    /** 有没有哪道菜在已发布的菜单里带配方 */
    private static boolean anyRecipe(DiningPriceFacts.Payload payload) {
        return payload.units().stream().filter(unit -> "MAIN".equals(unit.kind())).anyMatch(unit ->
                payload.cart().lines().stream().filter(line -> unit.sourceLineNo().equals(line.sourceLineRef()))
                        .anyMatch(line -> payload.composition().items().stream()
                                .filter(item -> line.menuNo().equals(item.menuNo())
                                        && line.menuItemNo().equals(item.menuItemNo()))
                                .flatMap(item -> item.skus().stream())
                                .filter(sku -> unit.skuNo().equals(sku.skuNo()) && sku.recipeNo() != null)
                                .anyMatch(sku -> payload.menus().stream()
                                        .filter(menu -> line.menuNo().equals(menu.menuNo()))
                                        .flatMap(menu -> menu.dependencies().stream())
                                        .anyMatch(ref -> "RECIPE".equals(ref.kind())
                                                && sku.recipeNo().equals(ref.configNo())))));
    }

    private List<ai.neargo.shop.food.dto.DiningChannelSourceFacts.Definition> frozenModifierDefinitions(String entity,String store,DiningPriceFacts.DependencyRef root) {
        var queue=new java.util.ArrayDeque<DiningPriceFacts.DependencyRef>();queue.add(root);
        var found=new java.util.LinkedHashMap<String,ai.neargo.shop.food.dto.DiningChannelSourceFacts.Definition>();
        while(!queue.isEmpty()) {
            var ref=queue.removeFirst();if(found.containsKey(ref.revisionNo()))continue;if(found.size()>=2000)throw forbidden();
            var revision=revisions.getRevision(entity,store,ref.revisionNo());
            if(!ref.kind().equals(revision.publication().configKind())||!ref.configNo().equals(revision.publication().configNo())
                    ||!ref.contentHash().equals(revision.publication().contentHash())
                    ||!ref.contentHash().equals(PublicationDocuments.hash(json,revision.definitionSnapshot())))throw forbidden();
            found.put(ref.revisionNo(),new ai.neargo.shop.food.dto.DiningChannelSourceFacts.Definition(ref.kind(),ref.configNo(),ref.revisionNo(),ref.revision(),ref.contentHash(),revision.definitionSnapshot()));
            var body=json.readValue(revision.definitionSnapshot(),ai.neargo.shop.food.dto.PublicationSnapshot.class);
            for(var edge:body.dependencies())queue.add(new DiningPriceFacts.DependencyRef(edge.configKind(),edge.configNo(),edge.revisionNo(),edge.revision(),edge.contentHash()));
        }
        return List.copyOf(found.values());
    }
    private static BizException forbidden() {
        return BizException.of(ErrorCode.FORBIDDEN);
    }
}
