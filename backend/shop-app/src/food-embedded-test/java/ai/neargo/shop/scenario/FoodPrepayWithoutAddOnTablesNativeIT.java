package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

/** 没有套餐、加料、渠道餐牌绑定这几张表时，先付主流程照常：建菜单、发布、报价、下单、收款、进厨房。 */
class FoodPrepayWithoutAddOnTablesNativeIT extends FoodPayFlowNativeSupport {
    @Override String payPolicy() { return "PREPAY"; }

    @Override
    @BeforeEach
    void openStore() throws Exception {
        for (String table : List.of("fnb_bundle_choice", "fnb_bundle_group", "fnb_bundle", "fnb_modifier_component",
                "fnb_modifier", "fnb_menu_channel_binding")) {
            sql.execute("DROP TABLE IF EXISTS " + table);
        }
        super.openStore();
    }

    @Test
    void customerOrdersPaysAndTheKitchenCooks() throws Exception {
        var order = customerPlace();
        String batch = order.placed().path("batchNo").asString();
        pay(settle(order), order.buyer());
        String root = order.placed().path("orderNo").asString();
        assertThat(nearPay.markPaid(root)).isNotNull();
        assertThat(host.ok("GET", "/mp/order/" + root + "/pay-result", null, order.buyer().token())
                .path("status").asString()).isEqualTo("PAID");
        acceptPaid(batch, order.placed().path("subOrderNo").asString());
        cookFirstLine(batch, 0);
    }
}
