package ai.neargo.shop.scenario;

import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.auth.TokenStore;
import ai.neargo.shop.common.pricing.TaxClass;
import ai.neargo.shop.spi.trade.PricingFeeFacts;
import ai.neargo.shop.spi.trade.PricingSourceFactsPort;
import ai.neargo.shop.trade.service.PricingFeeRuleService;

import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** 先吃后付挂附加费的整链。附加费功能缺省关着（shop.food.fees.enabled），只在这个类里打开 */
@TestPropertySource(properties = "shop.food.fees.enabled=true")
class FoodPostpayFeeNativeIT extends FoodPayFlowNativeSupport {
    @Override
    String payPolicy() { return "POSTPAY"; }

    private static final long TABLE_FEE = 3000;

    /** 现在的模式（送厨建点菜单）：固定附加费按整桌累计，送厨三次只收一次 */
    @Test
    void fixedTableFeeIsChargedOnceAcrossThreeRounds() throws Exception {
        assertThat(tableFeeAfterThreeRounds()).isEqualTo(TABLE_FEE);
    }

    /**
     * 打开「后付不建零售订单」：没有零售订单就没人记「这桌收过了」，每次送厨都再收一次。
     * 这是已知的错，改成整桌结帐时算一次之后（TDD-餐饮后付不建零售单-C方案 §3.5）这里要变成一次。
     */
    @Test
    void fixedTableFeeRepeatsEachRoundWithoutRetailOrders() throws Exception {
        deferRetailOrder(true);
        try {
            assertThat(tableFeeAfterThreeRounds()).isEqualTo(3 * TABLE_FEE);
        } finally {
            deferRetailOrder(false);
        }
    }

    /** 开一桌、挂一笔固定附加费、送厨三次；回整桌帐单里比菜钱多出来的部分，并核对结帐金额与帐单一致 */
    private long tableFeeAfterThreeRounds() throws Exception {
        dropLegacyPartyChecks();
        var table = seat();
        String rule = "FEE" + host.key().replace("-", "").substring(0, 16);
        var saved = context.getBean(PricingFeeRuleService.class).save(
                new PricingSourceFactsPort.Scope("MAIN", "M0001", STORE), "NATIVE", rule,
                new PricingFeeRuleService.SaveReq(-1, new PricingFeeFacts.Definition(PricingFeeFacts.Kind.SERVICE,
                        PricingFeeFacts.Method.FIXED, "TABLE", "TWD", TABLE_FEE, null, TaxClass.STANDARD),
                        "ACTIVE", "native fee"), host.key());
        host.post("/biz/x/food/business-operations/foodFeeSource/bind", Map.of("request", Map.of(
                "expectedVersion", -1, "checkNo", table.check(), "ruleNo", rule, "revisionNo", saved.revisionNo(),
                "kind", "SERVICE", "unit", "TABLE", "reason", "native fee", "enabled", true)), staff, host.key());
        for (int round = 0; round < 3; round++)
            staffPlace(Map.of("checkNo", table.check()), Map.of("buyerNo", table.buyer().userNo()));
        long shown = bill(table).path("payableMinor").asLong();
        var settlement = host.post("/biz/x/food/checks/checkout", Map.of("checkNo", table.check()), staff, host.key());
        assertThat(settlement.path("dueMinor").asLong()).as("结帐与顾客看到的一致").isEqualTo(shown);
        return shown - 6 * dishPrice();
    }

    private void deferRetailOrder(boolean on) throws Exception {
        String ops = tokens.issue(TokenStore.SessionData.of(
                LoginUser.operator("NATIVE-OPS", "native ops", List.of("SUPER_ADMIN"), List.of("*"))));
        var before = host.post("/ops/x/food/store-capability/get", Map.of("entityNo", "M0001", "storeNo", STORE),
                ops, host.key());
        var after = host.post("/ops/x/food/store-capability/update", Map.of("entityNo", "M0001", "storeNo", STORE,
                "prepayDineIn", before.path("prepayDineIn").asBoolean(),
                "prepayDiningMinutes", before.path("prepayDiningMinutes").asInt(), "postpayDeferRetailOrder", on,
                "version", before.path("version").asLong()), ops, host.key());
        assertThat(after.path("postpayDeferRetailOrder").asBoolean()).isEqualTo(on);
    }
}
