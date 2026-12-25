package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doCallRealMethod;

import ai.neargo.job.api.JobHandler;
import ai.neargo.job.api.JobInvocation;
import ai.neargo.job.api.TriggerType;
import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.auth.TokenStore;
import ai.neargo.shop.food.policy.FoodCommandFingerprint;
import ai.neargo.shop.food.service.KitchenTaskService;
import ai.neargo.shop.print.api.*;
import ai.neargo.shop.print.api.dto.PrintConfigDtos.*;
import ai.neargo.shop.print.api.dto.PrintDeviceDtos.*;
import ai.neargo.shop.spi.trade.IndustryOrderPort;
import ai.neargo.shop.printing.center.template.PrintSceneRegistry;
import ai.neargo.shop.realtime.core.RealtimeProperties;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import tools.jackson.databind.JsonNode;

import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.spec.MGF1ParameterSpec;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Base64;
import java.util.TimeZone;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import javax.crypto.Cipher;
import javax.crypto.spec.OAEPParameterSpec;
import javax.crypto.spec.PSource;

/**
 * 基础能力整链：开台、下单、进厨房、打印、推送、提醒、异常、补做。主库、交易库、行业库分开，
 * 发件箱照线上那样自己投递（不在用例里手动投），先付、先吃后付各跑一遍。
 *
 * <p>打印看到「打印任务分到哪台打印机、单上写什么」为止，不验真机出纸；渠道退款是替身。
 */
@TestPropertySource(properties = {FoodSplitDatabases.ALLOW_JOB_STORE, "shop.outbox.enabled=true",
        "shop.realtime.enabled=true", "shop.print.agent.require-https=false",
        "shop.print.artifacts.root=target/print-private"})
@Import(PaymentInvoicePrintEndToEndTest.Cloud.class)
abstract class FoodBaseCapabilityNativeSupport extends FoodPayFlowNativeSupport {
    private static final List<String> KITCHEN_SCENES = List.of("KITCHEN", "KITCHEN_ADD", "KITCHEN_VOID", "URGE",
            "KITCHEN_HOLD", "KITCHEN_FIRE");
    /** 第一个出品站、第二个出品站，各自的打印机；没认出工位的落到兜底那台 */
    private static String hot, cold, hotPrinter, coldPrinter, fallbackPrinter;

    @MockitoSpyBean KitchenTaskService kitchen;
    @MockitoSpyBean IndustryOrderPort retail;
    @Autowired RealtimeProperties realtime;
    private volatile boolean kitchenDown;

    @DynamicPropertySource
    static void split(DynamicPropertyRegistry registry) {
        hot = null;
        FoodSplitDatabases.bind(registry);
    }

    @Override JdbcTemplate fixtureTemplate(JdbcTemplate main) {
        return FoodSplitDatabases.fixture(main);
    }

    @Override JdbcTemplate tradeSql() {
        return new JdbcTemplate(FoodSplitDatabases.source("_trd"));
    }

    @Test
    @Override
    void nativeMigrationsAndRealHostStartTogether() {
        FoodSplitDatabases.verify(context);
    }

    @BeforeEach
    void stationsAndPrinters() throws Exception {
        doAnswer(call -> {
            if (kitchenDown) throw new IllegalStateException("kitchen down");
            return call.callRealMethod();
        }).when(kitchen).accepted(any(), any(), any(), any());
        if (hot != null) return;
        String made = dishRoute().path("routes").valueStream().filter(r -> "MAKE".equals(r.path("taskRole").asString()))
                .findFirst().orElseThrow().path("stationNo").asString();
        var station = host.post(stores("/stations"), Map.of("name", "native cold station", "stationType", "COLD"),
                staff, host.key());
        cold = station.path("configNo").asString();
        publishStation(cold);
        hotPrinter = printer("hot");
        coldPrinter = printer("cold");
        fallbackPrinter = printer("fallback");
        for (String scene : KITCHEN_SCENES) routeByStation(scene, made);
        hot = made;
    }

    record Order(String batch, String storeOrder, long amount, String check, String table, String label) {
        Order again(JsonNode placed) {
            return new Order(placed.path("batchNo").asString(), placed.path("subOrderNo").asString(),
                    placed.path("amountMinor").asLong(), check, table, label);
        }
    }

    /** 开一张新桌并下单（先付的顺便收款），等它自己进厨房 */
    abstract Order order() throws Exception;

    /** 同一桌再点一次 */
    abstract Order addTo(Order first) throws Exception;

    /** A4.1 + A4.3：点菜、加菜、等叫、叫起、催菜、退菜六种单都到对的打印机、带桌号；厨房任务带菜名、规格、桌号 */
    @Test
    void everyKitchenTicketReachesThePrinterOfItsStation() throws Exception {
        cookAt(hot);
        var first = order();
        inKitchen(first);
        printed("KITCHEN", first.batch(), first, hotPrinter);

        cookAt(cold);
        var added = addTo(first);
        inKitchen(added);
        printed("KITCHEN_ADD", added.batch(), first, coldPrinter);

        var queue = host.ok("GET", stores("/kitchen/tasks?stationNo=" + cold), null, staff).path("records")
                .valueStream().filter(t -> added.batch().equals(t.path("batchNo").asString())).toList();
        assertThat(queue).hasSize(2).allSatisfy(task -> {
            assertThat(task.path("title").asString()).startsWith("native channel");
            assertThat(task.path("specText").asString()).isNotBlank();
            assertThat(task.path("tableLabel").asString()).isEqualTo(first.label());
        });

        String task = makeTask(first, 0);
        printed("KITCHEN_HOLD", step(task, "hold"), first, hotPrinter);
        printed("KITCHEN_FIRE", step(task, "fire"), first, hotPrinter);
        printed("URGE", step(task, "urge"), first, hotPrinter);
        urgedOnce(host.ok("GET", stores("/kitchen/tasks?stationNo=" + hot), null, staff).path("records")
                .valueStream().toList(), task);
        if (first.check() != null)
            urgedOnce(host.ok("POST", "/biz/x/food/check/line/list", Map.of("checkNo", first.check()), staff).path("lines")
                    .valueStream().flatMap(line -> line.path("tasks").valueStream()).toList(), task);
        printed("KITCHEN_VOID", step(makeTask(added, 0), "void"), first, coldPrinter);
        cookAt(hot);
    }

    /** 催过的那个任务是 1 次、就在刚刚；其余的 0 次、没有时间（TDD-餐饮看板标出催菜） */
    private static void urgedOnce(List<JsonNode> all, String urged) {
        assertThat(all).extracting(t -> t.path("taskNo").asString()).contains(urged);
        assertThat(all).allSatisfy(t -> {
            if (!urged.equals(t.path("taskNo").asString())) {
                assertThat(t.path("urgeCount").asInt(-1)).isZero();
                assertThat(t.path("lastUrgedAt").isNull()).isTrue();
                return;
            }
            assertThat(t.path("urgeCount").asInt()).isEqualTo(1);
            assertThat(Instant.parse(t.path("lastUrgedAt").asString()))
                    .isBetween(Instant.now().minusSeconds(120), Instant.now().plusSeconds(5));
        });
    }

    /** A4.2：一台设了沽清，点单屏、收银机、商家 App 两秒内都收到「菜单变了」，重新拉到的菜单已经卖不了 */
    @Test
    void soldOutReachesEveryDeviceWithinTwoSeconds() throws Exception {
        var devices = List.of(listen("WAITER_POS", device("ORDER_SCREEN")),
                listen("CASHIER_POS", device("OFFLINE_POS")), listen("MERCHANT_APP", null));
        for (var device : devices) assertThat(device.refresh(10_000)).as("连上先给一次全量").isTrue();

        assertThat(soldOut()).isFalse();
        long at = System.nanoTime();
        var rule = host.post(stores("/sales-restrictions"), Map.of("skuNo", menu.skuNo(), "mode", "SOLD_OUT",
                "reason", "native sold out"), staff, host.key());
        for (var device : devices)
            assertThat(device.refresh(2_000 - TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - at)))
                    .as(device.client() + " 两秒内收到").isTrue();
        assertThat(soldOut()).isTrue();

        host.post(stores("/sales-restrictions"), Map.of("skuNo", menu.skuNo(), "mode", "CLEAR", "restrictionNo",
                rule.path("restrictionNo").asString(), "version", rule.path("version").asLong(),
                "reason", "native back"), staff, host.key());
        for (var device : devices) assertThat(device.refresh(2_000)).as(device.client() + " 恢复供应").isTrue();
        assertThat(soldOut()).isFalse();
        for (var device : devices) device.body().close();
    }

    /** A4.2：一条规则都没设，出好菜也提醒服务员；没人领的由定时任务清掉。通用收件箱没开，走待播表 */
    @Test
    void readyDishRemindsTheWaiterWithoutAnyRuleAndUnclaimedOnesAreCleared() throws Exception {
        realtime.setEnabled(false);
        try {
            remindTheWaiter();
        } finally {
            realtime.setEnabled(true);
        }
    }

    private void remindTheWaiter() throws Exception {
        assertThat(host.post("/biz/x/food/notice-rule/get", Map.of(), staff, host.key())).isEmpty();
        String screen = device("ORDER_SCREEN");
        var order = order();
        inKitchen(order);
        ready(makeTask(order, 0));
        var notice = eventually("默认提醒", () -> claim(screen).stream()
                .filter(n -> n.path("text").asString().contains(order.label())).findFirst().orElse(null));
        assertThat(host.post("/biz/x/food/notice/acknowledge", Map.of("deliveryNo",
                notice.path("deliveryNo").asString(), "leaseToken", notice.path("leaseToken").asString(),
                "result", "PLAYED"), staff, host.key()).path("status").asString()).isEqualTo("DONE");

        ready(makeTask(order, 1));
        String mine = " FROM " + ind("fnb_notice_delivery") + " WHERE status='PENDING' AND text LIKE ?";
        long id = eventually("第二条提醒", () -> sql.queryForList("SELECT id" + mine, Long.class,
                "%" + order.label() + "%").stream().findFirst().orElse(null));
        sql.update("UPDATE " + ind("fnb_notice_delivery") + " SET expires_at=UTC_TIMESTAMP(3)-INTERVAL 1 SECOND"
                + " WHERE id=?", id);
        run("food-notice-expiry");
        assertThat(sql.queryForObject("SELECT status FROM " + ind("fnb_notice_delivery") + " WHERE id=?",
                String.class, id)).isEqualTo("EXPIRED");
        assertThat(claim(screen)).extracting(n -> n.path("text").asString())
                .noneMatch(text -> text.contains(order.label()));
        assertThat(inbox(order.label())).as("收件箱没开就不落").isEmpty();
    }

    /** 同上，通用收件箱开着：提醒只落收件箱，旧接口照样领、确认；过了时效的领不到 */
    @Test
    void readyDishReminderInTheInboxIsStillClaimedThroughTheOldEndpoint() throws Exception {
        String screen = device("ORDER_SCREEN");
        var order = order();
        inKitchen(order);
        ready(makeTask(order, 0));
        var notice = eventually("默认提醒", () -> claim(screen).stream()
                .filter(n -> n.path("text").asString().contains(order.label())).findFirst().orElse(null));
        assertThat(host.post("/biz/x/food/notice/acknowledge", Map.of("deliveryNo",
                notice.path("deliveryNo").asString(), "leaseToken", notice.path("leaseToken").asString(),
                "result", "PLAYED"), staff, host.key()).path("status").asString()).isEqualTo("DONE");
        assertThat(inbox(order.label())).containsExactly("ACKED");

        ready(makeTask(order, 1));
        eventually("第二条提醒", () -> inbox(order.label()).contains("PENDING") ? true : null);
        sql.update("UPDATE rt_inbox SET expires_at=occurred_at WHERE status='PENDING' AND payload LIKE ?",
                "%" + order.label() + "%");
        assertThat(claim(screen)).extracting(n -> n.path("text").asString())
                .noneMatch(text -> text.contains(order.label()));
        assertThat(sql.queryForObject("SELECT COUNT(*) FROM " + ind("fnb_notice_delivery") + " WHERE text LIKE ?",
                Long.class, "%" + order.label() + "%")).as("不再写待播表").isZero();
    }

    /** 收件箱里写着这张桌的提醒，各是什么状态 */
    private List<String> inbox(String label) {
        return sql.queryForList("SELECT status FROM rt_inbox WHERE biz_code='FOOD_REMINDER' AND payload LIKE ?"
                + " ORDER BY id", String.class, "%" + label + "%");
    }

    /** A5.1：受理超过一小时没进厨房，定时任务记成异常并提醒；店员补送后做得成，异常收掉 */
    @Test
    void orderStuckOutsideTheKitchenIsListedAndSentIn() throws Exception {
        kitchenDown = true;
        var order = order();
        assertThat(await("ACCEPTED", "SELECT status FROM " + ind("fnb_order_batch") + " WHERE batch_no=?",
                order.batch())).isEqualTo("ACCEPTED");
        sql.update("UPDATE " + ind("fnb_order_batch") + " SET accepted_at=accepted_at-INTERVAL 61 MINUTE"
                + " WHERE batch_no=?", order.batch());
        run("food-transaction-recovery");
        var row = single(exceptions(order, "OPEN"));
        assertThat(row.path("kind").asString()).isEqualTo("KITCHEN_OVERDUE");
        assertThat(row.path("items")).hasSize(2);
        String number = row.path("exceptionNo").asString();
        assertThat(eventually("异常提醒", () -> noticeText(number))).contains(order.label());

        kitchenDown = false;
        resolve(row, "SEND_KITCHEN", "native send");
        assertThat(dishesInKitchen(order.batch())).isEqualTo(2);
        assertThat(exceptions(order, "OPEN")).isEmpty();
        assertThat(single(exceptions(order, "HANDLED")).path("resolution").asString()).isEqualTo("SEND_KITCHEN");
    }

    /** A5.2：库存不够被明确拒绝，当场作废；补做任务和平台都不再往零售送，车还能改了再送 */
    @Test
    void refusedOrderIsNeverRetried() throws Exception {
        var stock = FoodInventoryService.get().sql();
        var before = stock.queryForList("SELECT id,on_hand FROM inv_stock_balance");
        String cart;
        String batch;
        try {
            stock.update("UPDATE inv_stock_balance SET on_hand=reserved");
            cart = openCart();
            var body = quoted(cart, placeArgs());
            var refused = host.request("POST", "/biz/x/food/batch/place", body, staff, host.key());
            assertThat(refused.path("code").asInt()).as(refused.toString()).isNotZero().isNotEqualTo(10500);
            batch = sql.queryForObject("SELECT batch_no FROM " + ind("fnb_order_batch") + " WHERE cart_no=?",
                    String.class, cart);
        } finally {
            for (var row : before)
                stock.update("UPDATE inv_stock_balance SET on_hand=? WHERE id=?", row.get("on_hand"), row.get("id"));
        }
        assertThat(batchStatus(batch)).isEqualTo("FAILED");
        run("food-transaction-recovery");
        assertThat(support("list", Map.of()).findValuesAsString("sourceNo")).doesNotContain(batch);
        assertThat(batchStatus(batch)).as("库存补上了也不会自己变成有效单").isEqualTo("FAILED");
        assertThat(sql.queryForObject("SELECT status FROM " + ind("fnb_check_cart") + " WHERE cart_no=?",
                String.class, cart)).isEqualTo("OPEN");
        assertThat(submit(cart, placeArgs()).path("batchNo").asString()).isNotBlank().isNotEqualTo(batch);
    }

    /** A5.2：登记的回应丢了，同一把键再送一次，拿到的凭证真能用，头一张作废 */
    @Test
    void retriedDeviceRegistrationGivesAUsableCredential() throws Exception {
        String device = "ND" + host.key().replace("-", "").substring(0, 12).toUpperCase(Locale.ROOT);
        var body = Map.of("deviceNo", device, "version", 0, "displayName", "native pad");
        String key = host.key();
        String lost = host.post("/biz/x/food/dining-device/register", body, staff, key).path("rawCredential").asString();
        String fresh = host.post("/biz/x/food/dining-device/register", body, staff, key).path("rawCredential").asString();
        assertThat(fresh).isNotBlank().isNotEqualTo(lost);
        assertThat(deviceSession(device, lost).path("code").asInt()).isNotZero();
        assertThat(deviceSession(device, fresh).path("code").asInt()).isZero();
    }

    /** A5.2：结果不明的单平台看得到。零售有这张单的，重试认回来、不能结束；零售没有的，可以结束 */
    @Test
    void platformRetriesOrEndsStuckOrders() throws Exception {
        String made = stuck(true);
        var source = Map.<String, Object>of("kind", "ORDER_BATCH", "sourceNo", made);
        var end = Map.<String, Object>of("kind", "ORDER_BATCH", "sourceNo", made, "reason", "native end");
        assertThat(support("list", Map.of()).findValuesAsString("sourceNo")).contains(made);
        assertThat(supportRaw("close", end).path("code").asInt()).as("零售有单，不能当没下成").isEqualTo(10409);
        assertThat(support("retry", source).path("status").asString()).isIn("BOUND", "ACCEPTED");
        assertThat(sql.queryForObject("SELECT COUNT(*) FROM " + ind("fnb_core_order_binding") + " WHERE batch_no=?",
                Long.class, made)).as("认回来的是原来那张").isEqualTo(1);

        String never = stuck(false);
        assertThat(support("close", Map.of("kind", "ORDER_BATCH", "sourceNo", never, "reason", "native end"))
                .path("status").asString()).isEqualTo("FAILED");
        assertThat(batchStatus(never)).isEqualTo("FAILED");
        assertThat(support("list", Map.of()).findValuesAsString("sourceNo")).doesNotContain(made, never);
    }

    /** 新开一张桌，建好车、点两份，还没送 */
    abstract String openCart() throws Exception;

    /** 送单时另带的参数，配 {@link #openCart()} 刚开的那张桌 */
    abstract Map<String, Object> placeArgs() throws Exception;

    /** 把这单换到 {@code to} 那张桌 */
    abstract void move(Order order, String to) throws Exception;

    /**
     * 叫起、换桌从手机打开自动列印起走到出票：分站规则照抄厨房单。一次叫起三道，两个出品站各一张、一道都不重复，
     * 先退的不印；换桌单写「旧桌 → 新桌」，只列还没上桌的，做好没端走的也在。
     */
    @Test
    void firedDishesAndMovedTablesReachThePhone() throws Exception {
        var phone = new Phone();
        String hotPhone = phone.printer("fire-hot", "192.168.1.60:9100");
        String coldPhone = phone.printer("fire-cold", "192.168.1.61:9100");
        var rules = List.of(printRule("pocket-st-" + hot, 100, hot, hotPhone),
                printRule("pocket-st-" + cold, 100, cold, coldPhone), printRule("pocket-default", 0, null, hotPhone));
        var fireRules = savedRules("KITCHEN_FIRE");
        var moveRules = savedRules("TABLE_TRANSFER");
        try {
            saveRules("KITCHEN_FIRE", rules);
            savePolicy("KITCHEN_FIRE", "KITCHEN_FIRED");
            saveRules("TABLE_TRANSFER", rules);
            savePolicy("TABLE_TRANSFER", "FOOD_TABLE_TRANSFERRED");

            cookAt(hot);
            var first = order();
            inKitchen(first);
            cookAt(cold);
            var added = addTo(first);
            inKitchen(added);
            var tasks = List.of(makeTask(first, 0), makeTask(first, 1), makeTask(added, 0), makeTask(added, 1));
            for (String task : tasks) step(task, "hold");
            step(tasks.get(3), "void");

            var picked = tasks.subList(0, 3).stream()
                    .map(task -> Map.of("taskNo", task, "version", host.taskVersion(task))).toList();
            String key = host.key();
            var fired = host.post("/biz/x/food/task/batch/fire", Map.of("tasks", picked), staff, key);
            assertThat(fired.path("events")).hasSize(3);
            assertThat(host.post("/biz/x/food/task/batch/fire", Map.of("tasks", picked), staff, key))
                    .as("网络断了重送是同一次").isEqualTo(fired);
            assertThat(host.request("POST", "/biz/x/food/task/batch/fire", Map.of("tasks", picked), staff, host.key())
                    .path("code").asInt()).as("已经叫起的不能再叫").isNotZero().isNotEqualTo(10500);
            assertThat(ticket(phone, hotPhone, "叫起單", first.label())).containsSubsequence("做 1", "做 1");
            assertThat(ticket(phone, coldPhone, "叫起單", first.label())).containsOnlyOnce("做 1");
            assertThat(jobs("KITCHEN_FIRE", first.label())).as("每个出品站一张").isEqualTo(2);

            // 第一道上桌了，第二道做好还没端走；换桌单只写第二道
            for (String dish : foodLines(first.batch())) cook(dish, first.batch());
            serve(first.batch(), foodLines(first.batch()).getFirst());
            String to = host.table(staff).path("tableNo").asString();
            move(first, to);
            String both = first.label() + " → " + tableLabel(to);
            assertThat(ticket(phone, hotPhone, "換桌單", both)).containsOnlyOnce("送 1");
            assertThat(ticket(phone, coldPhone, "換桌單", both)).containsOnlyOnce("送 1");
            assertThat(jobs("TABLE_TRANSFER", tableLabel(to))).isEqualTo(2);
            assertThat(jobs("KITCHEN_FIRE", first.label())).as("后面的事件也没有再补出叫起单").isEqualTo(2);
        } finally {
            saveRules("KITCHEN_FIRE", fireRules);
            if (moveRules != null) saveRules("TABLE_TRANSFER", moveRules);
            cookAt(hot);
        }
    }

    /** 这台领到的下一张票上的字：第一行是票种，最大的一行有桌号；印完回报，再领没有了 */
    String ticket(Phone phone, String printer, String kind, String place) throws Exception {
        var claimed = eventually("领到" + kind, () -> phone.claim(printer));
        var texts = claimed.path("layout").findValuesAsString("text").stream().filter(t -> !t.isBlank()).toList();
        assertThat(texts.getFirst()).startsWith(kind);
        assertThat(String.join("", texts).replace(" ", "")).contains(place.replace(" ", ""));
        assertThat(phone.confirm(claimed)).isEqualTo("ACK");
        assertThat(phone.claim(printer)).as("只有一张" + kind).isNull();
        return String.join("\n", texts);
    }

    long jobs(String scene, String label) {
        return sql.queryForObject("SELECT COUNT(*) FROM prn_job j JOIN prn_request r ON r.request_no=j.request_no"
                + " WHERE r.scene=? AND j.payload_snapshot LIKE ?", Long.class, scene, "%" + label + "%");
    }

    // ------------------------------------------------------------------ 列印主機手机与「廚房列印」页

    /** 一台当列印主機的手机：只用它真正会发的请求 */
    final class Phone {
        final String agentNo;
        final String credential;
        final long epoch;
        final List<Map<String, Object>> known = new ArrayList<>();
        private int events;

        Phone() throws Exception {
            var generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            var keys = generator.generateKeyPair();
            String open = Base64.getEncoder().encodeToString(keys.getPublic().getEncoded());
            agentNo = result(host.post("/biz/print/agents", Map.of("storeNo", STORE, "name", "native phone",
                    "platform", "ANDROID"), staff, host.key())).path("agentNo").asString();
            String code = unseal(result(host.post("/biz/print/agent/enrollments", Map.of("agentNo", agentNo,
                    "expectedRevision", 0, "clientPublicKey", open), staff, host.key()))
                    .path("sealedEnrollment").asString(), keys.getPrivate());
            credential = unseal(host.post("/device/print/v1/pair", Map.of("agentNo", agentNo, "enrollmentCode", code,
                    "clientPublicKey", open, "platform", "ANDROID", "softwareVersion", "native"), null, null)
                    .path("sealedCredential").asString(), keys.getPrivate());
            epoch = device("sessions", Map.of("softwareVersion", "native")).path("sessionEpoch").asLong();
        }

        JsonNode device(String path, Object body) throws Exception {
            return host.post("/device/print/v1/" + path, body, credential, null);
        }

        /** 先在心跳里报地址，再登记、启用 */
        String printer(String name, String address) throws Exception {
            String ref = name + "-" + agentNo;
            known.add(Map.of("physicalRegistrationRef", ref, "queueName", address));
            device("heartbeat", Map.of("sessionEpoch", epoch, "printers", List.of(), "localPendingCount", 0,
                    "discoveredPrinters", known));
            String no = result(host.post("/biz/print/printers", Map.of("storeNo", STORE, "name", name, "paperWidthMm", 80,
                    "connection", Map.of("type", "LOCAL", "adapterCode", "LOCAL_SYSTEM_QUEUE", "agentNo", agentNo,
                            "config", Map.of("queueName", address), "physicalRegistrationRef", ref,
                            "credentials", Map.of())), staff, host.key())).path("printerNo").asString();
            long revision = host.ok("GET", "/biz/print/printer?printerNo=" + no, null, staff).path("printer")
                    .path("revision").asLong();
            host.post("/biz/print/printer/status-changes", Map.of("printerNo", no, "expectedRevision", revision,
                    "status", "ACTIVE", "reason", "native"), staff, host.key());
            return no;
        }

        JsonNode claim(String printerNo) throws Exception {
            var got = device("claims", Map.of("sessionEpoch", epoch, "printerNos", List.of(printerNo), "maxJobs", 1,
                    "waitSeconds", 0)).path("attempts");
            return got.isEmpty() ? null : got.get(0);
        }

        String confirm(JsonNode ticket) throws Exception {
            String details = "{\"partialOutput\":false,\"queueTerminated\":true}";
            return device("attempts/" + ticket.path("attemptNo").asString() + "/result", Map.of("sessionEpoch", epoch,
                    "eventNo", agentNo + "-" + ++events, "sequence", events, "status", "CONFIRMED",
                    "evidenceLevel", "DEVICE_CONFIRMED", "occurredAt", Instant.now().toString(),
                    "details", Map.of("canonicalJson", details, "sha256", PrintHashes.sha256(details))))
                    .path("status").asString();
        }
    }

    private static String unseal(String sealed, PrivateKey key) throws Exception {
        var cipher = Cipher.getInstance("RSA/ECB/OAEPWithSHA-256AndMGF1Padding");
        cipher.init(Cipher.DECRYPT_MODE, key, new OAEPParameterSpec("SHA-256", "MGF1", MGF1ParameterSpec.SHA256,
                PSource.PSpecified.DEFAULT));
        return new String(cipher.doFinal(Base64.getDecoder().decode(sealed)), StandardCharsets.UTF_8);
    }

    /** 打印的写入都回「操作」，内容在 result 的 JSON 字串里 */
    private JsonNode result(JsonNode operation) {
        return json.readTree(operation.path("result").path("canonicalJson").asString());
    }

    private JsonNode routeHead(String scene) throws Exception {
        return host.ok("GET", "/biz/print/routes?storeNo=" + STORE + "&page=1&size=100", null, staff).path("records")
                .valueStream().filter(r -> scene.equals(r.path("scene").asString())).findFirst().orElse(null);
    }

    /** 生效中的规则；还没有路由回 null */
    JsonNode savedRules(String scene) throws Exception {
        var head = routeHead(scene);
        if (head == null) return null;
        return host.ok("GET", "/biz/print/route/versions?routeNo=" + head.path("routeNo").asString()
                + "&page=1&size=20", null, staff).path("records").valueStream()
                .filter(v -> v.path("versionNo").asInt() == head.path("currentVersionNo").asInt()).findFirst()
                .orElseThrow().path("rules");
    }

    static List<String> stationsOf(JsonNode rules) {
        return rules.findValues("all").stream().filter(all -> !all.isEmpty())
                .map(all -> all.get(0).path("value").asString()).toList();
    }

    /** 与 Pocket {@code RemotePrintSetupRepository.saveRules} 同样的三步 */
    void saveRules(String scene, Object rules) throws Exception {
        var head = routeHead(scene);
        String no = head != null ? head.path("routeNo").asString() : result(host.post("/biz/print/routes",
                Map.of("storeNo", STORE, "scene", scene), staff, host.key())).path("routeNo").asString();
        var version = result(host.post("/biz/print/route/versions", Map.of("routeNo", no, "expectedRevision",
                head == null ? 0 : head.path("revision").asLong(), "rules", rules), staff, host.key()));
        host.post("/biz/print/route/version/publish", Map.of("routeNo", no, "versionNo",
                version.path("versionNo").asInt(), "expectedRevision", version.path("revision").asLong(),
                "expectedRouteRevision", head == null ? 0 : head.path("currentRevision").asLong()), staff, host.key());
    }

    /** 与 Pocket {@code PrintRules} 同样的规则；{@code station} 空 = 预设 */
    static Map<String, Object> printRule(String key, int priority, String station, String printer) {
        var template = new HashMap<String, Object>(Map.of("mode", "SCENE_DEFAULT", "variantCode", "STANDARD_80"));
        template.put("templateNo", null);
        template.put("templateVersion", null);
        return Map.of("ruleKey", key, "priority", priority, "match", Map.of("all", station == null ? List.of()
                        : List.of(Map.of("field", "stationNo", "op", "EQ", "value", station))),
                "targets", List.of(Map.of("targetKey", "main", "printerNo", printer, "copies", 1, "required", true,
                        "templateSelection", template)));
    }

    /** 与 Pocket {@code PrintRules.policy} 的预设值相同 */
    void savePolicy(String scene, String trigger) throws Exception {
        savePolicy(scene, trigger, true);
    }

    void savePolicy(String scene, String trigger, boolean on) throws Exception {
        long revision = host.ok("GET", "/biz/print/scene-policies?storeNo=" + STORE, null, staff).valueStream()
                .filter(p -> scene.equals(p.path("scene").asString())).findFirst()
                .map(p -> p.path("revision").asLong()).orElse(0L);
        var policy = new HashMap<String, Object>(Map.of("enabled", on, "critical", false, "triggerTypes",
                List.of(trigger), "submitTimeoutSeconds", 15, "resultTimeoutSeconds", 120, "maxRetryCount", 5,
                "backlogAlertSeconds", 60, "staleAfterSeconds", 600, "notificationPolicy", Map.of("onBatchResolved",
                        true, "onIncident", true, "recipientRoleKeys", List.of("STORE_MANAGER"), "channels",
                        List.of("IN_APP")), "outputOptions", Map.of("pdfEnabled", true, "pdfProfile",
                        "ORIGINAL_ROLL")));
        policy.put("fallbackPrinterNo", null);
        // 进程不是 UTC 时存的策略，之后的单照样要自动出
        var zone = TimeZone.getDefault();
        TimeZone.setDefault(TimeZone.getTimeZone("Asia/Taipei"));
        try {
            host.post("/biz/print/scene-policy/update", Map.of("storeNo", STORE, "scene", scene, "expectedRevision",
                    revision, "policy", policy), staff, host.key());
        } finally {
            TimeZone.setDefault(zone);
        }
    }

    // ------------------------------------------------------------------ 共用动作

    static String stores(String path) {
        return "/biz/x/food/stores/" + STORE + path;
    }

    String tableLabel(String tableNo) {
        return sql.queryForObject("SELECT code FROM " + ind("fnb_table") + " WHERE table_no=?", String.class, tableNo);
    }

    private String batchStatus(String batch) {
        return sql.queryForObject("SELECT status FROM " + ind("fnb_order_batch") + " WHERE batch_no=?", String.class,
                batch);
    }

    /** 送单时零售没回话：{@code made} 是零售其实做成了只丢了回应，否则是零售根本没收到。已经过了十一分钟 */
    private String stuck(boolean made) throws Exception {
        String cart = openCart();
        var body = quoted(cart, placeArgs());
        doAnswer(call -> {
            if (made) call.callRealMethod();
            throw new IllegalStateException("response lost");
        }).when(retail).placeForService(any(), any(), any(), anyBoolean());
        assertThat(host.request("POST", "/biz/x/food/batch/place", body, staff, host.key()).path("code").asInt())
                .isEqualTo(10500);
        doCallRealMethod().when(retail).placeForService(any(), any(), any(), anyBoolean());
        String batch = sql.queryForObject("SELECT batch_no FROM " + ind("fnb_order_batch") + " WHERE cart_no=?",
                String.class, cart);
        assertThat(batchStatus(batch)).isEqualTo("UNKNOWN");
        sql.update("UPDATE " + ind("fnb_order_batch") + " SET created_at=created_at-INTERVAL 11 MINUTE,"
                + "next_recovery_at=UTC_TIMESTAMP(3)-INTERVAL 1 SECOND WHERE batch_no=?", batch);
        return batch;
    }

    private JsonNode support(String action, Map<String, Object> body) throws Exception {
        var result = supportRaw(action, body);
        assertThat(result.path("code").asInt()).as(result.toString()).isZero();
        return result.path("data");
    }

    private JsonNode supportRaw(String action, Map<String, Object> body) throws Exception {
        String ops = tokens.issue(TokenStore.SessionData.of(LoginUser
                .operator("NATIVE-OPS", "native ops", List.of("SUPER_ADMIN"), List.of("*"))));
        var full = new HashMap<String, Object>(Map.of("entityNo", "M0001", "storeNo", STORE));
        full.putAll(body);
        return host.request("POST", "/ops/x/food/support/" + action, full, ops, host.key());
    }

    private JsonNode deviceSession(String device, String credential) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/mp/x/food/dining-device-session/create"))
                .timeout(Duration.ofSeconds(45)).header("Content-Type", "application/json")
                .header("Idempotency-Key", host.key()).header("X-Food-Device", device)
                .header("X-Food-Device-Credential", credential)
                .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(
                        Map.of("storeNo", STORE, "lifetimeSeconds", 600)))).build();
        return json.readTree(HTTP.send(request, HttpResponse.BodyHandlers.ofString()).body());
    }

    void inKitchen(Order order) throws Exception {
        eventually("进厨房", () -> dishesInKitchen(order.batch()) == 2 ? true : null);
    }

    String makeTask(Order order, int dish) {
        return sql.queryForObject("SELECT MIN(task_no) FROM " + ind("fnb_kitchen_task")
                + " WHERE food_line_no=? AND task_role='MAKE'", String.class, foodLines(order.batch()).get(dish));
    }

    String step(String task, String action) throws Exception {
        return host.post("/biz/x/food/tasks/" + task + ":" + action, Map.of("version", host.taskVersion(task),
                "qty", 1, "reason", "native " + action), staff, host.key()).path("eventNo").asString();
    }

    private void ready(String task) throws Exception {
        step(task, "start");
        step(task, "ready");
    }

    List<JsonNode> exceptions(Order order, String status) throws Exception {
        return host.post("/biz/x/food/order-exception/list", Map.of("batchNo", order.batch(), "status", status),
                staff, host.key()).path("records").valueStream().toList();
    }

    static JsonNode single(List<JsonNode> rows) {
        assertThat(rows).hasSize(1);
        return rows.getFirst();
    }

    JsonNode resolve(JsonNode row, String action, String reason) throws Exception {
        return host.post("/biz/x/food/order-exception/resolve", Map.of("exceptionNo",
                row.path("exceptionNo").asString(), "version", row.path("version").asLong(), "action", action,
                "reason", reason), staff, host.key());
    }

    /** 这个异常的提醒；收件箱里的通知号按来源取哈希 */
    String noticeText(String exceptionNo) {
        return sql.queryForList("SELECT payload FROM rt_inbox WHERE notice_id LIKE ?", String.class, "FN:"
                + FoodCommandFingerprint.hash("FOOD_ORDER_EXCEPTION:" + exceptionNo).substring(0, 32) + ":%")
                .stream().findFirst().map(payload -> json.readTree(payload).path("text").asString()).orElse(null);
    }

    void run(String job) {
        var handler = context.getBeansOfType(JobHandler.class).values().stream()
                .filter(each -> job.equals(each.name())).findFirst().orElseThrow();
        handler.run(new JobInvocation("base-" + job, TriggerType.MANUAL, LocalDate.now(ZoneOffset.UTC), Map.of()));
    }

    interface Attempt<T> {
        T get() throws Exception;
    }

    /** 发件箱自己在投：等到有结果为止，最多 15 秒 */
    static <T> T eventually(String what, Attempt<T> attempt) throws Exception {
        for (int i = 0; i < 150; i++) {
            T found = attempt.get();
            if (found != null) return found;
            Thread.sleep(100);
        }
        throw new AssertionError("15 秒内没有等到：" + what);
    }

    private JsonNode dishRoute() throws Exception {
        return host.ok("GET", stores("/sku-routes/" + menu.skuNo()), null, staff);
    }

    private void publishStation(String no) throws Exception {
        long version = host.ok("GET", stores("/stations?page=1&size=100"), null, staff).path("records").valueStream()
                .filter(s -> no.equals(s.path("configNo").asString())).findFirst().orElseThrow()
                .path("version").asLong();
        host.post(stores("/stations/" + no + ":publish"), Map.of("version", version, "effectiveAt",
                Instant.now().minusSeconds(1).truncatedTo(ChronoUnit.MILLIS).toString()), staff, host.key());
    }

    /** 把这道菜改到这个出品站做；分单跟着出品站一起发布才生效 */
    void cookAt(String station) throws Exception {
        var now = dishRoute();
        var next = now.path("routes").valueStream().map(r -> Map.of("taskRole", r.path("taskRole").asString(),
                "stationNo", "MAKE".equals(r.path("taskRole").asString()) ? station
                        : r.path("stationNo").asString())).toList();
        host.ok("PUT", stores("/sku-routes/" + menu.skuNo()), Map.of("version", now.path("version").asLong(),
                "routes", next), staff);
        for (String no : List.of(hot, cold)) publishStation(no);
        host.awaitCapabilityWindow();
    }

    private List<JsonNode> claim(String device) throws Exception {
        return host.post("/biz/x/food/notice/claim", Map.of("deviceNo", device), staff, host.key())
                .valueStream().toList();
    }

    private String device(String type) throws Exception {
        return host.post("/biz/x/food/devices", Map.of("deviceType", type, "displayName", "native " + type), staff,
                host.key()).path("deviceNo").asString();
    }

    private boolean soldOut() throws Exception {
        var items = host.ok("GET", stores("/catalog?orderSource=POS&fulfillment=DINE_IN"), null, staff).path("items");
        var sku = items.valueStream().flatMap(item -> item.path("skus").valueStream())
                .filter(each -> menu.skuNo().equals(each.path("skuNo").asString())).findFirst().orElseThrow();
        return sku.path("restricted").asBoolean();
    }

    // ------------------------------------------------------------------ 实时通知

    private record Stream(String client, java.io.InputStream body, LinkedBlockingQueue<String> events) {
        /** 等一条「菜单变了」 */
        boolean refresh(long millis) throws InterruptedException {
            return events.poll(Math.max(0, millis), TimeUnit.MILLISECONDS) != null;
        }
    }

    private Stream listen(String client, String device) throws Exception {
        var body = new HashMap<String, Object>(Map.of("clientCode", client, "bizCodes", List.of("FOOD_MENU")));
        if (device != null) body.put("deviceNo", device);
        var response = HTTP.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/biz/realtime/stream"))
                .header("Authorization", "Bearer " + staff).header("X-Store-No", STORE)
                .header("Content-Type", "application/json").header("Accept", "text/event-stream")
                .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body))).build(),
                HttpResponse.BodyHandlers.ofInputStream());
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.headers().firstValue("Content-Type").orElse("")).startsWith("text/event-stream");
        var events = new LinkedBlockingQueue<String>();
        Thread.ofVirtual().start(() -> {
            try (var lines = new java.io.BufferedReader(new java.io.InputStreamReader(response.body()))) {
                for (String line = lines.readLine(); line != null; line = lines.readLine())
                    if (line.startsWith("data:") && line.contains("\"biz\":\"FOOD_MENU\"")) events.add(line);
            } catch (java.io.IOException closed) {
                // 用例结束时关连接
            }
        });
        return new Stream(client, response.body(), events);
    }

    // ------------------------------------------------------------------ 打印

    /** 这份单只有一张打印任务，分到 {@code printer}，单上有桌号 */
    private void printed(String scene, String source, Order order, String printer) throws Exception {
        Supplier<List<Map<String, Object>>> jobs = () -> sql.queryForList("SELECT j.printer_no,"
                + "j.payload_snapshot FROM prn_job j JOIN prn_request r ON r.request_no=j.request_no"
                + " JOIN " + ind("fnb_print_fact") + " f ON f.print_fact_no=r.biz_no"
                + " WHERE r.scene=? AND f.source_no=?", scene, source);
        eventually(scene + " 打印任务", () -> jobs.get().isEmpty() ? null : true);
        var rows = jobs.get();
        assertThat(rows).as(scene).hasSize(1);
        assertThat(rows.getFirst().get("printer_no")).as(scene + " 分到的打印机").isEqualTo(printer);
        assertThat(json.readTree(rows.getFirst().get("payload_snapshot").toString()).findValuesAsString("tableLabel"))
                .as(scene + " 桌号").contains(order.label());
    }

    private PrintActor actor(String key) {
        return new PrintActor("MAIN", "M0001", STORE, "MERCHANT", "SF-M0001",
                STORE + ":" + key, Set.of("biz:print:read", "biz:print:submit", "biz:print:device",
                "biz:print:config", "biz:print:resolve"));
    }

    String printer(String name) {
        var devices = context.getBean(PrintDeviceService.class);
        String no = devices.createPrinter(new CreatePrinterReq(STORE,
                name, 80, new Connection("CLOUD",
                PaymentInvoicePrintEndToEndTest.E2eCloud.CODE, "native", "SN-" + name, null, Map.of(), null,
                Map.of("user", "native", "ukey", "native-test-key"))), actor("printer-" + name)).targetNo();
        devices.changeStatus(no, new ChangeStatusReq(
                devices.getPrinter(no, actor("read")).printer().revision(), "ACTIVE", "native"), actor("on-" + name));
        return no;
    }

    /** 这种单一律到 {@code printer} */
    void routeAll(String scene, String printer) {
        route(scene, List.of(rule("default", 0, List.of(), printer)));
    }

    private void routeByStation(String scene, String hotStation) {
        route(scene, List.of(
                rule("hot", 20, List.of(new RouteCondition("stationNo", "EQ", hotStation)), hotPrinter),
                rule("cold", 10, List.of(new RouteCondition("stationNo", "EQ", cold)), coldPrinter),
                rule("default", 0, List.of(), fallbackPrinter)));
    }

    private void route(String scene, List<RouteRule> rules) {
        var routes = context.getBean(PrintRouteService.class);
        String route = routes.createRoute(new CreateRouteReq(STORE, scene), actor("route-" + scene)).targetNo();
        routes.createRouteVersion(route, new CreateRouteVersionReq(0L, rules), actor("version-" + scene));
        routes.publishRoute(route, 1, new PublishRouteReq(1L, 0L), actor("publish-" + scene));
        var triggers = new HashSet<String>();
        context.getBean(PrintSceneRegistry.class).require(scene).definition()
                .path("triggers").forEach(t -> triggers.add(t.asString()));
        context.getBean(PrintScenePolicyService.class).saveScenePolicy(scene,
                new SaveScenePolicyReq(STORE, 0L, new Policy(true, false, triggers, null, 15, 120, 3, 60, 600,
                        Map.of("onIncident", true, "onBatchResolved", false, "channels", List.of("IN_APP"),
                                "recipientRoleKeys", List.of("MANAGER")),
                        new PrintOutputOptions(false,
                                PdfOutputProfile.ORIGINAL_ROLL))),
                actor("policy-" + scene));
    }

    private static RouteRule rule(String key, int priority, List<RouteCondition> when, String printer) {
        return new RouteRule(key, priority, new RoutePredicate(when), List.of(new RouteTarget("main", printer, 1, true,
                new TemplateSelection(
                        TemplateSelectionMode.SCENE_DEFAULT, "STANDARD_80", null, null))));
    }
}
