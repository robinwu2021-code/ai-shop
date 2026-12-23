package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.common.pricing.TaxClass;
import ai.neargo.shop.spi.trade.PricingFeeFacts;
import ai.neargo.shop.spi.trade.PricingSourceFactsPort;
import ai.neargo.shop.trade.service.PricingFeeRuleService;

import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;
import tools.jackson.databind.JsonNode;

import java.util.Map;

/**
 * 台币先付单带服务费：算出零头的落到整元，付款照这个数收，逐道退完正好退完。
 * 附加费功能缺省关着（shop.food.fees.enabled），只在这个类里打开。
 */
@TestPropertySource(properties = "shop.food.fees.enabled=true")
class FoodPrepayChargeNativeIT extends FoodPayFlowNativeSupport {
    @Override String payPolicy() { return "PREPAY"; }

    /** 两道 106 元，一成服务费是 10.60 元 */
    @Override long dishPriceMinor() { return 5300; }

    @Test
    void serviceChargeIsWholeDollarsAndFullyRefunded() throws Exception {
        String rule = "FEE" + host.key().replace("-", "").substring(0, 16);
        var saved = context.getBean(PricingFeeRuleService.class).save(
                new PricingSourceFactsPort.Scope("MAIN", "M0001", STORE), "NATIVE", rule,
                new PricingFeeRuleService.SaveReq(-1, new PricingFeeFacts.Definition(PricingFeeFacts.Kind.SERVICE,
                        PricingFeeFacts.Method.PERCENT, "TABLE", "TWD", 0, 1000, TaxClass.STANDARD),
                        "ACTIVE", "native fee"), host.key());
        host.post("/biz/x/food/business-operations/foodFeeSource/bind", Map.of("request", Map.of(
                "expectedVersion", -1, "ruleNo", rule, "revisionNo", saved.revisionNo(), "kind", "SERVICE",
                "unit", "TABLE", "reason", "native fee", "enabled", true)), staff, host.key());

        var charged = staffPlace(Map.of(), atTable());
        assertThat(charged.path("amountMinor").asLong()).as("10.60 元收 11 元").isEqualTo(10600 + 1100);
        payThenReturnEveryDish(charged);
    }

    private Map<String, Object> atTable() throws Exception {
        return Map.of("buyerNo", buyer().userNo(), "tableNo", host.table(staff).path("tableNo").asString());
    }

    private void payThenReturnEveryDish(JsonNode placed) throws Exception {
        String batch = placed.path("batchNo").asString();
        String storeOrder = placed.path("subOrderNo").asString();
        long amount = placed.path("amountMinor").asLong();
        assertThat(sql.queryForObject("SELECT pay_amount FROM ord_store_order WHERE store_order_no=?", Long.class,
                storeOrder)).as("零售订单与下单返回一致").isEqualTo(amount);
        var before = retailMoney();
        collect(storeOrder, amount);
        acceptPaid(batch, storeOrder);
        long refunded = 0;
        for (String dish : foodLines(batch)) {
            long part = stopAndReturn(batch, dish).path("refund").path("amountMinor").asLong();
            assertThat(part % 100).as("台币只退整元").isZero();
            refunded += part;
        }
        assertThat(refunded).as("不多退也不少退").isEqualTo(amount);
        assertThat(retailMoney().since(before)).isEqualTo(new Retail(amount, amount));
        assertThat(storeOrderStatus(storeOrder)).isEqualTo("REFUNDED");
    }
}
