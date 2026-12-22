package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

/**
 * 先付后吃整条链：下单 → 收款 → 受理进厨房 → 开工 → 退一道菜 → 退款。
 * 两种收款各一条（店员当面收、顾客扫桌码自己付），外加没付就撤。
 */
class FoodPrepayFlowNativeIT extends FoodPayFlowNativeSupport {
    @Override String payPolicy() { return "PREPAY"; }

    @Test
    void staffCollectsAtTheCounterThenCooksAndRefundsOneDish() throws Exception {
        var table = host.table(staff);
        var buyer = buyer();
        var placed = staffPlace(Map.of(), Map.of("buyerNo", buyer.userNo(),
                "tableNo", table.path("tableNo").asString()));
        String batch = placed.path("batchNo").asString();
        assertThat(placed.path("tableNo").asString()).isEqualTo(table.path("tableNo").asString());
        assertThat(dishesInKitchen(batch)).as("没付款不进厨房").isZero();

        long amount = placed.path("amountMinor").asLong();
        String storeOrder = placed.path("subOrderNo").asString();
        collect(storeOrder, amount);

        acceptPaid(batch, storeOrder);
        cookFirstLine(batch, 0);
        refundOneDish(batch, storeOrder, amount);
    }

    @Test
    void customerScansTheTablePaysThenCooksAndRefundsOneDish() throws Exception {
        var table = host.table(staff);
        var buyer = buyer();
        var session = scan(table, buyer);
        String sessionNo = session.path("sessionNo").asString();
        String access = session.path("accessToken").asString();
        assertThat(guestMenus(sessionNo, access, buyer)).as("登录了的顾客也看得到菜单").containsExactly(menu.number());
        var cart = mp("/mp/x/food/cart/create", Map.of("storeNo", STORE, "sessionNo", sessionNo,
                "fulfillment", "DINE_IN"), buyer, access).path("cart");
        String cartNo = cart.path("cartNo").asString();
        long version = cart.path("version").asLong();
        for (String ref : List.of("A", "B"))
            version = mp("/mp/x/food/cart/replace-line", Map.of("cartNo", cartNo, "sessionNo", sessionNo,
                    "sourceLineRef", ref, "version", version, "line", line(ref)), buyer, access)
                    .path("version").asLong();
        var quote = mp("/mp/x/food/stores/" + STORE + "/quotes?sessionNo=" + sessionNo,
                Map.of("cartNo", cartNo, "version", version), buyer, access);
        var placed = mp("/mp/x/food/batch/place", Map.of("storeNo", STORE, "sessionNo", sessionNo,
                "cartNo", cartNo, "version", version, "quoteNo", quote.path("quoteNo").asString(),
                "confirmationDigest", quote.path("confirmationDigest").asString(), "payMode", "PREPAY"),
                buyer, access);
        String batch = placed.path("batchNo").asString();
        assertThat(dishesInKitchen(batch)).as("没付款不进厨房").isZero();

        var settlement = mp("/mp/x/food/batches/" + batch + "/settlements",
                Map.of("confirmationDigest", quote.path("confirmationDigest").asString()), buyer, null);
        String settlementNo = settlement.path("settlementNo").asString();
        mp("/mp/x/food/settlements/" + settlementNo + ":pay", Map.of("version", settlement.path("version").asLong(),
                "confirmationDigest", settlement.path("confirmationDigest").asString(),
                "payChannel", "LINEPAY"), buyer, null);
        String storeOrder = placed.path("subOrderNo").asString();
        String root = placed.path("orderNo").asString();
        assertThat(nearPay.markPaid(root)).as("渠道收到钱").isNotNull();
        assertThat(host.ok("GET", "/mp/order/" + root + "/pay-result", null, buyer.token()).path("status").asString())
                .isEqualTo("PAID");

        acceptPaid(batch, storeOrder);
        cookFirstLine(batch, 0);
        refundOneDish(batch, storeOrder, placed.path("amountMinor").asLong());
    }

    @Test
    void staffCancelsAnUnpaidPrepayOrderAndTheRetailOrderCloses() throws Exception {
        var placed = staffPlace(Map.of(), Map.of("buyerNo", buyer().userNo(),
                "tableNo", host.table(staff).path("tableNo").asString()));
        String batch = placed.path("batchNo").asString();
        var cancelled = host.post("/biz/x/food/batch/cancel", Map.of("batchNo", batch,
                "version", batchVersion(batch), "reason", "native cancel"), staff, host.key());
        assertThat(cancelled.path("status").asString()).isEqualTo("CANCELLED");
        assertThat(storeOrderStatus(placed.path("subOrderNo").asString())).isEqualTo("CANCELLED");
        assertThat(dishesInKitchen(batch)).isZero();
    }

    /** 批准退菜即退款，只退这一道的钱 */
    private void refundOneDish(String batch, String storeOrder, long paid) throws Exception {
        var result = returnOneDish(batch);
        assertThat(result.path("refund").path("status").asString()).as(result.toString()).isEqualTo("SUCCEEDED");
        assertThat(result.path("refund").path("amountMinor").asLong()).as("台币只退整元")
                .isEqualTo(paid / 2 / 100 * 100);
        assertThat(result.path("refund").path("storeOrderNo").asString()).isEqualTo(storeOrder);
    }
}
