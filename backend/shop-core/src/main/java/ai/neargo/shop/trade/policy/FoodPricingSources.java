package ai.neargo.shop.trade.policy;

import java.util.Set;

/**
 * 餐饮试算认的来源类型（餐饮点餐 M9 步骤 1）：购物车 {@code CART}、预点单 {@code CHECK}。
 *
 * <p>只管试算与人工调整；先付建单、改单、履约仍只认购物车。来源的价格事实由行业的
 * {@code PricingSourceFactsPort} 给，核心不解释来源内容。
 */
public final class FoodPricingSources {
    public static final String CART = "CART";
    public static final String CHECK = "CHECK";
    public static final Set<String> PRICING = Set.of(CART, CHECK);

    private FoodPricingSources() { }
}
