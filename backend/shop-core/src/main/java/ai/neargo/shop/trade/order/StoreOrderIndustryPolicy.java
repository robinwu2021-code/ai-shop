package ai.neargo.shop.trade.order;

import ai.neargo.shop.common.Fulfillments;
import ai.neargo.shop.spi.product.GoodsTypes;
import ai.neargo.shop.trade.entity.OrdItem;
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
 * @param fulfillments        允许的履约方式。餐饮自取是后付外带的收款单：只收钱，取餐、库存仍看原来那张点菜单
 * @param pricing             行价来源
 * @param deliveredAtCheckout 付清即交付（订单直接落 {@code COMPLETED}）
 * @param retailGoods         单里的实物是本店的零售商品，库存由核心锁、扣、还；否则整张单的库存都归行业
 * @param prepayInvoicedAsSale 先付单的开票资料与自动开票时机照门店订单（结帐单）；否则照旧看报价的课税别与主体的自动开立开关
 * @param prepayRefundable    先付单不论什么履约方式都能走门店统一退款；否则只有到店服务的能，其余走行业售后
 * @param announcedBeforeBill 门店销售单只是收钱：东西在付款前就下过单、提醒过，付清不再当新单提醒
 */
public record StoreOrderIndustryPolicy(Set<String> fulfillments, Pricing pricing, boolean deliveredAtCheckout,
        boolean retailGoods, boolean prepayInvoicedAsSale, boolean prepayRefundable,
        boolean announcedBeforeBill) {

    /** 行价来源 */
    public enum Pricing {
        /** 行业自己报价（餐饮：核心报价、退菜后）；查不到的货号按行业给的品名照收，不按商品现价比 */
        INDUSTRY_QUOTE,
        /** 按门店现价（与 {@code ServiceProductFactsPort} 同源的预约报价 {@code bookingSnapshot}）；查不到货号或价不符即拒 */
        STORE_PRICE
    }

    private static final Map<String, StoreOrderIndustryPolicy> BY_CALLER = Map.of(
            Caller.FOOD, new StoreOrderIndustryPolicy(Set.of(Fulfillments.DINE_IN, Fulfillments.STORE_PICKUP),
                    Pricing.INDUSTRY_QUOTE, true, false, true, true, true),
            Caller.BEAUTY, new StoreOrderIndustryPolicy(Set.of(Fulfillments.STORE_VERIFY), Pricing.STORE_PRICE, true, true,
                    false, false, false));

    /** 表里的行业，顺序固定（拼进 SQL 条件用） */
    public static java.util.List<String> callers() {
        return BY_CALLER.keySet().stream().sorted().toList();
    }

    /** 先付单一律能走门店统一退款的行业，顺序固定（拼进 SQL 条件用） */
    public static java.util.List<String> prepayRefundableCallers() {
        return callers().stream().filter(caller -> BY_CALLER.get(caller).prepayRefundable()).toList();
    }

    /** 行业的策略；零售（及表外的 caller）为空 */
    public static Optional<StoreOrderIndustryPolicy> of(String caller) {
        return Optional.ofNullable(caller == null ? null : BY_CALLER.get(caller));
    }

    /** 行业单：菜、服务的库存归行业自己的生命周期；随单卖的零售商品除外，见 {@link #coreStock(String, OrdItem)} */
    public static boolean industry(String caller) {
        return of(caller).isPresent();
    }

    /** 这种来源的单里可能有核心管库存的行：零售单，或随单卖零售商品的行业单 */
    public static boolean coreStock(String caller) {
        return of(caller).map(StoreOrderIndustryPolicy::retailGoods).orElse(true);
    }

    /**
     * 这一行的库存归核心：建单锁、付清扣、取消与退款归还都按它。只有实物行占库存；零售单里没记种类的旧商品按实物处理，
     * 与 {@code SellableKinds} 同一口径
     */
    public static boolean coreStock(String caller, OrdItem line) {
        String type = line.getCategoryType();
        return OrdItem.LINE_SKU.equals(line.getLineKind()) && (GoodsTypes.physical(type)
                ? coreStock(caller) : !industry(caller) && (type == null || type.isEmpty()));
    }

    /** 停售、限量不够时拦不拦这一行：零售单还没给出去，货号行都拦；行业单里的服务可能已经做完，只拦归核心管库存的实物 */
    public static boolean saleRestricted(String caller, OrdItem line) {
        return industry(caller) ? coreStock(caller, line) : OrdItem.LINE_SKU.equals(line.getLineKind());
    }

    /** 费用行（餐饮的服务费）：行业单里没有货号的行，见 {@code IndustryStoreOrderPort.Line}。不打折。零售柜台手输的行是商品，不算 */
    public static boolean fee(String caller, String lineKind) {
        return OrdItem.LINE_CUSTOM.equals(lineKind) && industry(caller);
    }

    /** 付清即交付：没有履约方式（零售柜台当面交货），或表里该行业该履约方式标了即交付（订单状态机 §10 第 2 条） */
    public static boolean deliveredAtCheckout(String caller, String fulfillment) {
        return fulfillment == null || of(caller).filter(p -> p.fulfillments().contains(fulfillment))
                .map(StoreOrderIndustryPolicy::deliveredAtCheckout).orElse(false);
    }

    /** 这种来源的先付单开票照门店订单 */
    public static boolean prepayInvoicedAsSale(String caller) {
        return of(caller).map(StoreOrderIndustryPolicy::prepayInvoicedAsSale).orElse(false);
    }

    /** 这种来源的门店销售单付清不算来了新单 */
    public static boolean announcedBeforeBill(String caller) {
        return of(caller).map(StoreOrderIndustryPolicy::announcedBeforeBill).orElse(false);
    }

    public boolean storePrice() {
        return pricing == Pricing.STORE_PRICE;
    }
}
