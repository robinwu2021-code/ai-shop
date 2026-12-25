package ai.neargo.shop.food.policy;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.food.dto.DiningPriceFacts;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;

class OrderLineUnitPriceTest {
    @Test
    void addsModifiersAndBundleSurchargesOfThisLineOnly() {
        var units = List.of(unit("L1", "MAIN", "2", 12000), unit("L1", "ADDON", "4", 1500),
                unit("L1", "BUNDLE_INCLUDED", "2", 0), unit("L1", "BUNDLE_DIFFERENCE", "2", 500),
                unit("L2", "MAIN", "1", 99999));
        assertThat(OrderLineUnitPrice.of(units, "L1", new BigDecimal("2"))).isEqualTo(15500);
    }

    /** 称重的菜按重量算出来的金额会取整，单价不能从金额倒推 */
    @Test
    void weighedDishKeepsItsExactUnitPrice() {
        assertThat(OrderLineUnitPrice.of(List.of(unit("L1", "MAIN", "0.333", 58000)), "L1", new BigDecimal("0.333")))
                .isEqualTo(58000);
    }

    @Test
    void absentWhenItCannotBeExpressedPerUnit() {
        var units = List.of(unit("L1", "MAIN", "0.3", 58000), unit("L1", "ADDON", "1", 1000));
        assertThat(OrderLineUnitPrice.of(units, "L1", new BigDecimal("0.3"))).isNull();
    }

    private static DiningPriceFacts.Unit unit(String line, String kind, String qty, long price) {
        return new DiningPriceFacts.Unit(line, "c", kind, "G", "S", "r", new BigDecimal(qty), price, 0L);
    }
}
