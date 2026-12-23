package ai.neargo.shop.food.port;

/** 先付桌车的收尾：清台、放台、先付用餐到时后，把这张桌没下单的车关掉，下一桌客人看不到上一桌的菜。 */
public interface PrepayTableCarts {
    /**
     * 关掉这张桌的先付桌车，返回关了几辆（0 或 1），重复调用无害。正在送厨的不动（送厨自己会收尾）；
     * 已下单还没付的也关，客人仍能从订单付款。只写购物车表，不要放在别的模块的事务里调。
     */
    int closeOpen(String entityNo, String storeNo, String tableNo, String operator);
}
