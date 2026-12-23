package ai.neargo.shop.spi.product;

/**
 * 商品种类的取值：{@code prd_goods.type}，下单时抄到 {@code ord_item.category_type}。
 *
 * <p>放在 spi：交易域按种类决定卖不卖、付清后怎么交付，但不能引用商品域的类。
 * 加一种要同时在交易域的 {@code SellableKinds} 里登记能从哪里卖，测试会挡。
 */
public final class GoodsTypes {

    public static final String NORMAL = "NORMAL";
    public static final String FRESH = "FRESH";
    public static final String SERVICE = "SERVICE";
    public static final String VIRTUAL = "VIRTUAL";
    public static final String CARD = "CARD";

    private GoodsTypes() {
    }

    /** 实物：有库存、当面或寄送交付 */
    public static boolean physical(String type) {
        return NORMAL.equals(type) || FRESH.equals(type);
    }
}
