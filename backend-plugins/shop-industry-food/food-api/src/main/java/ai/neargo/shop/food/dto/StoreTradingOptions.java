package ai.neargo.shop.food.dto;

/**
 * 门店设定里和交易走法有关的开关，同样存在能力清单（{@code capabilities}）里：写了才算开。
 *
 * <p>这里的开关是给逐模块切换用的，商家端的门店设定接口不收（见 {@link StoreSeatingOptions#ALL}），
 * 等读订单的地方全部改完（M8）再开放。
 */
public final class StoreTradingOptions {
    /**
     * 先吃后付的堂食送厨不建零售订单：批次直接受理，到结帐才建单。
     * 不写就是原来的行为（送厨时建一张待付的零售订单）。
     */
    public static final String POSTPAY_DEFER_RETAIL_ORDER = "POSTPAY_DEFER_RETAIL_ORDER";

    /**
     * 先付堂食的入口（TDD-餐饮先付堂食 §2.7）：开了才让先付桌车往零售建单。零售放开「先付 + 堂食」之前不开；
     * 不写时先付堂食在写批次之前就被拒（原来是写了批次、占了限量才在零售被拒）。
     */
    public static final String PREPAY_DINE_IN = "PREPAY_DINE_IN";

    private StoreTradingOptions() {
    }
}
