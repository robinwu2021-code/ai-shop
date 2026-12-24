package ai.neargo.shop.product.policy;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 规格维度与规格值的取值与规则（商家自建规格，重构方案 S1）。
 * 状态是 {@code prd_spec_dim.status}（启用 / 归档）与 {@code prd_spec_value.status}（启用 / 归档 / 已合并）。
 */
public final class SpecDimRules {

    public static final String PLATFORM = "PLATFORM";
    public static final String MERCHANT = "MERCHANT";
    /** 规格库的归属范围。同一张表里还有餐饮的选项组、加料、套餐（{@code MCH_*}），规格库按编号取行时当它们不存在 */
    public static final List<String> LIBRARY_SCOPES = List.of(PLATFORM, MERCHANT);
    public static final String ENUM = "ENUM";
    public static final String QUANT = "QUANT";
    public static final String SALE = "SALE";
    public static final String PROP = "PROP";
    public static final String ACTIVE = "ACTIVE";
    public static final String ARCHIVED = "ARCHIVED";
    /** 文本型维度（不枚举取值） */
    public static final String TEXT = "TEXT";
    /** 规格值已并入另一个值（同义合并后留下的旧值） */
    public static final String MERGED = "MERGED";

    /** 一家商家最多启用的自建维度数、一个维度下最多的自有值数 */
    public static final int MERCHANT_DIM_LIMIT = 10;
    public static final int MERCHANT_VALUE_LIMIT = 20;

    /** 万能词不能当维度名：它们说不出这根轴在区分什么 */
    public static final Set<String> BANNED_DIM_NAMES = Set.of("规格", "型号", "类型", "属性", "参数");

    private static final Pattern QUANTITY = Pattern.compile("([0-9]+(?:\\.[0-9]+)?)\\s*([a-zA-Z一-龥]*)");

    /** 倍率表按基准单位分族：进错族的单位一律不认（重量维度不把「750ml」认成 750 克） */
    private static final Map<String, Map<String, Integer>> FAMILY = Map.of(
            "g", Map.of("g", 1, "克", 1, "kg", 1000, "千克", 1000, "公斤", 1000, "斤", 500, "两", 50, "", 1),
            "ml", Map.of("ml", 1, "毫升", 1, "l", 1000, "升", 1000, "", 1),
            "cm", Map.of("cm", 1, "厘米", 1, "mm", 1, "m", 100, "米", 100, "", 1),
            "m", Map.of("m", 1, "米", 1, "cm", 1, "", 1),
            "分钟", Map.of("分钟", 1, "min", 1, "小时", 60, "h", 60, "", 1));

    private SpecDimRules() {
    }

    /** 从文案里抽出按基准单位归一的数量：「750g」→ 750、「1.5kg」→ 1500；认不出返回 null，由调用方决定怎么报 */
    public static BigDecimal parseQuantity(String label, String baseUnit) {
        if (label == null || baseUnit == null) {
            return null;
        }
        Matcher m = QUANTITY.matcher(label);
        if (!m.find()) {
            return null;
        }
        BigDecimal n = new BigDecimal(m.group(1));
        String unit = m.group(2) == null ? "" : m.group(2).toLowerCase();
        Map<String, Integer> mul = FAMILY.get(baseUnit);
        if (mul == null) {
            return n; // 件 / 人 / 支这类计数单位：数字本身就是值
        }
        Integer k = mul.get(unit);
        if (k == null) {
            return null;
        }
        if ("cm".equals(baseUnit) && "mm".equals(unit)) {
            return n.divide(BigDecimal.TEN); // 厘米族里 mm 要除以 10，放进倍率表就得引入小数倍率
        }
        return n.multiply(BigDecimal.valueOf(k));
    }
}
