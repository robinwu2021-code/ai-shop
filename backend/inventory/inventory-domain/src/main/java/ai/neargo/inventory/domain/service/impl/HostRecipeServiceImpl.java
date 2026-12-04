package ai.neargo.inventory.domain.service.impl;

import ai.neargo.inventory.api.InventoryError;
import ai.neargo.inventory.api.InventoryException;
import ai.neargo.inventory.domain.config.ConditionalOnInventory;
import ai.neargo.inventory.domain.entity.InvOwner;
import ai.neargo.inventory.domain.entity.InvRecipe;
import ai.neargo.inventory.domain.entity.InvRecipeAdjustment;
import ai.neargo.inventory.domain.entity.InvRecipeLine;
import ai.neargo.inventory.domain.mapper.InventoryMappers.OwnerMapper;
import ai.neargo.inventory.domain.mapper.InventoryMappers.RecipeAdjustmentMapper;
import ai.neargo.inventory.domain.mapper.InventoryMappers.RecipeLineMapper;
import ai.neargo.inventory.domain.mapper.InventoryMappers.RecipeMapper;
import ai.neargo.inventory.domain.service.HostMaterialCatalogService;
import ai.neargo.inventory.domain.service.HostMaterialCatalogService.MaterialFact;
import ai.neargo.inventory.domain.service.HostRecipeService;
import ai.neargo.inventory.domain.support.ExactFacts;
import ai.neargo.inventory.domain.support.InvKeys;
import ai.neargo.inventory.domain.support.MaterialRules;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 配方（§2.34）。每一版一行：草稿可整体替换，发布时取同门店 + SKU + 变体的最新版加一，上一版截止于新起点；
 * 已发布的不再改。行物料按本业主在用的服务物料核对（基本单位、定义摘要），发布时再核一次 —— 物料定义变了要重存草稿。
 */
@ConditionalOnInventory
@Service
public class HostRecipeServiceImpl implements HostRecipeService {

    private static final Set<String> ACTIONS = Set.of("SET", "ADD", "REMOVE");
    private static final int MAX_ROWS = 100;

    private final OwnerMapper owners;
    private final RecipeMapper heads;
    private final RecipeLineMapper lines;
    private final RecipeAdjustmentMapper adjustments;
    private final HostMaterialCatalogService materials;

    public HostRecipeServiceImpl(OwnerMapper owners, RecipeMapper heads, RecipeLineMapper lines,
                                 RecipeAdjustmentMapper adjustments, HostMaterialCatalogService materials) {
        this.owners = owners;
        this.heads = heads;
        this.lines = lines;
        this.adjustments = adjustments;
        this.materials = materials;
    }

    @Override
    @Transactional(transactionManager = "invTransactionManager")
    public Recipe create(String ownerId, String actor, Draft draft) {
        String code = draft.recipeCode() == null ? DEFAULT_CODE : draft.recipeCode();
        if (!MaterialRules.validKey(draft.storeNo(), 32) || !MaterialRules.validKey(draft.skuNo(), 32)
                || !MaterialRules.validKey(code, 32)) {
            throw bad("recipe");
        }
        var definition = resolve(ownerId, draft.definition());
        boolean drafting = heads.exists(Wrappers.<InvRecipe>lambdaQuery()
                .eq(InvRecipe::getOwnerId, ownerId).eq(InvRecipe::getStoreNo, draft.storeNo())
                .eq(InvRecipe::getSkuNo, draft.skuNo()).eq(InvRecipe::getRecipeCode, code)
                .eq(InvRecipe::getStatus, DRAFT));
        if (drafting) {
            throw InventoryException.of(InventoryError.CONFLICT, "draft");
        }
        var head = new InvRecipe();
        head.setOwnerId(ownerId);
        head.setRecipeNo(InvKeys.next(InvKeys.RECIPE));
        head.setStoreNo(draft.storeNo());
        head.setSkuNo(draft.skuNo());
        head.setRecipeCode(code);
        head.setStatus(DRAFT);
        head.setCreatedBy(actor);
        head.setUpdatedBy(actor);
        apply(head, definition);
        heads.insert(head);
        insertChildren(head, definition, actor);
        return view(head);
    }

    @Override
    @Transactional(transactionManager = "invTransactionManager")
    public Recipe replace(String ownerId, String actor, String recipeNo, Definition input) {
        var head = draft(ownerId, recipeNo);
        var definition = resolve(ownerId, input);
        apply(head, definition);
        head.setUpdatedBy(actor);
        heads.updateById(head);
        lines.delete(Wrappers.<InvRecipeLine>lambdaQuery()
                .eq(InvRecipeLine::getOwnerId, ownerId).eq(InvRecipeLine::getRecipeNo, recipeNo));
        adjustments.delete(Wrappers.<InvRecipeAdjustment>lambdaQuery()
                .eq(InvRecipeAdjustment::getOwnerId, ownerId).eq(InvRecipeAdjustment::getRecipeNo, recipeNo));
        insertChildren(head, definition, actor);
        return view(head);
    }

    @Override
    @Transactional(transactionManager = "invTransactionManager")
    public Recipe publish(String ownerId, String actor, String recipeNo, Instant effectiveFrom) {
        var head = draft(ownerId, recipeNo);
        var saved = view(head);
        // 物料定义在草稿保存之后变了：配方用量对不上新定义，要宿主重存草稿
        var facts = facts(ownerId, saved.lines().stream().map(Line::itemRef).distinct().toList());
        for (Line line : saved.lines()) {
            MaterialFact fact = facts.get(line.itemRef());
            if (fact == null || !fact.baseUom().equals(line.unit())
                    || !fact.definitionHash().equals(line.materialDefinitionHash())) {
                throw InventoryException.of(InventoryError.CONFLICT, "materialDefinition");
            }
        }
        LocalDateTime from = utc((effectiveFrom == null ? Instant.now() : effectiveFrom).truncatedTo(ChronoUnit.SECONDS));
        InvRecipe latest = heads.selectOne(Wrappers.<InvRecipe>lambdaQuery()
                .eq(InvRecipe::getOwnerId, ownerId).eq(InvRecipe::getStoreNo, head.getStoreNo())
                .eq(InvRecipe::getSkuNo, head.getSkuNo()).eq(InvRecipe::getRecipeCode, head.getRecipeCode())
                .isNotNull(InvRecipe::getVersionNo)
                .orderByDesc(InvRecipe::getVersionNo)
                .last("LIMIT 1 FOR UPDATE"));
        if (latest != null) {
            if (!from.isAfter(latest.getEffectiveFrom())) {
                throw InventoryException.of(InventoryError.CONFLICT, "effectiveFrom");
            }
            latest.setEffectiveTo(from);
            latest.setUpdatedBy(actor);
            heads.updateById(latest);
        }
        head.setVersionNo(latest == null ? 1 : latest.getVersionNo() + 1);
        head.setStatus(ACTIVE);
        head.setEffectiveFrom(from);
        head.setUpdatedBy(actor);
        try {
            heads.updateById(head);
        } catch (DuplicateKeyException concurrent) {
            throw InventoryException.of(InventoryError.CONFLICT, "versionNo");
        }
        return view(head);
    }

    @Override
    @Transactional(transactionManager = "invTransactionManager", readOnly = true)
    public List<Recipe> effective(String ownerId, String storeNo, List<String> skuNos, String recipeCode,
                                  Instant at) {
        String code = recipeCode == null ? DEFAULT_CODE : recipeCode;
        if (!MaterialRules.validKey(storeNo, 32) || !MaterialRules.validKey(code, 32)) {
            throw bad("storeNo");
        }
        MaterialRules.validateLookup(storeNo, skuNos);
        LocalDateTime when = utc(at == null ? Instant.now() : at);
        return heads.selectList(Wrappers.<InvRecipe>lambdaQuery()
                        .eq(InvRecipe::getOwnerId, ownerId).eq(InvRecipe::getStoreNo, storeNo)
                        .in(InvRecipe::getSkuNo, skuNos).eq(InvRecipe::getRecipeCode, code)
                        .eq(InvRecipe::getStatus, ACTIVE)
                        .le(InvRecipe::getEffectiveFrom, when)
                        .and(w -> w.isNull(InvRecipe::getEffectiveTo).or().gt(InvRecipe::getEffectiveTo, when))
                        .orderByAsc(InvRecipe::getSkuNo))
                .stream().map(this::view).toList();
    }

    @Override
    @Transactional(transactionManager = "invTransactionManager", readOnly = true)
    public List<Recipe> history(String ownerId, String storeNo, String skuNo, String recipeCode) {
        return heads.selectList(Wrappers.<InvRecipe>lambdaQuery()
                        .eq(InvRecipe::getOwnerId, ownerId).eq(InvRecipe::getStoreNo, storeNo)
                        .eq(InvRecipe::getSkuNo, skuNo)
                        .eq(recipeCode != null, InvRecipe::getRecipeCode, recipeCode))
                .stream()
                .sorted(Comparator.comparing((InvRecipe r) -> r.getVersionNo() == null ? Integer.MAX_VALUE
                        : r.getVersionNo()).reversed().thenComparing(InvRecipe::getRecipeCode))
                .map(this::view).toList();
    }

    @Override
    @Transactional(transactionManager = "invTransactionManager", readOnly = true)
    public Recipe get(String ownerId, String recipeNo) {
        return view(head(ownerId, recipeNo, false));
    }

    // ---------------------------------------------------------------- 定义

    private record Resolved(BigDecimal yieldQty, String yieldUnit, List<Line> lines, List<Adjustment> adjustments) {
    }

    /** 校验定义并补上物料定义摘要；物料不在 404，单位不是基本单位 409，其余不合法 400 */
    private Resolved resolve(String ownerId, Definition d) {
        if (d.lines() == null || d.lines().isEmpty() || d.lines().size() > MAX_ROWS
                || d.adjustments() != null && d.adjustments().size() > MAX_ROWS
                || !MaterialRules.validKey(d.yieldUnit(), 16)) {
            throw bad("definition");
        }
        BigDecimal yield = quantity(d.yieldQty(), false);
        var facts = facts(ownerId, d.lines().stream().map(LineInput::itemRef).distinct().toList());
        var lineNos = new HashSet<String>();
        var resolved = new ArrayList<Line>();
        for (LineInput l : d.lines()) {
            if (l == null || !MaterialRules.validKey(l.lineNo(), 32) || !lineNos.add(l.lineNo())
                    || !MaterialRules.validKey(l.unit(), 16)
                    || l.lossRate() == null || l.lossRate().signum() < 0 || l.lossRate().compareTo(BigDecimal.ONE) >= 0
                    || l.lossRate().stripTrailingZeros().scale() > 6) {
                throw bad("line");
            }
            MaterialFact fact = facts.get(l.itemRef());
            if (fact == null) {
                throw InventoryException.of(InventoryError.NOT_FOUND, "itemRef");
            }
            if (!fact.baseUom().equals(l.unit())) {
                throw InventoryException.of(InventoryError.CONFLICT, "unit");
            }
            resolved.add(new Line(l.lineNo(), l.itemRef(), quantity(l.qty(), false), l.unit(),
                    l.lossRate().stripTrailingZeros(), fact.definitionHash()));
        }
        Map<String, Line> byNo = resolved.stream().collect(Collectors.toMap(Line::lineNo, Function.identity()));
        var targets = new HashSet<List<String>>();
        var changes = new ArrayList<Adjustment>();
        for (AdjustmentInput a : d.adjustments() == null ? List.<AdjustmentInput>of() : d.adjustments()) {
            Line target = a == null ? null : byNo.get(a.targetLineNo());
            if (target == null || !MaterialRules.validKey(a.optionItemNo(), 32)
                    || !targets.add(List.of(a.optionItemNo(), a.targetLineNo()))
                    || !ACTIONS.contains(a.action()) || !target.unit().equals(a.unit())
                    || "REMOVE".equals(a.action()) != (a.qty() == null)
                    || a.optionIdentityHash() != null && !MaterialRules.validKey(a.optionIdentityHash(), 64)) {
                throw bad("adjustment");
            }
            changes.add(new Adjustment(a.optionItemNo(), a.targetLineNo(), a.action(),
                    a.qty() == null ? null : quantity(a.qty(), true), a.unit(), a.optionIdentityHash()));
        }
        return new Resolved(yield, d.yieldUnit(), List.copyOf(resolved), List.copyOf(changes));
    }

    private Map<String, MaterialFact> facts(String ownerId, List<String> itemRefs) {
        InvOwner owner = owners.selectOne(Wrappers.<InvOwner>lambdaQuery().eq(InvOwner::getOwnerId, ownerId));
        if (owner == null) {
            throw InventoryException.of(InventoryError.FORBIDDEN, "owner");
        }
        // 物料定义摘要里有商家号：取凭证业主的宿主编号，与物料目录 / 生产扣料同一个
        return materials.materials(ownerId, owner.getExternalRef(), itemRefs).stream()
                .collect(Collectors.toMap(MaterialFact::itemId, Function.identity()));
    }

    private static void apply(InvRecipe head, Resolved d) {
        head.setYieldQty(d.yieldQty());
        head.setYieldUnit(d.yieldUnit());
        head.setDefinitionHash(ExactFacts.recipeHash(head.getSkuNo(), head.getRecipeCode(), d.yieldQty(),
                d.yieldUnit(), d.lines(), d.adjustments()));
    }

    private void insertChildren(InvRecipe head, Resolved d, String actor) {
        int sort = 0;
        for (Line l : d.lines()) {
            var row = new InvRecipeLine();
            row.setOwnerId(head.getOwnerId());
            row.setRecipeNo(head.getRecipeNo());
            row.setLineNo(l.lineNo());
            row.setItemRef(l.itemRef());
            row.setQty(l.qty());
            row.setUnit(l.unit());
            row.setLossRate(l.lossRate());
            row.setMaterialDefinitionHash(l.materialDefinitionHash());
            row.setSortNo(sort++);
            row.setCreatedBy(actor);
            lines.insert(row);
        }
        sort = 0;
        for (Adjustment a : d.adjustments()) {
            var row = new InvRecipeAdjustment();
            row.setOwnerId(head.getOwnerId());
            row.setRecipeNo(head.getRecipeNo());
            row.setOptionItemNo(a.optionItemNo());
            row.setTargetLineNo(a.targetLineNo());
            row.setAction(a.action());
            row.setQty(a.qty());
            row.setUnit(a.unit());
            row.setSortNo(sort++);
            row.setOptionIdentityHash(a.optionIdentityHash());
            row.setCreatedBy(actor);
            adjustments.insert(row);
        }
    }

    // ---------------------------------------------------------------- 读

    private InvRecipe draft(String ownerId, String recipeNo) {
        var head = head(ownerId, recipeNo, true);
        if (!DRAFT.equals(head.getStatus())) {
            throw InventoryException.of(InventoryError.CONFLICT, "published");
        }
        return head;
    }

    /** 他家业主的配方号与不存在同样回 404 */
    private InvRecipe head(String ownerId, String recipeNo, boolean lock) {
        var query = Wrappers.<InvRecipe>lambdaQuery()
                .eq(InvRecipe::getOwnerId, ownerId).eq(InvRecipe::getRecipeNo, recipeNo);
        if (lock) {
            query.last("FOR UPDATE");
        }
        InvRecipe head = heads.selectOne(query);
        if (head == null) {
            throw InventoryException.of(InventoryError.NOT_FOUND, "recipeNo");
        }
        return head;
    }

    private Recipe view(InvRecipe h) {
        var rows = lines.selectList(Wrappers.<InvRecipeLine>lambdaQuery()
                .eq(InvRecipeLine::getOwnerId, h.getOwnerId()).eq(InvRecipeLine::getRecipeNo, h.getRecipeNo())
                .orderByAsc(InvRecipeLine::getSortNo));
        var changes = adjustments.selectList(Wrappers.<InvRecipeAdjustment>lambdaQuery()
                .eq(InvRecipeAdjustment::getOwnerId, h.getOwnerId())
                .eq(InvRecipeAdjustment::getRecipeNo, h.getRecipeNo())
                .orderByAsc(InvRecipeAdjustment::getSortNo));
        return new Recipe(h.getRecipeNo(), h.getStoreNo(), h.getSkuNo(), h.getRecipeCode(), strip(h.getYieldQty()),
                h.getYieldUnit(), h.getStatus(), h.getVersionNo(), instant(h.getEffectiveFrom()),
                instant(h.getEffectiveTo()), h.getDefinitionHash(),
                rows.stream().map(l -> new Line(l.getLineNo(), l.getItemRef(), strip(l.getQty()), l.getUnit(),
                        strip(l.getLossRate()), l.getMaterialDefinitionHash())).toList(),
                changes.stream().map(a -> new Adjustment(a.getOptionItemNo(), a.getTargetLineNo(), a.getAction(),
                        strip(a.getQty()), a.getUnit(), a.getOptionIdentityHash())).toList());
    }

    // ---------------------------------------------------------------- 小工具

    /** 配方列是 DECIMAL(18,6)：最多 6 位小数、12 位整数 */
    private static BigDecimal quantity(BigDecimal value, boolean zero) {
        BigDecimal exact;
        try {
            exact = ExactFacts.quantity(value, zero);
        } catch (IllegalArgumentException invalid) {
            throw bad("qty");
        }
        if (exact.precision() - exact.scale() > 12) {
            throw bad("qty");
        }
        return exact;
    }

    private static BigDecimal strip(BigDecimal value) {
        // 不出科学计数法（100 → 100，不是 1E+2）
        return value == null ? null : new BigDecimal(value.stripTrailingZeros().toPlainString());
    }

    private static LocalDateTime utc(Instant instant) {
        return LocalDateTime.ofInstant(instant, ZoneOffset.UTC);
    }

    private static Instant instant(LocalDateTime value) {
        return value == null ? null : value.toInstant(ZoneOffset.UTC);
    }

    private static InventoryException bad(String field) {
        return InventoryException.of(InventoryError.BAD_REQUEST, field);
    }
}
