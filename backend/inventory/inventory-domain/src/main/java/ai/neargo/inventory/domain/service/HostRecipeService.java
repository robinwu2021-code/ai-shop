package ai.neargo.inventory.domain.service;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/**
 * 配方（TDD-进销存独立服务与多业态 §2.34）：餐饮出品扣料按 SKU 与时点取生效配方，配方在这里维护与发布。
 *
 * <p>成品是宿主 SKU 号（与物料 external_ref 同一套编号），行物料是本服务的物料号（宿主从 {@code materials/by-sku}
 * 拿到的那个，与生产扣料行的 {@code itemRef} 同一个）。行带保存时的物料定义摘要，生产扣料行的 {@code definitionHash}
 * 直接取它。版本摘要 {@code definitionHash} 同内容同摘要（{@code ExactFacts.recipeHash}）。
 *
 * <p>用量由宿主按餐饮 {@code ProductionDemandPolicy} 的口径算，本服务不算用量。
 */
public interface HostRecipeService {

    String DRAFT = "DRAFT";
    String ACTIVE = "ACTIVE";
    String DEFAULT_CODE = "DEFAULT";

    /** 建草稿；同门店 + SKU + 变体已有草稿 → CONFLICT */
    Recipe create(String ownerId, String actor, Draft draft);

    /** 整体替换草稿定义；已发布 → CONFLICT */
    Recipe replace(String ownerId, String actor, String recipeNo, Definition definition);

    /** 草稿 → 生效版本；{@code effectiveFrom} 空 = 当前时刻；上一版截止于新起点 */
    Recipe publish(String ownerId, String actor, String recipeNo, Instant effectiveFrom);

    /** 每个 SKU 在 {@code at}（空 = 当前）生效的那一版；没有的 SKU 不在结果里 */
    List<Recipe> effective(String ownerId, String storeNo, List<String> skuNos, String recipeCode, Instant at);

    /** 版本历史：草稿在前，已发布按版本号倒序；{@code recipeCode} 空 = 所有变体 */
    List<Recipe> history(String ownerId, String storeNo, String skuNo, String recipeCode);

    Recipe get(String ownerId, String recipeNo);

    record LineInput(String lineNo, String itemRef, BigDecimal qty, String unit, BigDecimal lossRate) {
    }

    record AdjustmentInput(String optionItemNo, String targetLineNo, String action, BigDecimal qty, String unit,
                           String optionIdentityHash) {
    }

    record Definition(BigDecimal yieldQty, String yieldUnit, List<LineInput> lines,
                      List<AdjustmentInput> adjustments) {
    }

    record Draft(String storeNo, String skuNo, String recipeCode, BigDecimal yieldQty, String yieldUnit,
                 List<LineInput> lines, List<AdjustmentInput> adjustments) {

        public Definition definition() {
            return new Definition(yieldQty, yieldUnit, lines, adjustments);
        }
    }

    record Line(String lineNo, String itemRef, BigDecimal qty, String unit, BigDecimal lossRate,
                String materialDefinitionHash) {
    }

    record Adjustment(String optionItemNo, String targetLineNo, String action, BigDecimal qty, String unit,
                      String optionIdentityHash) {
    }

    record Recipe(String recipeNo, String storeNo, String skuNo, String recipeCode, BigDecimal yieldQty,
                  String yieldUnit, String status, Integer versionNo, Instant effectiveFrom, Instant effectiveTo,
                  String definitionHash, List<Line> lines, List<Adjustment> adjustments) {
    }
}
