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
        move(booking, free);
        checkOf(arrive(new Booking(booking.number(), free, null)));
    }

    /** 入座后没点菜就取消开桌：预订回到待到店，重送不重复；清好桌能再入座、是新的一张帐单，还能再取消 */
    @Test
    void cancellingAnEmptyTableGivesTheBookingBack() throws Exception {
        var booking = seatedBooking();
        String table = booking.table();
        String arriveKey = host.key();
        var arriving = Map.of("version", version(booking), "tables", List.of(tableVersion(table)));
        String first = checkOf(arrive(booking, arriving, arriveKey));
        String clearKey = host.key();
        var clearing = clearing(first);
        assertThat(clear(clearing, clearKey).path("code").asInt()).isZero();
        givenBack(booking, first);
        assertThat(clear(clearing, clearKey).path("code").asInt()).as("重送").isZero();
        assertThat(unseatings(booking)).isOne();
        assertThat(arrive(booking, arriving, arriveKey).path("data").path("reservation").path("status").asString())
                .as("旧的入座请求晚到，不再开台").isEqualTo("CONFIRMED");
        assertThat(sql.queryForObject("SELECT COUNT(*) FROM " + ind("fnb_table_occupancy")
                + " WHERE table_no=? AND ended_at IS NULL", Long.class, table)).isZero();

        refused(arrive(booking), "TABLE_TO_CLEAN");
        clean(table);
        String second = checkOf(arrive(booking));
        assertThat(second).isNotEqualTo(first);
        assertThat(ofCheck(second, "status")).isEqualTo("OPEN");
        assertThat(arrive(booking, arriving, arriveKey).path("data").path("reservation").path("checkNo").asString())
                .isEqualTo(second);

        assertThat(clear(clearing(second), host.key()).path("code").asInt()).isZero();
        givenBack(booking, second);
        clean(table);
        String third = checkOf(arrive(booking));
        assertThat(third).isNotIn(first, second);
        assertThat(clear(clearing(third), host.key()).path("code").asInt()).isZero();
        host.post("/biz/x/food/reservation/cancel", Map.of("reservationNo", booking.number(), "version",
                version(booking), "reason", "不来了"), staff, host.key());
        assertThat(reservationStatus(booking)).isEqualTo("CANCELLED");
    }

    /** 先放台再作废，也是没点菜：一样回到待到店；过了时间能标未到 */
    @Test
    void voidingAReleasedEmptyCheckGivesTheBookingBackAndItCanBeMarkedNoShow() throws Exception {
        var booking = seatedBooking();
        String check = checkOf(arrive(booking));
        host.post("/biz/x/food/business-operations/checkCollaboration/releaseService", Map.of("check", check,
                "version", Long.parseLong(ofCheck(check, "version")), "reason", "先走了"), staff, host.key());
        assertThat(reservationStatus(booking)).as("只放台，帐单还开着").isEqualTo("ARRIVED");
        host.post("/biz/x/food/check/cancel", Map.of("checkNo", check, "version",
                Long.parseLong(ofCheck(check, "version")), "reason", "没点", "writeOff", false), staff, host.key());
        givenBack(booking, check);
        sql.update("UPDATE " + ind("fnb_reservation") + " SET start_at=TIMESTAMPADD(MINUTE,-16,UTC_TIMESTAMP(3))"
                + " WHERE reservation_no=?", booking.number());
        host.post("/biz/x/food/reservation/no-show", Map.of("reservationNo", booking.number(), "version",
                version(booking), "reason", "没来"), staff, host.key());
        assertThat(reservationStatus(booking)).isEqualTo("NO_SHOW");
    }

    /** 坐着的时候桌子订给了别人：不抢回来，从这笔拿掉；店员换一张桌再入座，别人那笔不受影响 */
    @Test
    void aTableBookedByOthersMeanwhileIsNotTakenBack() throws Exception {
        String table = host.table(staff).path("tableNo").asString();
        var now = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        var booking = reserve(table, now.plus(30, ChronoUnit.MINUTES), now.plus(5, ChronoUnit.HOURS));
        String check = checkOf(arrive(booking));
        var other = reserve(table, now.plus(4, ChronoUnit.HOURS), now.plus(6, ChronoUnit.HOURS));
        assertThat(clear(clearing(check), host.key()).path("code").asInt()).isZero();
        var back = shown(booking);
        assertThat(back.path("reservation").path("status").asString()).isEqualTo("CONFIRMED");
        assertThat(back.path("tableNos")).isEmpty();
        assertThat(shown(other).path("tableNos").valueStream().map(JsonNode::asString).toList()).containsExactly(table);

        String free = host.table(staff).path("tableNo").asString();
        move(booking, free);
        checkOf(arrive(new Booking(booking.number(), free, null)));
        assertThat(reservationStatus(other)).isEqualTo("CONFIRMED");
    }

    /** 预点的菜已放进旧桌的车：取消开桌后回到草稿，再入座只送一次、送到新帐单 */
    @Test
    void preorderedDishesFollowTheBookingToTheNextTable() throws Exception {
        var booking = book(line("A"), line("B"));
        guestsAreDue(booking);
        String first = checkOf(arrive(booking));
        quotedByHand(booking);
        assertThat(preorder(booking, "status")).isEqualTo("READY");
        refused(clear(clearing(first), host.key()), "CART_NOT_EMPTY");
        String cart = preorder(booking, "cart_no");
        host.post("/biz/x/food/cart/archive", Map.of("cartNo", cart, "version", sql.queryForObject("SELECT version FROM "
                + ind("fnb_check_cart") + " WHERE cart_no=?", Long.class, cart)), staff, host.key());
        var cleared = clear(clearing(first), host.key());
        assertThat(cleared.path("code").asInt()).as(cleared.toString()).isZero();
        givenBack(booking, first);
        assertThat(preorder(booking, "status")).isEqualTo("DRAFT");
        assertThat(preorder(booking, "cart_no")).isNull();
        assertThat(run()).isEqualTo(new Report(0, 0));

        clean(booking.table());
        String second = checkOf(arrive(booking));
        assertThat(run()).as(preorder(booking, "send_error")).isEqualTo(new Report(1, 0));
        sentOnce(booking, second);
        assertThat(clear(clearing(second), host.key()).path("code").asInt()).as("点过菜的不能取消开桌").isNotZero();
        assertThat(reservationStatus(booking)).isEqualTo("ARRIVED");
    }

    /** 点过菜、放台后作废不收的：客人来过，预订不动，补做也不动 */
    @Test
    void anOrderedCheckThatIsWrittenOffLeavesTheBookingAlone() throws Exception {
        var booking = book(line("A"));
        guestsAreDue(booking);
        String check = checkOf(arrive(booking));
        assertThat(run()).as(preorder(booking, "send_error")).isEqualTo(new Report(1, 0));
        sql.update("UPDATE " + ind("fnb_check") + " SET status='VOIDED',service_state='RELEASED',"
                + "updated_at=CURRENT_TIMESTAMP(3) WHERE check_no=?", check);
        maintenance.run(Task.TABLE_RECOVERY, 100);
        assertThat(reservation(booking)).containsEntry("status", "ARRIVED").containsEntry("check_no", check);
    }

    /** 取消开桌做完、预订那一步没做成（中断、出错）：后台补做，只补一次 */
    @Test
    void theJobFinishesAnUnseatingThatWasInterrupted() throws Exception {
        var booking = seatedBooking();
        String check = checkOf(arrive(booking));
        assertThat(clear(clearing(check), host.key()).path("code").asInt()).isZero();
        sql.update("UPDATE " + ind("fnb_reservation") + " SET status='ARRIVED',check_no=?,version=version+1"
                + " WHERE reservation_no=?", check, booking.number());
        maintenance.run(Task.TABLE_RECOVERY, 100);
        givenBack(booking, check);
        long version = version(booking);
        maintenance.run(Task.TABLE_RECOVERY, 100);
        assertThat(version(booking)).isEqualTo(version);
    }

    /** 两台机器取消同一桌、后台补做、旧的入座请求重送、店员取消预订同时发生：只退回一次，不会留下「已入座」挂着作废帐单 */
    @Test
    void unseatingAtTheSameMomentAsEverythingElseHappensOnce() throws Exception {
        for (int round = 1; round <= 5; round++) {
            var booking = seatedBooking();
            String arriveKey = host.key();
            var arriving = Map.of("version", version(booking), "tables", List.of(tableVersion(booking.table())));
            String check = checkOf(arrive(booking, arriving, arriveKey));
            var clearing = clearing(check);
            var go = new CountDownLatch(1);
            List<Callable<JsonNode>> together = List.of(
                    () -> clear(clearing, host.key()),
                    () -> clear(clearing, host.key()),
                    () -> arrive(booking, arriving, arriveKey),
                    () -> {
                        maintenance.run(Task.TABLE_RECOVERY, 100);
                        return null;
                    },
                    () -> host.request("POST", "/biz/x/food/reservation/cancel", Map.of("reservationNo",
                            booking.number(), "version", version(booking), "reason", "不来了"), staff, host.key()));
            try (var pool = Executors.newFixedThreadPool(together.size())) {
                var results = together.stream().map(step -> pool.submit(() -> {
                    go.await();
                    return step.call();
                })).toList();
                go.countDown();
                for (var result : results) {
                    var answer = result.get(60, TimeUnit.SECONDS);
                    if (answer != null) assertThat(answer.path("code").asInt()).as(answer.toString()).isIn(0, 10409);
                }
            }
            maintenance.run(Task.TABLE_RECOVERY, 100);
            assertThat(ofCheck(check, "status")).isEqualTo("VOIDED");
            assertThat(reservationStatus(booking)).isIn("CONFIRMED", "CANCELLED");
            assertThat(reservation(booking).get("check_no")).isNull();
            assertThat(unseatings(booking)).as("只退回一次").isOne();
            assertThat(sql.queryForObject("SELECT COUNT(*) FROM " + ind("fnb_table_occupancy")
                    + " WHERE table_no=? AND ended_at IS NULL", Long.class, booking.table())).isZero();
        }
    }

    /** 半小时后的预订，现在就能入座 */
    private Booking seatedBooking() throws Exception {
        var start = Instant.now().plus(30, ChronoUnit.MINUTES).truncatedTo(ChronoUnit.MILLIS);
        return reserve(host.table(staff).path("tableNo").asString(), start, start.plus(2, ChronoUnit.HOURS));
    }

    private void givenBack(Booking booking, String check) {
        assertThat(ofCheck(check, "status")).isEqualTo("VOIDED");
        assertThat(reservation(booking)).containsEntry("status", "CONFIRMED").containsEntry("check_no", null);
    }

    private long unseatings(Booking booking) {
        return sql.queryForObject("SELECT COUNT(*) FROM " + ind("fnb_operation_receipt")
                + " WHERE object_no=? AND action='RESERVATION_UNSEATED'", Long.class, booking.number());
    }

    private String ofCheck(String check, String column) {
        return sql.queryForObject("SELECT " + column + " FROM " + ind("fnb_check") + " WHERE check_no=?",
                String.class, check);
    }

    private Map<String, Object> clearing(String check) {
        return Map.of("checkNo", check, "version", Long.parseLong(ofCheck(check, "version")), "reason", "开错桌",
                "occupancyNos", sql.queryForList("SELECT occupancy_no FROM " + ind("fnb_table_occupancy")
                        + " WHERE check_no=? AND ended_at IS NULL", String.class, check));
    }

    private JsonNode clear(Map<String, Object> request, String key) throws Exception {
        return host.request("POST", "/biz/x/food/check/clear", request, staff, key);
    }

    private void clean(String table) throws Exception {
        host.post("/biz/x/food/table/clean", tableVersion(table), staff, host.key());
    }

    private JsonNode shown(Booking booking) throws Exception {
        return host.post("/biz/x/food/reservation/get", Map.of("reservationNo", booking.number()), staff, null);
    }

    private void move(Booking booking, String table) throws Exception {
        var seen = shown(booking).path("reservation");
        host.post("/biz/x/food/reservation/update", Map.of("reservationNo", booking.number(), "version",
                version(booking), "appointment", Map.of("partySize", 2, "startAt", seen.path("startAt").asString(),
                        "endAt", seen.path("endAt").asString(), "contactRef", "guest",
                        "tables", List.of(tableVersion(table))), "reason", "换桌"), staff, host.key());
    }

    private JsonNode arrive(Booking booking, Map<String, Object> request, String key) throws Exception {
        return host.request("POST", "/biz/x/food/reservations/" + booking.number() + ":arrive", request, staff, key);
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

    /** 备注：建时去掉首尾空白，只有列表与详情回；换桌没带就留着，空字串才清掉；防重与操作记录里都没有 */
    @Test
    void theNoteStaysUntilTheStaffClearsIt() throws Exception {
        String table = host.table(staff).path("tableNo").asString();
        var start = Instant.now().plus(5, ChronoUnit.HOURS).truncatedTo(ChronoUnit.MILLIS);
        var body = booked(table, start);
        body.put("note", " 对花生过敏 ");
        var created = host.post("/biz/x/food/reservation/create", body, staff, host.key()).path("reservation");
        assertThat(created.path("note").asString(null)).isNull();
        var booking = new Booking(created.path("reservationNo").asString(), table, null);
        assertThat(shown(booking).path("reservation").path("note").asString()).isEqualTo("对花生过敏");
        move(booking, host.table(staff).path("tableNo").asString());
        var seen = shown(booking);
        assertThat(seen.path("reservation").path("note").asString()).isEqualTo("对花生过敏");
        String moved = seen.path("tableNos").get(0).asString();
        var cleared = new java.util.HashMap<>(appointment(moved, start));
        cleared.put("note", "");
        host.post("/biz/x/food/reservation/update", Map.of("reservationNo", booking.number(), "version",
                version(booking), "appointment", cleared, "reason", "不过敏了"), staff, host.key());
        assertThat(shown(booking).path("reservation").path("note").asString(null)).isNull();
        assertThat(sql.queryForObject("SELECT COUNT(*) FROM sys_idempotent WHERE result_json LIKE '%对花生过敏%'",
                Long.class)).isZero();
        assertThat(sql.queryForObject("SELECT COUNT(*) FROM " + ind("fnb_operation_receipt")
                + " WHERE result_json LIKE '%对花生过敏%' OR reason LIKE '%对花生过敏%'", Long.class)).isZero();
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
        return arrive(booking, Map.of("version", version(booking), "tables",
                List.of(tableVersion(booking.table()))), host.key());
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
