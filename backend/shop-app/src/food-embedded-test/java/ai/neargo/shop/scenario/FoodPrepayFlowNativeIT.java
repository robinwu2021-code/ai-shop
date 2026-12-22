package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import java.time.Instant;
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
        var order = customerPlace();
        var placed = order.placed();
        var buyer = order.buyer();
        String batch = placed.path("batchNo").asString();
        assertThat(dishesInKitchen(batch)).as("没付款不进厨房").isZero();

        pay(settle(order), buyer);
        String storeOrder = placed.path("subOrderNo").asString();
        String root = placed.path("orderNo").asString();
        assertThat(nearPay.markPaid(root)).as("渠道收到钱").isNotNull();
        assertThat(host.ok("GET", "/mp/order/" + root + "/pay-result", null, buyer.token()).path("status").asString())
                .isEqualTo("PAID");

        acceptPaid(batch, storeOrder);
        cookFirstLine(batch, 0);
        refundOneDish(batch, storeOrder, placed.path("amountMinor").asLong());
    }

    /** 换一台手机：没有桌码会话、没有本机记录，只凭登录找回单子，付款再申请退菜；原来那台续期会话接着用 */
    @Test
    void customerContinuesOnAnotherPhoneWithOnlyTheLogin() throws Exception {
        var table = host.table(staff);
        var buyer = buyer();
        var session = scan(table, buyer);
        var order = customerPlace(session, buyer);
        String batch = order.placed().path("batchNo").asString();

        var mine = mp("/mp/x/food/batch/list-mine", Map.of(), buyer, null).path("records");
        assertThat(mine.valueStream().map(row -> row.path("batchNo").asString()).toList()).containsExactly(batch);
        assertThat(mine.path(0).path("tableNo").asString()).isEqualTo(table.path("tableNo").asString());
        assertThat(mp("/mp/x/food/batch/list-mine", Map.of(), buyer(), null).path("records")).isEmpty();

        var seen = ownBatch(batch, buyer);
        assertThat(seen.path("confirmationDigest").asString()).isEqualTo(order.digest());
        assertThat(Instant.parse(seen.path("payExpiresAt").asString())).as("就是零售订单的截止时刻")
                .isAfter(Instant.now())
                .isEqualTo(Instant.ofEpochMilli(sql.queryForObject(
                        "SELECT pay_deadline_at FROM ord_pay_group WHERE pay_group_no=?", Long.class,
                        order.placed().path("orderNo").asString())));
        assertThat(seen.has("settlementNo")).isFalse();
        assertThat(seen.has("returnNos")).isFalse();

        var settlement = mp("/mp/x/food/batches/" + batch + "/settlements",
                Map.of("confirmationDigest", seen.path("confirmationDigest").asString()), buyer, null);
        assertThat(ownBatch(batch, buyer).path("settlementNo").asString())
                .isEqualTo(settlement.path("settlementNo").asString());
        pay(settlement, buyer);
        assertThat(nearPay.markPaid(order.placed().path("orderNo").asString())).as("渠道收到钱").isNotNull();
        host.ok("GET", "/mp/order/" + order.placed().path("orderNo").asString() + "/pay-result", null, buyer.token());
        acceptPaid(batch, order.placed().path("subOrderNo").asString());

        var paid = ownBatch(batch, buyer);
        assertThat(paid.has("payExpiresAt")).as("付清了就没有截止时间").isFalse();
        var applied = mp("/mp/x/food/return/apply", Map.of("batchNo", batch, "lines", List.of(Map.of(
                "sourceLineRef", paid.path("items").path(1).path("sourceLineRef").asString(), "quantity", 1)),
                "reason", "native return"), buyer, null);
        String returnNo = applied.path("returnNo").asString();
        assertThat(ownBatch(batch, buyer).path("returnNos").valueStream().map(no -> no.asString()).toList())
                .containsExactly(returnNo);
        assertThat(mp("/mp/x/food/return/get", Map.of("returnNo", returnNo), buyer, null).path("status").asString())
                .isEqualTo("BUSINESS_REQUESTED");

        String sessionNo = session.path("sessionNo").asString();
        sql.update("UPDATE fnb_guest_session"
                + " SET expires_at=DATE_ADD(UTC_TIMESTAMP(3),INTERVAL 5 MINUTE) WHERE session_no=?", sessionNo);
        mp("/mp/x/food/batch/get", Map.of("batchNo", batch, "sessionNo", sessionNo), buyer,
                session.path("accessToken").asString());
        assertThat(sql.queryForObject("SELECT TIMESTAMPDIFF(MINUTE,UTC_TIMESTAMP(3),expires_at)"
                + " FROM fnb_guest_session WHERE session_no=?", Long.class, sessionNo))
                .as("快到期的会话用着就续").isGreaterThan(20);
    }

    private JsonNode ownBatch(String batch, Buyer buyer) throws Exception {
        return mp("/mp/x/food/batch/get", Map.of("batchNo", batch), buyer, null);
    }

    /** 顾客自己下的外带到店当面付：收清后同样受理进厨房，他没付的结帐单取消 */
    @Test
    void customerPickupPaidAtTheCounterIsAcceptedAndCooked() throws Exception {
        var order = customerPickup();
        String batch = order.placed().path("batchNo").asString();
        String storeOrder = order.placed().path("subOrderNo").asString();
        var settlement = settle(order);
        assertThat(settlement.path("payMethods").valueStream().map(m -> m.path("payChannel").asString()).toList())
                .containsExactly("LINEPAY");
        assertThat(dishesInKitchen(batch)).as("没付款不进厨房").isZero();

        collect(storeOrder, order.placed().path("amountMinor").asLong());

        acceptPaid(batch, storeOrder);
        assertThat(sql.queryForObject("SELECT status FROM fnb_settlement WHERE settlement_no=?", String.class,
                settlement.path("settlementNo").asString())).isEqualTo("CANCELLED");
        cookFirstLine(batch, 0);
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
}
