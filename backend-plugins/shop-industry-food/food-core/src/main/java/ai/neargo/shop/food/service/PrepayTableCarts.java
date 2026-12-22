package ai.neargo.shop.food.service;

/** 先付桌的共用车。购物车模块实现；桌台模块在客人离开、店员清台后调用。 */
public interface PrepayTableCarts {
    /** 关掉这张桌还开着的先付车；没有就什么都不做，可重复调用。 */
    void closeOpen(String entityNo, String storeNo, String tableNo, String operator);
}
