package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.food.service.FoodMaintenanceService;
import ai.neargo.shop.food.service.FoodMaintenanceService.Report;
import ai.neargo.shop.food.service.FoodMaintenanceService.Task;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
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

    /** 早到不到 1 小时：不用取消预约，直接标到店，预点的菜照样送 */
    @Test
    void earlyGuestsAreSeatedAndTheirDishesAreSent() throws Exception {
        var booking = book(line("A"), line("B"));
        String check = checkOf(arrive(booking));
        assertThat(run()).as(preorder(booking, "send_error")).isEqualTo(new Report(1, 0));
        sentOnce(booking, check);
    }

    /** 早到时桌子前面还有一笔预约没来，或那一组还坐着，都不能入座；预约本身不受影响 */
    @Test
    void earlyGuestsWaitWhileTheTableStillBelongsToAnotherBooking() throws Exception {
        String table = host.table(staff).path("tableNo").asString();
        var now = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        var first = reserve(table, now.plus(5, ChronoUnit.MINUTES), now.plus(30, ChronoUnit.MINUTES));
        var second = reserve(table, now.plus(45, ChronoUnit.MINUTES), now.plus(105, ChronoUnit.MINUTES));
        String before = reservationStatus(second);
        assertThat(arrive(second).path("code").asInt()).as("前一笔还没来").isEqualTo(80139);
        checkOf(arrive(first));
        assertThat(arrive(second).path("code").asInt()).as("前一组还坐着").isEqualTo(10409);
        assertThat(reservationStatus(second)).isEqualTo(before);
    }

    /** 离预约还早，散客先坐了；到了预约时间还没走：标不了到店，预约原样留着，等桌子清出来再标 */
    @Test
    void walkInsStillSeatedAtTheReservedTimeKeepTheBookingWaiting() throws Exception {
        String table = host.table(staff).path("tableNo").asString();
        var start = Instant.now().plus(3, ChronoUnit.HOURS).truncatedTo(ChronoUnit.MILLIS);
        var booking = reserve(table, start, start.plus(1, ChronoUnit.HOURS));
        assertThat(open(table).path("code").asInt()).as("离预约 3 小时，散客能坐").isZero();
        guestsAreDue(booking);
        var before = reservation(booking);
        assertThat(arrive(booking).path("code").asInt()).isEqualTo(10409);
        assertThat(reservation(booking)).isEqualTo(before);
        sql.update("UPDATE " + ind("fnb_table_occupancy") + " SET ended_at=UTC_TIMESTAMP(3),end_reason='CLEARED'"
                + " WHERE table_no=?", table);
        sql.update("UPDATE " + ind("fnb_table") + " SET turnover_state='IDLE' WHERE table_no=?", table);
        checkOf(arrive(booking));
    }

    /** 桌上有客人：3 小时内开始的预约不收，更晚的照收；到时桌子还没空，换一张桌就能入座 */
    @Test
    void aSeatedTableTakesLaterBookingsAndTheStaffMovesThemIfItIsStillBusy() throws Exception {
        String busy = host.table(staff).path("tableNo").asString();
        assertThat(open(busy).path("code").asInt()).isZero();
        var now = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        refused(host.request("POST", "/biz/x/food/reservation/create", booked(busy, now.plus(2, ChronoUnit.HOURS)),
                staff, host.key()), "TABLE_IN_USE");
        var start = now.plus(4, ChronoUnit.HOURS);
        var booking = reserve(busy, start, start.plus(1, ChronoUnit.HOURS));

        guestsAreDue(booking);
        refused(arrive(booking), "TABLE_IN_USE");
        assertThat(reservationStatus(booking)).isEqualTo("CONFIRMED");
        String free = host.table(staff).path("tableNo").asString();
        var seen = host.post("/biz/x/food/reservation/get", Map.of("reservationNo", booking.number()), staff, null)
                .path("reservation");
        host.post("/biz/x/food/reservation/update", Map.of("reservationNo", booking.number(), "version",
                version(booking), "appointment", Map.of("partySize", 2, "startAt", seen.path("startAt").asString(),
                        "endAt", seen.path("endAt").asString(), "contactRef", "guest",
                        "tables", List.of(tableVersion(free))), "reason", "换桌"), staff, host.key());
        checkOf(arrive(new Booking(booking.number(), free, null)));
    }

    private Map<String, Object> booked(String table, Instant start) {
        var body = new java.util.HashMap<>(appointment(table, start));
        body.put("storeNo", STORE);
        return body;
    }

    private static void refused(JsonNode result, String reason) {
        assertThat(result.path("code").asInt()).as(result.toString()).isEqualTo(10409);
        assertThat(result.path("data").path("reason").asString()).as(result.toString()).isEqualTo(reason);
    }

    /** 离预约不到 2 小时：散客开台、排队入座都不行，店员看得到是几点的预约；排队的号退回已叫号 */
    @Test
    void walkInsCannotTakeATableReservedWithinTwoHours() throws Exception {
        String table = host.table(staff).path("tableNo").asString();
        var start = Instant.now().plus(90, ChronoUnit.MINUTES).truncatedTo(ChronoUnit.MILLIS);
        reserve(table, start, start.plus(1, ChronoUnit.HOURS));
        String zone = sql.queryForObject("SELECT timezone FROM " + ind("ind_store_policy")
                + " WHERE store_no=? AND industry_code='FNB'", String.class, STORE);
        var refused = open(table);
        assertThat(refused.path("code").asInt()).isEqualTo(80139);
        assertThat(refused.path("msg").asString())
                .contains(start.atZone(java.time.ZoneId.of(zone)).toLocalTime().toString().substring(0, 5));

        String ticket = host.post("/biz/x/food/queue-tickets", Map.of("partySize", 2), staff, host.key())
                .path("ticketNo").asString();
        host.post("/biz/x/food/queue-tickets/" + ticket + ":call", Map.of("version", 0), staff, host.key());
        assertThat(host.request("POST", "/biz/x/food/queue-tickets/" + ticket + ":seat", Map.of("version", 1,
                "check", opening(table)), staff, host.key()).path("code").asInt()).isEqualTo(80139);
        assertThat(sql.queryForObject("SELECT status FROM " + ind("fnb_queue_ticket") + " WHERE ticket_no=?",
                String.class, ticket)).isEqualTo("CALLED");

        // 店长把时长改成 60 分钟，同一张桌马上能坐；测完改回 2 小时，不影响别的用例
        hold(60);
        try {
            assertThat(open(table).path("code").asInt()).isZero();
        } finally {
            hold(120);
        }
    }

    private void hold(int minutes) throws Exception {
        var policy = host.post("/biz/x/food/store-policy/get", Map.of(), staff, host.key());
        var capabilities = new java.util.ArrayList<>(policy.path("capabilities").valueStream().map(JsonNode::asString)
                .filter(name -> !name.startsWith("RESERVATION_HOLD_MINUTES:")).toList());
        capabilities.add("RESERVATION_HOLD_MINUTES:" + minutes);
        host.post("/biz/x/food/store-policy/create", Map.of("timezone", policy.path("timezone").asString(),
                "cutoverMinute", policy.path("cutoverMinute").asInt(), "effectiveFrom", "2026-01-01T00:00:00Z",
                "payPolicy", policy.path("payPolicy").asString(), "capabilities", capabilities,
                "version", policy.path("version").asLong()), staff, host.key());
    }

    private Map<String, Object> opening(String table) {
        return Map.of("tableNos", List.of(table), "partySize", 2, "payMode", "POSTPAY", "sharingMode", "EXCLUSIVE",
                "tableVersions", List.of(tableVersion(table)), "seats", List.of());
    }

    private JsonNode open(String table) throws Exception {
        return host.request("POST", "/biz/x/food/stores/" + STORE + "/checks", opening(table), staff, host.key());
    }

    private Map<String, Object> reservation(Booking booking) {
        return sql.queryForMap("SELECT status,start_at,end_at,party_size,check_no FROM " + ind("fnb_reservation")
                + " WHERE reservation_no=?", booking.number());
    }

    private Booking reserve(String table, Instant start, Instant end) throws Exception {
        return new Booking(host.post("/biz/x/food/stores/" + STORE + "/reservations", Map.of("partySize", 2,
                "startAt", start.toString(), "endAt", end.toString(), "contactRef", "guest",
                "tables", List.of(tableVersion(table))), staff, host.key())
                .path("reservation").path("reservationNo").asString(), table, null);
    }

    private String reservationStatus(Booking booking) {
        return sql.queryForObject("SELECT status FROM " + ind("fnb_reservation") + " WHERE reservation_no=?",
                String.class, booking.number());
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

    /** 店员先手动送了：任务不再送 */
    @Test
    void dishesSentByHandAreNotSentAgain() throws Exception {
        var booking = book(line("A"), line("B"));
        guestsAreDue(booking);
        String check = checkOf(arrive(booking));
        assertThat(convert(booking, quotedByHand(booking)).path("data").path("status").asString()).isEqualTo("ACCEPTED");
        assertThat(run()).isEqualTo(new Report(0, 0));
        sentOnce(booking, check);
    }

    /** 店员手动做到一半，任务先送成了：店员那一下不会再出一单，再按送厨也一样 */
    @Test
    void sendingByHandAfterTheJobDoesNotSendAgain() throws Exception {
        var booking = book(line("A"), line("B"));
        guestsAreDue(booking);
        String check = checkOf(arrive(booking));
        var byHand = quotedByHand(booking);
        assertThat(run()).as(preorder(booking, "send_error")).isEqualTo(new Report(1, 0));
        assertThat(convert(booking, byHand).path("code").asInt()).isNotZero();
        assertThat(prepare(booking).path("code").asInt()).isNotZero();
        sentOnce(booking, check);
    }

    /** 标到店、两台机器的任务、店员手动真的同时发生；谁先谁后都行，只能有一单 */
    @Test
    void arrivalTheJobAndTheStaffAtTheSameMomentSendOnlyOnce() throws Exception {
        for (int round = 1; round <= 3; round++) {
            var booking = book(line("A"), line("B"));
            guestsAreDue(booking);
            var go = new CountDownLatch(1);
            try (var pool = Executors.newFixedThreadPool(4)) {
                var arrived = pool.submit(() -> {
                    go.await();
                    return checkOf(arrive(booking));
                });
                Callable<Object> job = () -> {
                    go.await();
                    for (int i = 0; i < 40 && !"CONVERTED".equals(preorder(booking, "status")); i++) {
                        run();
                        Thread.sleep(25);
                    }
                    return null;
                };
                Callable<Object> staffHand = () -> {
                    go.await();
                    for (int i = 0; i < 40 && !"CONVERTED".equals(preorder(booking, "status")); i++) {
                        var cart = prepare(booking);
                        assertThat(cart.path("code").asInt()).as("撞上了只说冲突，不是系统错误").isIn(0, 10409);
                        if (cart.path("code").asInt() == 0) {
                            var order = quote(cart);
                            if (order != null) convert(booking, order);
                        }
                        Thread.sleep(25);
                    }
                    return null;
                };
                var others = List.of(pool.submit(job), pool.submit(job), pool.submit(staffHand));
                go.countDown();
                String check = arrived.get(60, TimeUnit.SECONDS);
                for (var other : others) other.get(60, TimeUnit.SECONDS);
                // 互相挡住的那一次要等下一轮；不等真的时间
                for (int i = 0; i < 5 && !"CONVERTED".equals(preorder(booking, "status")); i++) {
                    sql.update("UPDATE " + ind("fnb_reservation_preorder") + " SET send_next_at=NULL WHERE preorder_no=?",
                            booking.preorder());
                    run();
                }
                sentOnce(booking, check);
            }
        }
    }

    private static String checkOf(JsonNode arrived) {
        assertThat(arrived.path("code").asInt()).as(arrived.toString()).isZero();
        return arrived.path("data").path("reservation").path("checkNo").asString();
    }

    private void sentOnce(Booking booking, String check) throws Exception {
        assertThat(preorder(booking, "status")).as(preorder(booking, "send_error")).isEqualTo("CONVERTED");
        assertThat(sql.queryForList("SELECT batch_no FROM " + ind("fnb_order_batch") + " WHERE check_no=?",
                String.class, check)).as("只有一单").containsExactly(preorder(booking, "batch_no"));
        toKitchen(preorder(booking, "batch_no"));
    }

    private JsonNode prepare(Booking booking) throws Exception {
        return host.request("POST", "/biz/x/food/business-operations/reservationPreorder/prepareCart",
                Map.of("reservation", booking.number(), "preorder", booking.preorder(), "version",
                        Long.parseLong(preorder(booking, "version"))), staff, host.key());
    }

    private Map<String, Object> quotedByHand(Booking booking) throws Exception {
        var cart = prepare(booking);
        assertThat(cart.path("code").asInt()).as(cart.toString()).isZero();
        return quote(cart);
    }

    /** 报价，回转单要的内容；这时车已经被送出去了就回空 */
    private Map<String, Object> quote(JsonNode prepared) throws Exception {
        var cart = prepared.path("data").path("cart");
        String cartNo = cart.path("cartNo").asString();
        long version = cart.path("version").asLong();
        var quote = host.request("POST", "/biz/x/food/stores/" + STORE + "/quotes",
                Map.of("cartNo", cartNo, "version", version), staff, host.key());
        return quote.path("code").asInt() != 0 ? null : Map.of("cartNo", cartNo, "version", version,
                "quoteNo", quote.path("data").path("quoteNo").asString(),
                "confirmationDigest", quote.path("data").path("confirmationDigest").asString(), "payMode", "POSTPAY");
    }

    private JsonNode convert(Booking booking, Map<String, Object> order) throws Exception {
        return host.request("POST", "/biz/x/food/business-operations/reservationPreorder/convert",
                Map.of("reservation", booking.number(), "preorder", booking.preorder(), "request",
                        Map.of("version", Long.parseLong(preorder(booking, "version")), "order", order)), staff, host.key());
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
