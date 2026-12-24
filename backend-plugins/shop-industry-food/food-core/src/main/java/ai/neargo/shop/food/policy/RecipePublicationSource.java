package ai.neargo.shop.food.policy;

import ai.neargo.shop.spi.product.industry.OptionSpecPort;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.food.dto.PublicationSnapshot.Dependency;
import ai.neargo.shop.food.dto.PublicationSnapshot;
import ai.neargo.shop.food.dto.RecipeAdjustmentVO;
import ai.neargo.shop.food.dto.RecipeLineVO;
import ai.neargo.shop.food.dto.RecipeOptionGroupSnapshot;
import ai.neargo.shop.food.dto.RecipePublicationSnapshot;
import ai.neargo.shop.food.dto.PublicationMarketContext;
import ai.neargo.shop.food.dto.RecipeVO;
import ai.neargo.shop.food.entity.FnbConfigRevision;
import ai.neargo.shop.food.entity.FnbRecipe;
import ai.neargo.shop.food.entity.FnbRecipeAdjustment;
import ai.neargo.shop.food.entity.FnbRecipeLine;
import ai.neargo.shop.food.mapper.FoodMappers.RecipeAdjustmentMapper;
import ai.neargo.shop.food.mapper.FoodMappers.RecipeLineMapper;
import ai.neargo.shop.food.mapper.FoodMappers.RecipeMapper;
import ai.neargo.shop.spi.inventory.MaterialCatalogFacts;
import ai.neargo.shop.spi.inventory.MaterialCatalogQueryPort.MaterialFact;
import ai.neargo.shop.spi.product.GoodsCatalogQueryPort.SkuIdentityFact;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import tools.jackson.databind.ObjectMapper;

/** Captures recipe-owned rows plus actual product/group bindings; no remote lookup runs under these locks. */
public final class RecipePublicationSource {
    private final RecipeMapper heads;
    private final RecipeLineMapper lines;
    private final RecipeAdjustmentMapper adjustments;
    private final OptionSpecPort options;
    private final BooleanSupplier enabled;
    private final ObjectMapper json;

    public RecipePublicationSource(RecipeMapper heads, RecipeLineMapper lines, RecipeAdjustmentMapper adjustments,
            OptionSpecPort options,
            BooleanSupplier enabled, ObjectMapper json) {
        this.heads = heads; this.lines = lines; this.adjustments = adjustments;
        this.options = options; this.enabled = enabled; this.json = json;
    }
    public record Group(long workingVersion, String workingStatus, Dependency publication,
            PublicationSnapshot definition, List<String> goodsNos) { }
    public record Captured(RecipeVO recipe, List<Group> groups) { }

    public Captured capture(String entity, String store, String number, boolean lock,
            Function<String, FnbConfigRevision> selected) {
        if (!enabled.getAsBoolean()) throw BizException.of(ErrorCode.NOT_FOUND);
        var query = Wrappers.<FnbRecipe>lambdaQuery().eq(FnbRecipe::getEntityNo, entity)
                .eq(FnbRecipe::getStoreNo, store).eq(FnbRecipe::getRecipeNo, number);
        if (lock) query.last("FOR UPDATE");
        var head = heads.selectOne(query);
        if (head == null) throw BizException.of(ErrorCode.NOT_FOUND);
        if (head.getVersion() == null || head.getVersion() < 0 || head.getConfigVersion() == null
                || head.getConfigVersion() < 0 || !List.of("DRAFT", "ACTIVE").contains(head.getStatus())) throw bad();
        var lineQuery = Wrappers.<FnbRecipeLine>lambdaQuery().eq(FnbRecipeLine::getEntityNo, entity)
                .eq(FnbRecipeLine::getRecipeNo, number).orderByAsc(FnbRecipeLine::getSortNo, FnbRecipeLine::getLineNo);
        var adjustmentQuery = Wrappers.<FnbRecipeAdjustment>lambdaQuery()
                .eq(FnbRecipeAdjustment::getEntityNo, entity).eq(FnbRecipeAdjustment::getRecipeNo, number)
                .orderByAsc(FnbRecipeAdjustment::getSortNo, FnbRecipeAdjustment::getAdjustmentNo);
        if (lock) { lineQuery.last("FOR UPDATE"); adjustmentQuery.last("FOR UPDATE"); }
        var children = lines.selectList(lineQuery);
        var changes = adjustments.selectList(adjustmentQuery);
        if (children.isEmpty() || children.size() > 100 || changes.size() > 100) throw bad();
        var recipe = new RecipeVO(number, store, head.getSkuNo(), head.getRecipeCode(),
                head.getYieldQty(), head.getYieldUnit(), head.getStatus(), head.getVersion(), head.getConfigVersion(),
                children.stream().map(a -> new RecipeLineVO(a.getLineNo(), a.getItemRef(), a.getQty(), a.getUnit(),
                        a.getLossRate(), a.getMaterialDefinitionHash())).toList(),
                changes.stream().map(a -> new RecipeAdjustmentVO(a.getAdjustmentNo(), a.getOptionItemNo(),
                        a.getTargetLineNo(), a.getAction(), a.getQty(), a.getUnit(),
                        a.getOptionIdentityHash())).toList());
        var dependencies = new TreeMap<String, Group>();
        for (var adjustment : recipe.adjustments()) {
            var item = options.item(entity, adjustment.optionItemNo(), lock);
            if (item == null) throw bad();
            String identity = RecipeAdjustmentPolicy.optionIdentity(entity, item.groupNo(), item.itemNo(),
                    item.sourceKind(), item.specValueNo(), item.modifierNo());
            if (!identity.equals(adjustment.optionIdentityHash())) throw BizException.of(ErrorCode.CONFLICT);
            var dependency = dependencies.get(item.groupNo());
            if (dependency == null) {
                var group = options.group(entity, item.groupNo(), lock);
                if (group == null || !List.of("DRAFT", "ACTIVE").contains(group.status())) throw bad();
                var frozen = selected.apply(item.groupNo());
                if (frozen == null) throw bad();
                if ((frozen.getContentSchema() != 1 && frozen.getContentSchema() != 6)
                        || !"OPTION_GROUP".equals(frozen.getConfigKind())
                        || !entity.equals(frozen.getEntityNo()) || !item.groupNo().equals(frozen.getConfigNo())
                        || !PublicationDocuments.hash(json, frozen.getDefinitionSnapshot())
                                .equals(frozen.getContentHash())
                        || PublicationDocuments.validate(json, "OPTION_GROUP", item.groupNo(),
                                frozen.getDefinitionSnapshot()) != frozen.getContentSchema()) throw bad();
                var definition = json.readValue(frozen.getDefinitionSnapshot(), PublicationSnapshot.class);
                dependency = new Group(group.version(), group.status(),
                        new Dependency(frozen.getRevisionNo(), "OPTION_GROUP", item.groupNo(),
                                frozen.getRevision(), frozen.getContentHash()), definition,
                        options.linksOfGroup(entity, item.groupNo(), lock).stream()
                                .map(OptionSpecPort.Link::goodsNo).toList());
                dependencies.put(item.groupNo(), dependency);
            }
            var publishedItem = dependency.definition().optionGroup().data().items().stream()
                    .filter(a -> adjustment.optionItemNo().equals(a.optionItemNo())).findFirst().orElseThrow(
                            RecipePublicationSource::bad);
            if (!identity.equals(RecipeAdjustmentPolicy.optionIdentity(entity, item.groupNo(),
                    publishedItem.optionItemNo(), publishedItem.sourceKind(), publishedItem.specValueNo(),
                    publishedItem.modifierNo()))) throw BizException.of(ErrorCode.CONFLICT);
        }
        return new Captured(recipe, List.copyOf(dependencies.values()));
    }

    public void validateAuthorities(String entity, Captured captured, List<SkuIdentityFact> skus,
            List<MaterialFact> materials) {
        if (skus.size() != 1 || materials == null || materials.size() > 100) {
            throw new IllegalStateException("Invalid recipe authority facts");
        }
        var sku = skus.getFirst();
        if (captured.groups().stream().anyMatch(g -> !g.goodsNos().contains(sku.goodsNo()))) throw bad();
        Map<String, MaterialFact> facts = new HashMap<>();
        var requested = captured.recipe().lines().stream().map(RecipeLineVO::itemRef).distinct().toList();
        for (var fact : materials) {
            if (!ai.neargo.shop.food.policy.FoodMaterialFacts.validFact(fact) || !entity.equals(fact.entityNo())
                    || !requested.contains(fact.itemId()) || facts.putIfAbsent(fact.itemId(), fact) != null) {
                throw new IllegalStateException("Invalid recipe material facts");
            }
        }
        for (var line : captured.recipe().lines()) {
            var fact = facts.get(line.itemRef());
            if (fact == null || !line.unit().equals(fact.baseUom())
                    || !line.materialDefinitionHash().equals(fact.definitionHash())) {
                throw BizException.of(ErrorCode.CONFLICT);
            }
        }
    }

    public RecipePublicationSnapshot document(Captured captured, List<SkuIdentityFact> skus,
            List<MaterialFact> materials, String approval) {
        return document(captured, skus, materials, approval, null);
    }

    /** The owning publisher supplies the already-qualified market; no external lookup runs during capture. */
    public RecipePublicationSnapshot document(Captured captured, List<SkuIdentityFact> skus,
            List<MaterialFact> materials, String approval, PublicationMarketContext context) {
        return new RecipePublicationSnapshot(context == null ? 3 : 6, "RECIPE", captured.recipe().recipeNo(),
                captured.recipe().version(),
                captured.recipe(), skus, materials.stream().sorted(Comparator.comparing(MaterialFact::itemId))
                        .toList(), captured.groups().stream().map(g -> new RecipeOptionGroupSnapshot(
                                skus.getFirst().goodsNo(), g.publication(), g.definition())).toList(),
                approval, context);
    }

    /** 停用的配方不再进新发布的餐牌；没有这份配方时交给原有的缺失判断。 */
    public boolean disabled(String entity, String store, String number) {
        return heads.exists(Wrappers.<FnbRecipe>lambdaQuery().eq(FnbRecipe::getEntityNo, entity)
                .eq(FnbRecipe::getRecipeNo, number).eq(FnbRecipe::getStoreNo, store)
                .eq(FnbRecipe::getStatus, ConfigStatusPolicy.DISABLED));
    }

    public long currentVersion(String entity, String store, String number, boolean lock) {
        if (!enabled.getAsBoolean()) throw BizException.of(ErrorCode.NOT_FOUND);
        var query = Wrappers.<FnbRecipe>lambdaQuery().eq(FnbRecipe::getEntityNo, entity)
                .eq(FnbRecipe::getRecipeNo, number).eq(FnbRecipe::getStoreNo, store);
        if (lock) query.last("FOR UPDATE");
        var row = heads.selectOne(query);
        if (row == null) throw BizException.of(ErrorCode.NOT_FOUND);
        if (row.getVersion() == null || !("DRAFT".equals(row.getStatus()) || "ACTIVE".equals(row.getStatus()))) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
        return row.getVersion();
    }
    public void advance(String entity, String store, String number, long version, FnbConfigRevision revision) {
        var row = heads.selectOne(Wrappers.<FnbRecipe>lambdaQuery().eq(FnbRecipe::getEntityNo, entity)
                .eq(FnbRecipe::getStoreNo, store).eq(FnbRecipe::getRecipeNo, number));
        if (row == null) throw BizException.of(ErrorCode.CONFLICT);
        row.setVersion(version);
        row.setStatus("EFFECTIVE".equals(revision.getStatus()) ? "ACTIVE" : "DRAFT");
        if ("EFFECTIVE".equals(revision.getStatus())) row.setPublishedRevisionNo(revision.getRevisionNo());
        if (heads.updateById(row) != 1) throw BizException.of(ErrorCode.CONFLICT);
    }
    private static BizException bad() { return BizException.of(ErrorCode.BAD_REQUEST); }
}
