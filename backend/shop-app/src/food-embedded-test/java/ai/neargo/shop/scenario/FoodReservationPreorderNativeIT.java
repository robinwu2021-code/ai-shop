package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.food.service.FoodMaintenanceService;
import ai.neargo.shop.food.service.FoodMaintenanceService.Report;
import ai.neargo.shop.food.service.FoodMaintenanceService.Task;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;
import tools.jackson.databind.JsonNode;

/** 预约单整条链：订位 → 预点菜 → 客人到店开台 → 任务自动送厨 → 厨房收到，只有一批。 */
@TestPropertySource(properties = "shop.food.reservation-preorders.enabled=true")
class FoodReservationPreorderNativeIT extends FoodPayFlowNativeSupport {
    @Autowired FoodMaintenanceService maintenance;

    @Override String payPolicy() { return "POSTPAY"; }

    @BeforeEach
    void matchTheRealTradeSchema() throws Exception {
        dropLegacyPartyChecks();
        allowWalkInOrders();
    }

    private record Booking(String number, String table, String preorder) {}

    @Test
    void seatedGuestsGetTheirPreorderedDishesOnceWithoutAnyoneSendingThem() throws Exception {
        var booking = book(line("A"), line("B"));
        assertThat(run()).as("客人没到，不出单").isEqualTo(new Report(0, 0));
        assertThat(preorder(booking, "status")).isEqualTo("DRAFT");

        guestsAreDue(booking);
        String check = arrive(booking).path("data").path("reservation").path("checkNo").asString();
        assertThat(run()).as(preorder(booking, "send_error")).isEqualTo(new Report(1, 0));
        assertThat(preorder(booking, "status")).isEqualTo("CONVERTED");
        String batch = preorder(booking, "batch_no");
        assertThat(sql.queryForMap("SELECT status,check_no FROM " + ind("fnb_order_batch") + " WHERE batch_no=?", batch))
                .containsEntry("status", "ACCEPTED").containsEntry("check_no", check);
        toKitchen(batch);

        assertThat(run()).isEqualTo(new Report(0, 0));
        assertThat(sql.queryForObject("SELECT COUNT(*) FROM " + ind("fnb_order_batch") + " WHERE check_no=?",
                Long.class, check)).as("只送一次").isOne();
    }

    @Test
    void movedBookingsWaitForTheNewTimeAndCancelledOnesNeverReachTheKitchen() throws Exception {
        var booking = book(line("A"));
        guestsAreDue(booking);
        var later = Instant.now().plus(3, ChronoUnit.HOURS).truncatedTo(ChronoUnit.MILLIS);
        host.post("/biz/x/food/reservations/" + booking.number() + ":change", Map.of("version", version(booking),
                "appointment", appointment(booking.table(), later), "reason", "晚点到"), staff, host.key());
        assertThat(arrive(booking).path("code").asInt()).as("新时间还没到").isNotZero();
        assertThat(run()).isEqualTo(new Report(0, 0));
        assertThat(preorder(booking, "status")).isEqualTo("DRAFT");

        host.post("/biz/x/food/reservations/" + booking.number() + ":cancel", Map.of("version", version(booking),
                "reason", "不来了"), staff, host.key());
        assertThat(run()).isEqualTo(new Report(0, 0));
        assertThat(preorder(booking, "status")).isEqualTo("CANCELLED");
        assertThat(preorder(booking, "batch_no")).isNull();
    }

    /** 存了以后餐牌改版，预点的那道菜送不出去：试三次后提醒，店员结束后不再试 */
    @Test
    void dishesThatCannotBeSentAreReportedToTheStaffWhoCanCloseThem() throws Exception {
        var gone = line("A");
        gone.put("skuNo", "SK-GONE");
        var booking = book(gone);
        guestsAreDue(booking);
        arrive(booking);
        for (int attempt = 1; attempt <= 3; attempt++) {
            assertThat(reported(booking)).as("第 %d 次之前不提醒", attempt).isNull();
            assertThat(run()).isEqualTo(new Report(0, 1));
            sql.update("UPDATE " + ind("fnb_reservation_preorder") + " SET send_next_at=NULL WHERE preorder_no=?",
                    booking.preorder());
        }
        var reported = reported(booking);
        assertThat(reported.path("kind").asString()).isEqualTo("PREORDER_NOT_SENT");
        assertThat(reported.path("refusal").asString()).isEqualTo(preorder(booking, "send_error"));
        assertThat(reported.path("actions").valueStream().map(JsonNode::asString).toList())
                .containsExactly("RETRY", "CLOSE");
        assertThat(handle(reported, "RETRY").path("code").asInt()).as("还是送不出去").isNotZero();
        assertThat(handle(reported, "CLOSE").path("code").asInt()).isZero();
        assertThat(preorder(booking, "status")).isEqualTo("EXPIRED");
        assertThat(run()).isEqualTo(new Report(0, 0));
        assertThat(reported(booking)).isNull();
    }

    private Report run() {
        return maintenance.run(Task.SCHEDULED_DISPATCH, 100);
    }

    @SafeVarargs
    private Booking book(Map<String, Object>... lines) throws Exception {
        String table = host.table(staff).path("tableNo").asString();
        var start = Instant.now().plus(1, ChronoUnit.HOURS).truncatedTo(ChronoUnit.MILLIS);
        String number = host.post("/biz/x/food/stores/" + STORE + "/reservations", appointment(table, start), staff,
                host.key()).path("reservation").path("reservationNo").asString();
        String preorder = host.post("/biz/x/food/business-operations/reservationPreorder/save",
                Map.of("reservation", number, "request", Map.of("reservationVersion", 0,
                        "cutoffAt", start.minus(10, ChronoUnit.MINUTES).toString(), "lines", List.of(lines))),
                staff, host.key()).path("preorderNo").asString();
        return new Booking(number, table, preorder);
    }

    private Map<String, Object> appointment(String table, Instant start) {
        return Map.of("partySize", 2, "startAt", start.toString(), "endAt", start.plus(2, ChronoUnit.HOURS).toString(),
                "contactRef", "guest", "tables", List.of(tableVersion(table)));
    }

    private Map<String, Object> tableVersion(String table) {
        return Map.of("tableNo", table, "version", sql.queryForObject("SELECT version FROM " + ind("fnb_table")
                + " WHERE table_no=?", Long.class, table));
    }

    /** 不等一小时：把订位开始时间拨到刚才 */
    private void guestsAreDue(Booking booking) {
        sql.update("UPDATE " + ind("fnb_reservation") + " SET start_at=TIMESTAMPADD(MINUTE,-1,UTC_TIMESTAMP(3))"
                + " WHERE reservation_no=?", booking.number());
    }

    private JsonNode arrive(Booking booking) throws Exception {
        return host.request("POST", "/biz/x/food/reservations/" + booking.number() + ":arrive",
                Map.of("version", version(booking), "tables", List.of(tableVersion(booking.table()))), staff, host.key());
    }

    private long version(Booking booking) {
        return sql.queryForObject("SELECT version FROM " + ind("fnb_reservation") + " WHERE reservation_no=?",
                Long.class, booking.number());
    }

    private String preorder(Booking booking, String column) {
        return sql.queryForObject("SELECT " + column + " FROM " + ind("fnb_reservation_preorder")
                + " WHERE preorder_no=?", String.class, booking.preorder());
    }

    /** 店员看到的待处理异常里，这张预约桌的那一条；没有回空 */
    private JsonNode reported(Booking booking) throws Exception {
        return host.post("/biz/x/food/order-exception/list", Map.of(), staff, host.key()).path("records").valueStream()
                .filter(row -> booking.table().equals(row.path("tableNo").asString(null))).findFirst().orElse(null);
    }

    private JsonNode handle(JsonNode reported, String action) throws Exception {
        return host.request("POST", "/biz/x/food/order-exception/resolve", Map.of("exceptionNo",
                reported.path("exceptionNo").asString(), "version", reported.path("version").asLong(), "action", action,
                "reason", "改用别的菜"), staff, host.key());
    }
}
