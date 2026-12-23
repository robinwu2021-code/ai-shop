package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import java.util.Map;

/** 台币菜价带角分的先付单。 */
class FoodPrepayCentPriceNativeIT extends FoodPayFlowNativeSupport {
    @Override String payPolicy() { return "PREPAY"; }

    @Override long dishPriceMinor() { return 4980; }

    /** 现状：菜价有零头（49.80）时两道分开全退，合计只退整元，剩下的几角让单停在待履约，转不到已退款 */
    @Test
    void everyDishReturnedButTheCentsLeftKeepsTheOrderOpen() throws Exception {
        var placed = staffPlace(Map.of(), Map.of("buyerNo", buyer().userNo(),
                "tableNo", host.table(staff).path("tableNo").asString()));
        String batch = placed.path("batchNo").asString();
        String storeOrder = placed.path("subOrderNo").asString();
        collect(storeOrder, placed.path("amountMinor").asLong());
        acceptPaid(batch, storeOrder);
        long refunded = 0;
        for (String dish : foodLines(batch))
            refunded += stopAndReturn(batch, dish).path("refund").path("amountMinor").asLong();
        assertThat(refunded).as("9960 只退得掉整元").isEqualTo(9900);
        assertThat(storeOrderStatus(storeOrder)).isEqualTo("WAIT_FULFILL");
    }
}
