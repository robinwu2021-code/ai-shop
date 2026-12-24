package ai.neargo.shop.food.service.support;

import java.math.BigDecimal;
import java.util.Set;

/**
 * 赠菜、合并、按份拆的规则（TDD-餐饮赠菜合并与按份拆 §1，<b>待用户确认</b>）。会按意见改的都放在这里，改一处就生效。
 */
public final class CheckOperationRules {
    /** 直接赠送、撤销要的权限；没有的要店长当场授权，同结帐折扣 */
    public static final String GIFT_PERM = ManualDiscounts.PERM;
    /** 赠菜原因最多几个字 */
    public static final int GIFT_REASON = 64;
    /** 按重量卖的单位：不能拆份，要赠就整道赠 */
    private static final Set<String> WEIGHED = Set.of("G", "KG", "MG", "LB", "OZ", "JIN", "LIANG", "ML", "L");

    private CheckOperationRules() { }

    /** 这道菜能不能拿出 {@code wanted} 份：按件卖、整数份；整道一起拿不受限 */
    public static boolean divisible(String unit, BigDecimal kept, BigDecimal wanted) {
        if (wanted.compareTo(kept) == 0) return true;
        return whole(kept) && whole(wanted) && (unit == null || !WEIGHED.contains(unit.toUpperCase()));
    }

    private static boolean whole(BigDecimal value) {
        return value.stripTrailingZeros().scale() <= 0;
    }
}
