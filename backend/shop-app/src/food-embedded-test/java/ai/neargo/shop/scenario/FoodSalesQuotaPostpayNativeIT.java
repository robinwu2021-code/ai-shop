package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.spi.food.FoodOutboxRouting;

import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

/** 限量的菜，先吃后付；含限量菜的套餐也在这里 */
@TestPropertySource(properties = "shop.food.bundle-publication-enabled=true")
class FoodSalesQuotaPostpayNativeIT extends FoodSalesQuotaNativeSupport {
    @Override String payPolicy() { return "POSTPAY"; }

    @Override
    Table table() throws Exception {
        var seated = seat();
        return new Table(Map.of("checkNo", seated.check()), Map.of("buyerNo", seated.buyer().userNo()));
    }

    @Override
    String customerOrders() throws Exception {
        var seated = seat();
        return customerPlace(json.valueToTree(Map.of("checkNo", seated.check(), "sessionNo", seated.sessionNo(),
                "accessToken", seated.access())), seated.buyer()).placed().path("batchNo").asString();
    }

    /** 套餐两套，里面的菜正好够 */
    @Test
    void setMenuWithALimitedDishSellsOut() throws Exception {
        var dish = new FoodComplexDishNativeScenario(host).bundleWithCombo();
        var table = table();
        var opened = new HashMap<String, Object>(Map.of("storeNo", STORE, "orderSource", "POS",
                "fulfillment", "DINE_IN"));
        opened.putAll(table.cart());
        var cart = host.post("/biz/x/food/cart/create", opened, staff, host.key()).path("cart");
        var line = new HashMap<>(dish.line());
        line.put("qty", 2);
        String cartNo = cart.path("cartNo").asString();
        host.post("/biz/x/food/cart/replace-line", Map.of("cartNo", cartNo, "sourceLineRef", "COMPLEX",
                "version", cart.path("version").asLong(), "line", line), staff, host.key());
        host.pricingConfiguration();
        host.awaitCapabilityWindow();
        limit(dish.tasks().keySet().iterator().next(), 2);
        String batch = submit(cartNo, table.place()).path("batchNo").asString();
        placed(batch);
        assertThat(left()).isZero();
        var ordered = host.post("/biz/x/food/check/line/list", table.cart(), staff, host.key()).path("lines").get(0);
        assertThat(ordered.path("unitPriceMinor").asLong()).as("主菜 1000、套餐加价 400、加料 200").isEqualTo(1600);
        host.deliver(event(batch, "DINING_ORDER_ACCEPTED"), FoodOutboxRouting.KITCHEN_ACCEPTED_HANDLER);
        ordered = host.post("/biz/x/food/check/line/list", table.cart(), staff, host.key()).path("lines").get(0);
        var named = ordered.path("tasks").valueStream().filter(task -> task.has("componentTitle")).toList();
        assertThat(named).as("看板读桌台明细：套餐两样各写自己的菜名").hasSize(2).allSatisfy(task -> {
            assertThat(task.path("bundleItems")).hasSize(2);
            assertThat(task.path("bundleQty").asInt()).isEqualTo(2);
            assertThat(task.path("componentQty").asInt()).isEqualTo(2);
        });
    }
}
