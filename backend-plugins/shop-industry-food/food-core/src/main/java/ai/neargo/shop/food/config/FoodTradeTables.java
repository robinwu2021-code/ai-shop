package ai.neargo.shop.food.config;

import java.util.HashSet;
import java.util.Set;

/** 交易句柄负责的餐饮表：结账、退菜、分开付（TDD-餐饮点餐表换行业库 §2）；建表稿 {@code deploy/ume/food-tables/03}。 */
public final class FoodTradeTables {
    private FoodTradeTables() {}

    public static final Set<String> NAMES = Set.of(
            "fnb_settlement",
            "fnb_settlement_item",
            "fnb_charge_intent",
            "fnb_return",
            "fnb_return_item",
            "fnb_return_amendment",
            "fnb_return_action",
            "fnb_business_share_plan");

    /** 再加上随商品放交易库的套餐、加料与渠道餐牌绑定。 */
    static Set<String> all() {
        var all = new HashSet<>(NAMES);
        all.addAll(FoodIndustryTables.OPTIONAL);
        return all;
    }
}
