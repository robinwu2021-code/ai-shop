package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.promotion.dto.ActivityVOs.ActivityDraft;
import ai.neargo.shop.promotion.entity.PmtActivity;
import ai.neargo.shop.promotion.service.ActivityService;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;

import java.util.List;
import java.util.Map;

/** 餐牌价与商品价不同时，后付结帐用活动：试算与建门店订单都以餐牌价为底。 */
@TestPropertySource(properties = "shop.promotion.activity.enabled=true")
class FoodMenuPricePostpayNativeIT extends FoodPayFlowNativeSupport {
    @Autowired ActivityService activities;

    @Override String payPolicy() { return "POSTPAY"; }

    @Override Long menuPriceMinor() { return 4000L; }

    /** 启动与旧迁移链的核对由别的整链用例做；这里要改库结构，不再核对 */
    @Override
    void nativeMigrationsAndRealHostStartTogether() {
        // 不标 @Test，本类不跑
    }

    /** 本机库由旧迁移链建，把活动与报价改成正式库的样子 */
    @BeforeEach
    void matchTheRealTradeSchema() {
        dropLegacyPartyChecks();
        // 活动表在会员营销库，没有要求主库另有一份活动父行的触发器
        for (String trigger : sql.queryForList("SELECT trigger_name FROM information_schema.triggers"
                + " WHERE trigger_schema=DATABASE() AND trigger_name LIKE 'trg_ccf_pmt_%'", String.class))
            sql.execute("DROP TRIGGER " + trigger);
        // 报价表的这些列可空、没有检查约束
        for (String table : List.of("ord_price_quote", "ord_price_quote_line", "ord_price_quote_allocation")) {
            for (String check : sql.queryForList("SELECT constraint_name FROM information_schema.table_constraints"
                    + " WHERE table_schema=DATABASE() AND table_name=? AND constraint_type='CHECK'", String.class, table))
                sql.execute("ALTER TABLE " + table + " DROP CHECK " + check);
            for (var column : sql.queryForList("SELECT column_name AS name, column_type AS type"
                    + " FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name=?"
                    + " AND is_nullable='NO' AND column_default IS NULL AND extra=''", table))
                sql.execute("ALTER TABLE " + table + " MODIFY " + column.get("name") + " " + column.get("type"));
        }
    }

    @Test
    void checkoutTrialAndOrderBothStartFromTheMenuPrice() throws Exception {
        long now = System.currentTimeMillis();
        String activity = activities.save("M0001", new ActivityDraft(null, "结帐立减", "BASKET", null,
                PmtActivity.TRIGGER_NONE, null, null, PmtActivity.BENEFIT_CUT, 500L, null, null, PmtActivity.ONE_OFF,
                now - 1000, now + 86_400_000L, null, 5, null, List.of(), List.of()), "OP").activityNo();
        var buyer = buyer();
        String check = host.post("/biz/x/food/stores/" + STORE + "/checks", host.openBody(host.table(staff)), staff,
                host.key()).path("check").path("checkNo").asString();
        toKitchen(staffPlace(Map.of("checkNo", check), Map.of("buyerNo", buyer.userNo())).path("batchNo").asString());

        var settlement = host.post("/biz/x/food/checks/checkout", Map.of("checkNo", check,
                "activityNos", List.of(activity)), staff, host.key());

        assertThat(settlement.path("dueMinor").asLong()).as("两道菜各 40.00，减 5.00").isEqualTo(7500);
        String storeOrder = settlement.path("storeOrderNo").asString();
        assertThat(sql.queryForObject("SELECT pay_amount FROM ord_store_order WHERE store_order_no=?", Long.class,
                storeOrder)).isEqualTo(7500);
        collect(storeOrder, 7500);
        assertThat(await("SETTLED", "SELECT status FROM fnb_settlement WHERE settlement_no=?",
                settlement.path("settlementNo").asString())).isEqualTo("SETTLED");
    }
}
