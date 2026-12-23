package ai.neargo.shop.food.service;

import ai.neargo.shop.food.dto.PickupCallVO;

/** 外带叫号（TDD-餐饮外带叫号与播报改用收件箱 §2.4）：全部做好自动叫一次，店员可以再叫。 */
public interface FoodPickupCallService {
    /**
     * 店员叫一次。现在不能叫的不算错，回 {@code called=false} 和原因；同一个请求键重复只叫一次。
     */
    PickupCallVO call(String entityNo, String storeNo, String batchNo, String key);

    /** 这一单不用取了：还没播的叫号都不播 */
    void withdraw(String entityNo, String storeNo, String batchNo);
}
