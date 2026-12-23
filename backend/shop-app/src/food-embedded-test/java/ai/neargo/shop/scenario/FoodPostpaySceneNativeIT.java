package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import ai.neargo.shop.spi.pay.OpenCollectionPort;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** 先吃后付场景里别的整链没走到的步骤：顾客自己点并加菜、换台、加桌、取消结帐再结、两个人分开付现金。 */
class FoodPostpaySceneNativeIT extends FoodPayFlowNativeSupport {
    /** 取消结帐前要去支付服务作废没收完的款；这里没有支付服务，也没有这样的款 */
    @MockitoBean OpenCollectionPort collections;

    @Override String payPolicy() { return "POSTPAY"; }

    @BeforeEach
    void matchTheRealTradeSchema() { dropLegacyPartyChecks(); }

    /** SF-02、SF-03、SF-05、SF-07、SF-08 */
    @Test
    void guestsOrderTwiceChangeTablesAndPayTheirOwnShares() throws Exception {
        when(collections.voidOpen(any(), any(), any())).thenReturn(true);
        var seated = seat();
        var session = json.valueToTree(Map.of("checkNo", seated.check(), "sessionNo", seated.sessionNo(),
                "accessToken", seated.access()));
        String first = customerPlace(session, seated.buyer()).placed().path("batchNo").asString();
        String second = customerPlace(session, seated.buyer()).placed().path("batchNo").asString();
        assertThat(second).isNotEqualTo(first);
        for (String batch : List.of(first, second)) {
            toKitchen(batch);
            for (String dish : foodLines(batch)) cook(dish, batch);
        }

        var to = host.table(staff);
        changeTables("transfer", seated.check(), Map.of("targetTableNos", List.of(to.path("tableNo").asString())),
                tables(seated.check()).getFirst(), to.path("tableNo").asString());
        assertThat(tables(seated.check())).containsExactly(to.path("tableNo").asString());
        String extra = host.table(staff).path("tableNo").asString();
        changeTables("combine-tables", seated.check(), Map.of(), extra);
        assertThat(tables(seated.check())).containsExactlyInAnyOrder(to.path("tableNo").asString(), extra);
        for (String batch : List.of(first, second)) serve(batch, foodLines(batch).toArray(String[]::new));

        String cancelled = checkout(seated.check());
        host.post("/biz/store-orders/" + cancelled + "/cancel", Map.of("reason", "native add"), staff, host.key());
        assertThat(await("OPEN", "SELECT status FROM " + ind("fnb_check") + " WHERE check_no=?", seated.check()))
                .as("取消结帐后又能点菜").isEqualTo("OPEN");

        String order = checkout(seated.check());
        var plan = host.post("/biz/store-orders/split-plans/create", Map.of("storeOrderNo", order, "mode", "BY_PERSON",
                "persons", 2, "reason", "native split"), staff, host.key());
        long total = 0;
        for (var share : plan.path("shares")) {
            assertThat(checkStatus(seated.check())).as("还没收齐").isEqualTo("SETTLING");
            long due = share.path("dueMinor").asLong();
            total += due;
            host.post("/biz/payment/offline-records", Map.of("amountMinor", due, "currency", "TWD", "method", "CASH",
                    "orderNo", order, "splitShareNo", share.path("shareNo").asString()), staff, host.key());
        }
        assertThat(total).isEqualTo(4 * dishPrice());
        assertThat(await("CLOSED", "SELECT status FROM " + ind("fnb_check") + " WHERE check_no=?", seated.check()))
                .isEqualTo("CLOSED");
    }

    private String checkout(String check) throws Exception {
        return host.post("/biz/x/food/checks/checkout", Map.of("checkNo", check), staff, host.key())
                .path("storeOrderNo").asString();
    }

    private void changeTables(String action, String check, Map<String, Object> what, String... touched)
            throws Exception {
        var body = new HashMap<>(what);
        body.put("checkNo", check);
        body.put("version", host.checkVersion(check));
        body.put("reason", "native " + action);
        body.put("tableVersions", Arrays.stream(touched).map(table -> Map.of("tableNo", table, "version",
                sql.queryForObject("SELECT version FROM " + ind("fnb_table") + " WHERE table_no=?", Long.class, table)))
                .toList());
        host.post("/biz/x/food/check/" + action, body, staff, host.key());
    }

    private List<String> tables(String check) {
        return sql.queryForList("SELECT table_no FROM " + ind("fnb_table_occupancy")
                + " WHERE check_no=? AND ended_at IS NULL", String.class, check);
    }

    private String checkStatus(String check) {
        return sql.queryForObject("SELECT status FROM " + ind("fnb_check") + " WHERE check_no=?", String.class, check);
    }
}
