package ai.neargo.shop.food.port;

import ai.neargo.shop.food.dto.CartAccess;
import ai.neargo.shop.food.dto.OrderLineInput;

/**
 * 离线点单回放用的两步，只在本进程里用，不接 HTTP。各自一个购物车事务，外面不能再有事务；
 * 不走平台回执，同一个 {@code key} 重做不会多一辆车、多一份菜。
 */
public interface OfflineCartReplayPort {
    /** 这个设备会话开着的那辆车，没有就建；回车号。 */
    String offlineCart(String store, CartAccess access, String fulfillment, String key);

    /**
     * 放一道菜，回车的版本。同一个 {@code key} 放过就什么都不改，顾客后来改过的份数不会被盖掉。
     * 不核对车版本：只动自己这一行，顾客同时在改别的菜不算冲突。
     */
    long offlineLine(String cart, OrderLineInput line, CartAccess access, String key);
}
