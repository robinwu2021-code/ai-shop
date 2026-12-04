package ai.neargo.shop.trade.stock;
import ai.neargo.shop.common.BizException;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;
class IndustryStockOwnerPolicyTest {
    @Test void newRestaurantSelectionDoesNotSwitchHistoricalOrOtherIndustryOwners(){
        // TDD-餐饮自带库存账退役：餐饮也一律走独立库存服务
        assertThat(IndustryStockOwnerPolicy.newOwner("FOOD")).isEqualTo("LEGACY_INVENTORY");
        assertThat(IndustryStockOwnerPolicy.newOwner("RETAIL")).isEqualTo("LEGACY_INVENTORY");
        assertThat(IndustryStockOwnerPolicy.newOwner("BEAUTY")).isEqualTo("LEGACY_INVENTORY");
        assertThat(IndustryStockOwnerPolicy.frozenOwner(null,"INDUSTRY_INVENTORY_V2")).isEqualTo("LEGACY_INVENTORY");}
    @Test void retiredFoodLocalOwnerIsRejectedNotSilentlyRerouted(){
        assertThatThrownBy(()->IndustryStockOwnerPolicy.frozenOwner("FOOD_LOCAL","INDUSTRY_INVENTORY_V2")).isInstanceOf(BizException.class);}
    @Test void unknownOrInconsistentOwnersFailClosed(){
        assertThatThrownBy(()->IndustryStockOwnerPolicy.frozenOwner(null,"UNKNOWN")).isInstanceOf(BizException.class);
        assertThatThrownBy(()->IndustryStockOwnerPolicy.frozenOwner("ARBITRARY","INDUSTRY_INVENTORY_V2")).isInstanceOf(BizException.class);
        assertThatThrownBy(()->IndustryStockOwnerPolicy.same("FOOD_LOCAL","LEGACY_INVENTORY","INDUSTRY_INVENTORY_V2")).isInstanceOf(BizException.class);}
}
