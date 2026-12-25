package ai.neargo.shop.scenario;

import org.springframework.test.context.TestPropertySource;

/** 首店上线时的样子：库存不归库存服务管，菜不记库存、一件库存都没有，从注册走到收清（首店-库存归谁管 §4 第 1 条） */
@TestPropertySource(properties = "shop.inventory.stock-authority=PLATFORM")
class FoodNewStorePlatformStockNativeIT extends FoodNewStoreNativeIT {
    @Override int openingStock() { return 0; }

    @Override void stockTheDish() throws Exception { leaveUncounted(); }
}
