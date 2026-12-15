package ai.neargo.shop.trade.order.service.create;

/**
 * 美业结帐（柜台、顾客自助）的币别（订单改造 V4）：原来各处写死 CNY，改为按门店；这里只认三位大写币别码，
 * 是哪一种由报价时的门店定（{@code OrderServiceImpl#checkoutCurrency}），各处再按「与订单、同意书同一币别」核对。
 */
public final class CheckoutCurrencies {

    private CheckoutCurrencies() {}

    public static boolean valid(String currency) {
        return currency != null && currency.matches("[A-Z]{3}");
    }
}
