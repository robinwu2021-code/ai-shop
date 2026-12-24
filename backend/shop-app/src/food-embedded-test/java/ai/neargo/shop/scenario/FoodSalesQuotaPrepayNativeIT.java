package ai.neargo.shop.scenario;

import java.util.Map;

/** 限量的菜，先付后吃 */
class FoodSalesQuotaPrepayNativeIT extends FoodSalesQuotaNativeSupport {
    @Override String payPolicy() { return "PREPAY"; }

    @Override
    Table table() throws Exception {
        return new Table(Map.of(), Map.of("buyerNo", buyer().userNo(),
                "tableNo", host.table(staff).path("tableNo").asString()));
    }

    @Override
    String customerOrders() throws Exception {
        return customerPlace().placed().path("batchNo").asString();
    }
}
