package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.trade.PricingFeeFacts.Kind;
import ai.neargo.shop.spi.trade.PricingFeeFacts.Method;

import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

import java.util.Map;

/** 只开了堂食后付的整桌附加费（shop.food.fees.enabled）：先付的店绑不上，以前绑过的也不收 */
@TestPropertySource(properties = {"shop.food.fees.enabled=true", "shop.food.order-fees.enabled=false"})
class FoodPrepayTableFeeNativeIT extends FoodPayFlowNativeSupport {
    @Override String payPolicy() { return "PREPAY"; }

    @Test
    void prepaidOrdersCarryNoTableFee() throws Exception {
        var rule = feeRule(Kind.SERVICE, Method.PERCENT, "TABLE", 0, 1000);
        var refused = host.request("POST", "/biz/x/food/business-operations/foodFeeSource/bind",
                feeBinding(null, rule, Kind.SERVICE, "TABLE"), staff, host.key());
        assertThat(refused.path("code").asInt()).as(refused.toString())
                .isEqualTo(ErrorCode.PRICING_OWNER_UNSUPPORTED.code());

        // 门店以前是先吃后付时绑的
        assertThat(sql.update("INSERT INTO " + ind("fnb_fee_source_binding") + " (entity_no,store_no,binding_no,"
                + "binding_scope,rule_no,revision_no,kind,unit) VALUES('M0001',?,'FFBD-OLD','*',?,'0','SERVICE','TABLE')",
                STORE, rule.ruleNo())).isOne();
        var charged = staffPlace(Map.of(), Map.of("buyerNo", buyer().userNo(),
                "tableNo", host.table(staff).path("tableNo").asString()));
        assertThat(charged.path("amountMinor").asLong()).isEqualTo(2 * dishPrice());
    }
}
