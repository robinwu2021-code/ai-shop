package ai.neargo.shop.trade.order;

import ai.neargo.shop.common.Fulfillments;
import ai.neargo.shop.trade.order.StoreOrderValues.Caller;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * 门店订单的行业策略表（订单改造 V2；TDD-美业结账改走零售门店订单）：哪些行业能经 {@code IndustryStoreOrderPort} 建门店销售单，
 * 各自允许的履约方式、行价怎么定、付清是否即交付。建单校验（{@code StoreOrderServiceImpl}）、付清落状态与退完还库存
 * （{@code StoreOrderSettlementServiceImpl}）都只读这一张表，加行业只改这里。行业先付单能不能当面收款也看它在不在表里
 * （{@code StoreOrderGate}）：不看当时装没装那个行业的插件，插件停用后在途到账的钱还要能挂上单。
 *
 * @param fulfillments        允许的履约方式
 * @param pricing             行价来源
 * @param deliveredAtCheckout 付清即交付（订单直接落 {@code COMPLETED}）
 */
public record StoreOrderIndustryPolicy(Set<String> fulfillments, Pricing pricing, boolean deliveredAtCheckout) {

    /** 行价来源 */
    public enum Pricing {
        /** 行业自己报价（餐饮：核心报价、退菜后）；查不到的货号按行业给的品名照收，不按商品现价比 */
        INDUSTRY_QUOTE,
        /** 按门店现价（与 {@code ServiceProductFactsPort} 同源的预约报价 {@code bookingSnapshot}）；查不到货号或价不符即拒 */
        STORE_PRICE
    }

    private static final Map<String, StoreOrderIndustryPolicy> BY_CALLER = Map.of(
            Caller.FOOD, new StoreOrderIndustryPolicy(Set.of(Fulfillments.DINE_IN), Pricing.INDUSTRY_QUOTE, true),
            Caller.BEAUTY, new StoreOrderIndustryPolicy(Set.of(Fulfillments.STORE_VERIFY), Pricing.STORE_PRICE, true));

    /** 表里的行业，顺序固定（拼进 SQL 条件用） */
    public static java.util.List<String> callers() {
        return BY_CALLER.keySet().stream().sorted().toList();
    }

    /** 行业的策略；零售（及表外的 caller）为空 */
    public static Optional<StoreOrderIndustryPolicy> of(String caller) {
        return Optional.ofNullable(caller == null ? null : BY_CALLER.get(caller));
    }

    /** 行业单：菜、服务的库存归行业自己的生命周期，核心建单不锁、退完不还 */
    public static boolean industry(String caller) {
        return of(caller).isPresent();
    }

    /** 付清即交付：没有履约方式（零售柜台当面交货），或表里该行业该履约方式标了即交付（订单状态机 §10 第 2 条） */
    public static boolean deliveredAtCheckout(String caller, String fulfillment) {
        return fulfillment == null || of(caller).filter(p -> p.fulfillments().contains(fulfillment))
                .map(StoreOrderIndustryPolicy::deliveredAtCheckout).orElse(false);
    }

    public boolean storePrice() {
        return pricing == Pricing.STORE_PRICE;
    }
}
