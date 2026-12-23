package ai.neargo.shop.scenario;

import tools.jackson.databind.JsonNode;

import java.util.Map;

/** 基础能力整链，先吃后付 */
class FoodPostpayBaseCapabilityNativeIT extends FoodBaseCapabilityNativeSupport {
    @Override String payPolicy() { return "POSTPAY"; }

    @Override Order order() throws Exception {
        var table = host.table(staff);
        String tableNo = table.path("tableNo").asString();
        String check = open(table);
        return new Order(null, null, 0, check, tableNo, tableLabel(tableNo)).again(place(check));
    }

    @Override Order addTo(Order first) throws Exception {
        return first.again(place(first.check()));
    }

    @Override String openCart() throws Exception {
        return staffCart(Map.of("checkNo", open(host.table(staff))));
    }

    @Override Map<String, Object> placeArgs() throws Exception {
        return Map.of("buyerNo", buyer().userNo());
    }

    private String open(JsonNode table) throws Exception {
        return host.post(stores("/checks"), host.openBody(table), staff, host.key()).path("check").path("checkNo")
                .asString();
    }

    private JsonNode place(String check) throws Exception {
        return staffPlace(Map.of("checkNo", check), placeArgs());
    }
}
