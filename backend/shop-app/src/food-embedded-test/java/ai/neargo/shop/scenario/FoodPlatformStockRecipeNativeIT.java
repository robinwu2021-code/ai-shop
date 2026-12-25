package ai.neargo.shop.scenario;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

/**
 * 菜本身不记库存、但建了配方：要扣原料，一样不收（首店-库存归谁管 §4 第 2 条）。
 * 单独写一个属性，是要自己的宿主：与先付类配置相同时会共用，拿到的是那边没有配方的餐牌。
 */
@TestPropertySource(properties = "native.menu=recipe")
class FoodPlatformStockRecipeNativeIT extends FoodPlatformStockNativeSupport {
    @Override String payPolicy() { return "PREPAY"; }
    @Override String stockKind() { return "RECIPE_MATERIAL"; }

    @Test
    void anUncountedDishWithARecipeIsRefusedByName() throws Exception {
        withUntrackedDishAndNoStock(() -> refusedWithItsName(Map.of(), Map.of("buyerNo", buyer().userNo(),
                "tableNo", host.table(staff).path("tableNo").asString())));
    }
}
