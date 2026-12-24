package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** 餐牌价与商品价不同时，先付单按餐牌价收：报价、零售订单、收款一致。 */
class FoodMenuPricePrepayNativeIT extends FoodPayFlowNativeSupport {
    @Override String payPolicy() { return "PREPAY"; }

    @Override Long menuPriceMinor() { return 4000L; }

    @Test
    void prepayOrderIsChargedAtTheMenuPrice() throws Exception {
        var order = customerPlace();
        assertThat(sql.queryForObject("SELECT price FROM prd_sku WHERE sku_no=? AND market='TW'", Long.class,
                menu.skuNo())).as("商品价没被餐牌改动").isEqualTo(dishPriceMinor());
        assertThat(sql.queryForObject("SELECT pay_amount FROM ord_store_order WHERE store_order_no=?", Long.class,
                order.placed().path("subOrderNo").asString())).isEqualTo(8000);
        assertThat(order.placed().path("amountMinor").asLong()).isEqualTo(8000);
    }
}
