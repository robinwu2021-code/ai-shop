package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.common.ErrorCode;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.springframework.test.context.TestPropertySource;

/** 库存不归库存服务管时（.81 现在这样）：不记库存的菜照样卖，要扣库存的说得出菜名、什么都不留 */
@TestPropertySource(properties = "shop.inventory.stock-authority=PLATFORM")
abstract class FoodPlatformStockNativeSupport extends FoodPayFlowNativeSupport {
    @Override String stockKind() { return "FINISHED_SKU"; }

    /** 建单、占用、限量各有多少；被拒前后应当一样 */
    private List<Object> traces() throws Exception {
        return List.of(
                sql.queryForObject("SELECT COUNT(*) FROM ord_create_intent", Long.class),
                sql.queryForObject("SELECT COUNT(*) FROM ord_industry_order_source", Long.class),
                sql.queryForObject("SELECT COUNT(*) FROM ord_store_order", Long.class),
                sql.queryForObject("SELECT COALESCE(SUM(locked_qty),0) FROM prd_store_sku", Long.class),
                limits(),
                FoodInventoryService.get().sql().queryForObject("SELECT CONCAT(COALESCE(SUM(on_hand),0),'/',"
                        + "COALESCE(SUM(reserved),0),'/',(SELECT COUNT(*) FROM inv_demand_plan))"
                        + " FROM inv_stock_balance",
                        String.class));
    }

    /** 这道菜的限量：占着几份、卖掉几份 */
    private List<String> limits() throws Exception {
        var rows = new ArrayList<String>();
        for (var row : host.ok("GET", "/biz/x/food/stores/" + STORE + "/sales-restrictions?page=1&size=20&status=ACTIVE"
                + "&skuNo=" + menu.skuNo(), null, staff).path("records"))
            rows.add(row.path("reservedQty").asString() + "/" + row.path("consumedQty").asString());
        return rows;
    }

    /** 这道菜设了限量，才看得出被拒有没有占着一份 */
    private void limited() throws Exception {
        if (limits().isEmpty())
            host.post("/biz/x/food/stores/" + STORE + "/sales-restrictions", Map.of("skuNo", menu.skuNo(), "mode",
                    "QUOTA", "quota", 500, "reason", "native limit"), staff, host.key());
    }

    /** Pocket 点菜页认不认得这道菜不能点；判断条件照它的写。 */
    boolean shownAsUnsellable(String fulfillment) throws Exception {
        var view = host.ok("GET", "/biz/x/food/stores/" + STORE + "/catalog?orderSource=POS&fulfillment=" + fulfillment,
                null, staff);
        for (var item : view.path("items"))
            for (var sku : item.path("skus"))
                if (menu.skuNo().equals(sku.path("skuNo").asString()))
                    return "STOCK_UNAVAILABLE".equals(sku.path("reason").asString())
                            && "KNOWN".equals(sku.path("stockStatus").asString()) && sku.path("available").asInt() <= 0;
        throw new AssertionError("餐牌上没有这道菜：" + view);
    }

    /** 送单被拒：说出菜名，什么都没留下，购物车还能改；返回那辆车 */
    String refusedWithItsName(Map<String, Object> cart, Map<String, Object> place) throws Exception {
        limited();
        assertThat(shownAsUnsellable((String) cart.getOrDefault("fulfillment", "DINE_IN")))
                .as("送单会被拒的，菜单先标出来").isTrue();
        String cartNo = staffCart(cart);
        var body = quoted(cartNo, place);
        var before = traces();
        var refused = host.request("POST", "/biz/x/food/batch/place", body, staff, host.key());
        assertThat(refused.path("code").asInt()).as(refused.toString())
                .isEqualTo(ErrorCode.FOOD_DISH_STOCK_UNSUPPORTED.code());
        String dish = sql.queryForObject("SELECT g.title FROM prd_goods g JOIN prd_sku s ON s.goods_no=g.goods_no"
                + " WHERE s.sku_no=? AND s.market='TW'", String.class, menu.skuNo());
        assertThat(refused.path("msg").asString()).contains(dish);
        assertThat(traces()).as("没有意图、订单、占用，限量也没少").isEqualTo(before);
        assertThat(sql.queryForObject("SELECT status FROM " + ind("fnb_check_cart") + " WHERE cart_no=?",
                String.class, cartNo)).as("购物车还能改").isEqualTo("OPEN");
        return cartNo;
    }

    /** 商城里有数的记库存的菜：菜单先标不能点，硬送也被拒 */
    void stockedAtThePlatform(Scene scene) throws Exception {
        String goods = sql.queryForObject("SELECT goods_no FROM prd_sku WHERE sku_no=? AND market='TW'",
                String.class, menu.skuNo());
        host.post("/biz/goods/" + goods + "/store-stock", Map.of("skuNo", menu.skuNo(), "stock", 50), staff,
                host.key());
        scene.play();
    }

    void accepted(String batch) throws Exception {
        assertThat(await("ACCEPTED", "SELECT status FROM " + ind("fnb_order_batch") + " WHERE batch_no=?", batch))
                .isEqualTo("ACCEPTED");
        toKitchen(batch);
    }
}
