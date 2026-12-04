package ai.neargo.inventory.domain.support;

import ai.neargo.inventory.domain.service.HostDemandPlanService.Branch;
import ai.neargo.inventory.domain.service.HostDemandPlanService.Leaf;
import ai.neargo.inventory.domain.service.HostDemandPlanService.Plan;
import ai.neargo.inventory.domain.service.HostProductionService.Command;
import ai.neargo.inventory.domain.service.HostProductionService.Line;
import ai.neargo.inventory.domain.service.HostRecipeService;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import java.util.TreeMap;

/**
 * 精确计划 / 生产扣料 / 物料定义的规范化与摘要（TDD-进销存独立服务与多业态 §2.32）。
 *
 * <p>与商城 {@code InventoryDemandPlanFacts} / {@code InventoryProductionFacts} / {@code MaterialCatalogFacts}
 * / {@code PricingSnapshotHash} <b>逐位相同</b>：计划摘要由宿主算、服务核；生产回执里的请求摘要宿主会比对。
 * 不复用那几个类 —— 独立交付时 {@code shop-base} 不在（同 {@link InvKeys} 的理由）。
 * 商城 {@code ServiceExactStockPortsTest#hashesMatchTheServiceDomain} 比对两边。
 */
public final class ExactFacts {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private ExactFacts() {
    }

    /** 同 {@code PricingSnapshotHash.of}：键排序、小数去尾零后取 SHA-256 */
    public static String hash(Object value) {
        String json = JSON.writeValueAsString(normalize(JSON.valueToTree(value)));
        if (json.getBytes(StandardCharsets.UTF_8).length > 2097152) {
            throw new IllegalArgumentException("Bounded source snapshot required");
        }
        return sha256("PRICING_SOURCE_V1\n" + json);
    }

    private static Object normalize(JsonNode node) {
        if (node.isObject()) {
            var result = new TreeMap<String, Object>();
            node.properties().forEach(e -> result.put(e.getKey(), normalize(e.getValue())));
            return result;
        }
        if (node.isArray()) {
            var result = new ArrayList<Object>();
            node.forEach(item -> result.add(normalize(item)));
            return result;
        }
        if (node.isNumber() && !node.isIntegralNumber()) {
            BigDecimal number = node.decimalValue().stripTrailingZeros();
            return number.scale() < 0 ? number.setScale(0) : number;
        }
        return node;
    }

    private static String sha256(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    // ---------------------------------------------------------------- 物料定义

    /** 同 {@code MaterialCatalogFacts.definitionHash}：长度前缀按字节，任意 Unicode 名称拼接无歧义 */
    public static String definitionHash(String item, String entity, String name, String unit,
                                        Integer weighed, String source) {
        if (!MaterialRules.validDefinition(item, entity, name, unit, weighed, source)) {
            throw new IllegalArgumentException("Invalid material definition");
        }
        try {
            var digest = MessageDigest.getInstance("SHA-256");
            for (String value : new String[]{"material-definition:v1", entity, item, name, unit,
                    weighed.toString(), source, "BASE_ONLY", "INTEGER_ONLY"}) {
                byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
                digest.update(ByteBuffer.allocate(Integer.BYTES).putInt(bytes.length).array());
                digest.update(bytes);
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 unavailable", impossible);
        }
    }

    // ---------------------------------------------------------------- 精确计划

    public static BigDecimal quantity(BigDecimal value, boolean zero) {
        if (value == null
                || value.signum() < 0
                || !zero && value.signum() == 0
                || value.stripTrailingZeros().scale() > 6
                || value.stripTrailingZeros().precision() - value.stripTrailingZeros().scale() > 18) {
            throw new IllegalArgumentException("Exact quantity required");
        }
        return value.stripTrailingZeros();
    }

    public static String planHash(Plan plan) {
        return hash(List.of("INVENTORY_DEMAND_PLAN_V1", plan.scope(), plan.planNo(), canonical(plan)));
    }

    /** 同 {@code InventoryDemandPlanFacts.validate}；不合法抛 {@link IllegalArgumentException} */
    public static Plan validate(Plan plan) {
        if (plan == null || plan.scope() == null || !MaterialRules.validKey(plan.planNo(), 32)
                || plan.branches() == null || plan.branches().isEmpty() || plan.branches().size() > 256) {
            throw new IllegalArgumentException("Invalid plan");
        }
        var components = new HashSet<String>();
        var leaves = new HashSet<String>();
        for (var b : plan.branches()) {
            if (!MaterialRules.validKey(b.sourceComponentRef(), 64)
                    || !components.add(b.sourceComponentRef())
                    || !MaterialRules.validKey(b.storeNo(), 32)
                    || !MaterialRules.validKey(b.fulfillmentRef(), 64)
                    || b.kind() == null
                    || !Set.of("FINISHED_SKU", "RECIPE_MATERIAL", "FINISHED_WITH_MODIFIERS", "BUNDLE_MODIFIERS")
                            .contains(b.kind())
                    || !MaterialRules.validKey(b.unit(), 16)
                    || b.leaves() == null || b.leaves().isEmpty() || b.leaves().size() > 200
                    || "FINISHED_SKU".equals(b.kind()) && b.leaves().size() != 1) {
                throw new IllegalArgumentException("Invalid exclusive branch");
            }
            quantity(b.quantity(), false);
            boolean composite = "FINISHED_WITH_MODIFIERS".equals(b.kind());
            if ("BUNDLE_MODIFIERS".equals(b.kind()) && b.recipeRevisionNo() != null) {
                throw new IllegalArgumentException("Bundle modifiers are not an invented recipe");
            }
            if (composite && (b.recipeRevisionNo() != null
                    || b.leaves().stream().filter(l -> "FINISHED_SKU".equals(l.sourceKind())).count() != 1
                    || b.leaves().stream().noneMatch(l -> "RECIPE_MATERIAL".equals(l.sourceKind())))) {
                throw new IllegalArgumentException("Explicit finished/modifier phases required");
            }
            for (var l : b.leaves()) {
                if (!MaterialRules.validKey(l.leafRef(), 64)
                        || !leaves.add(l.leafRef())
                        || !MaterialRules.validKey(l.itemRef(), 32)
                        || !MaterialRules.validKey(l.unit(), 16)
                        || l.definitionHash() == null
                        || !l.definitionHash().matches("[0-9a-f]{64}")) {
                    throw new IllegalArgumentException("Invalid leaf");
                }
                quantity(l.quantity(), false);
                if (l.sourceSkuNo() != null && (!MaterialRules.validKey(l.sourceSkuNo(), 32)
                        || !"FINISHED_SKU".equals(sourceKind(b, l)))) {
                    throw new IllegalArgumentException("Only an explicit finished leaf may bind a source SKU");
                }
                if (composite
                        ? l.sourceKind() == null || !Set.of("FINISHED_SKU", "RECIPE_MATERIAL").contains(l.sourceKind())
                        : l.sourceKind() != null) {
                    throw new IllegalArgumentException("Invalid leaf phase");
                }
                if (composite && "FINISHED_SKU".equals(l.sourceKind())
                        && (!b.unit().equals(l.unit()) || b.quantity().compareTo(l.quantity()) != 0)) {
                    throw new IllegalArgumentException("Original finished quantity/unit required");
                }
            }
        }
        if (!planHash(plan).equals(plan.planHash())) {
            throw new IllegalArgumentException("Plan hash mismatch");
        }
        return plan;
    }

    /** 叶子的实际阶段：成品 SKU 还是配方物料 */
    public static String sourceKind(Branch branch, Leaf leaf) {
        if (!branch.leaves().contains(leaf)) {
            throw new IllegalArgumentException("Foreign leaf");
        }
        if ("BUNDLE_MODIFIERS".equals(branch.kind())) {
            return "RECIPE_MATERIAL";
        }
        return "FINISHED_WITH_MODIFIERS".equals(branch.kind()) ? leaf.sourceKind() : branch.kind();
    }

    private static List<String> canonicalLeaf(Leaf leaf) {
        var result = new ArrayList<>(List.of(leaf.leafRef(), leaf.itemRef(),
                quantity(leaf.quantity(), false).toPlainString(), leaf.unit(), leaf.definitionHash()));
        if (leaf.sourceKind() != null) {
            result.add(leaf.sourceKind());
        }
        if (leaf.sourceSkuNo() != null) {
            result.add("FOOD_SKU_BINDING_V1");
            result.add(leaf.sourceSkuNo());
        }
        return List.copyOf(result);
    }

    private static List<Object> canonical(Plan p) {
        var result = new ArrayList<Object>();
        p.branches().stream().sorted(Comparator.comparing(Branch::sourceComponentRef)).forEach(b -> result.add(
                List.of(b.sourceComponentRef(), b.fulfillmentRef(), b.storeNo(), b.kind(),
                        quantity(b.quantity(), false).toPlainString(), b.unit(),
                        b.leaves().stream().sorted(Comparator.comparing(Leaf::leafRef))
                                .map(ExactFacts::canonicalLeaf).toList(),
                        b.recipeRevisionNo() == null ? "" : b.recipeRevisionNo())));
        return result;
    }

    // ---------------------------------------------------------------- 生产扣料

    /** 同 {@code InventoryProductionFacts.normalize}；不合法抛 {@link IllegalArgumentException} */
    public static Command normalize(Command c) {
        if (c == null
                || !MaterialRules.validKey(c.entityNo(), 32)
                || !MaterialRules.validKey(c.storeNo(), 32)
                || !MaterialRules.validKey(c.eventNo(), 32)
                || c.purpose() == null
                || !List.of("PRODUCTION", "REMAKE", "MATERIAL_WASTE", "MATERIAL_SUPPLEMENT").contains(c.purpose())
                || c.occurredAt() == null
                || c.lines() == null || c.lines().isEmpty() || c.lines().size() > 200) {
            throw new IllegalArgumentException();
        }
        var ids = new HashSet<String>();
        for (Line l : c.lines()) {
            if (l == null
                    || !MaterialRules.validKey(l.itemRef(), 32)
                    || !ids.add(l.itemRef())
                    || !MaterialRules.validKey(l.unit(), 16)
                    || l.quantity() == null
                    || l.quantity().signum() <= 0
                    || (c.planProof() == null && (l.quantity().precision() > 18 || l.quantity().scale() > 6))
                    || l.definitionHash() == null
                    || !l.definitionHash().matches("[0-9a-f]{64}")) {
                throw new IllegalArgumentException("Invalid original production line");
            }
            if (c.planProof() != null) {
                quantity(l.quantity(), false);
            }
        }
        return new Command(c.entityNo(), c.storeNo(), c.eventNo(), c.purpose(), c.occurredAt(),
                c.lines().stream()
                        .map(l -> new Line(l.itemRef(), l.quantity().stripTrailingZeros(), l.unit(), l.definitionHash()))
                        .sorted(Comparator.comparing(Line::itemRef)).toList(),
                c.planProof());
    }

    public static String productionHash(Command c) {
        return hash(List.of("FOOD_PRODUCTION_V1", normalize(c)));
    }

    // ---------------------------------------------------------------- 配方版本（§2.34）

    /**
     * 配方版本摘要：只看定义内容（SKU、变体、产出、行、选配增减），不含配方号 / 门店 / 版本号 / 生效时间 / 来源身份摘要，
     * 所以同内容同摘要。行按行号、调整按「选项 + 目标行」排序，数量去尾零 —— 顺序和小数位写法不影响摘要。
     */
    public static String recipeHash(String skuNo, String recipeCode, BigDecimal yieldQty, String yieldUnit,
                                    List<HostRecipeService.Line> lines, List<HostRecipeService.Adjustment> adjustments) {
        return hash(List.of("INVENTORY_RECIPE_V1", skuNo, recipeCode, plain(yieldQty), yieldUnit,
                lines.stream().sorted(Comparator.comparing(HostRecipeService.Line::lineNo))
                        .map(l -> List.of(l.lineNo(), l.itemRef(), plain(l.qty()), l.unit(), plain(l.lossRate()),
                                l.materialDefinitionHash()))
                        .toList(),
                adjustments.stream()
                        .sorted(Comparator.comparing(HostRecipeService.Adjustment::optionItemNo)
                                .thenComparing(HostRecipeService.Adjustment::targetLineNo))
                        .map(a -> List.of(a.optionItemNo(), a.targetLineNo(), a.action(),
                                a.qty() == null ? "" : plain(a.qty()), a.unit()))
                        .toList()));
    }

    private static String plain(BigDecimal value) {
        return value.signum() == 0 ? "0" : value.stripTrailingZeros().toPlainString();
    }

    /** 现有单据按整数记数：单行与合计都不许静默溢出 */
    public static int integerTotal(Command c) {
        int total = 0;
        for (Line l : normalize(c).lines()) {
            total = Math.addExact(total, l.quantity().intValueExact());
        }
        return total;
    }
}
