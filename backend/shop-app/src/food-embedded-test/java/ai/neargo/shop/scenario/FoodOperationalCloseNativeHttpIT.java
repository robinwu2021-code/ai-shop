package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.auth.TokenStore;
import ai.neargo.shop.common.pricing.PricingSnapshotHash;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/** Native ended-day work review. No payment execution or financial completion is implied. */
@Import(FoodNativeHost.class)
@TestPropertySource(
        properties = {
            "shop.seed.enabled=true", "shop.merchant.default-market=TW", "shop.food.business-close.enabled=true",
            "shop.food.operation-cases.enabled=true", "shop.inventory.stock-authority=INVENTORY",
            "shop.services.internal-token=food-native-only",
            "shop.outbox.sources.platform.mode=UNIFIED"
        })
class FoodOperationalCloseNativeHttpIT extends FoodEmbeddedStartupIT {
    @DynamicPropertySource
    static void inventoryService(DynamicPropertyRegistry registry) {
        FoodInventoryService.bind(registry);
    }

    @LocalServerPort int port;
    @Autowired TokenStore tokens;
    @Autowired ObjectMapper json;
    static final String STORE = "ST-M0001";
    final HttpClient client = HttpClient.newHttpClient();

    String key() {
        return UUID.randomUUID().toString();
    }

    String token(String account) {
        return tokens.issue(
                TokenStore.SessionData.of(LoginUser.merchant(account, "native close reviewer")));
    }

    JsonNode call(String method, String path, Object body, String token, String key)
            throws Exception {
        var request =
                HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                        .timeout(Duration.ofSeconds(30))
                        .header("Authorization", "Bearer " + token)
                        .header("X-Store-No", STORE)
                        .header("Content-Type", "application/json");
        if (key != null) request.header("Idempotency-Key", key);
        request.method(
                method,
                body == null
                        ? HttpRequest.BodyPublishers.noBody()
                        : HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)));
        var response = client.send(request.build(), HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        return json.readTree(response.body());
    }

    JsonNode post(String path, Object body, String token, String key) throws Exception {
        var result = call("POST", path, body, token, key);
        assertThat(result.path("code").asInt()).as(result.toString()).isZero();
        return result.path("data");
    }

    JsonNode get(String path, String token) throws Exception {
        var result = call("GET", path, null, token, null);
        assertThat(result.path("code").asInt()).as(result.toString()).isZero();
        return result.path("data");
    }

    @Test
    void endedDayRequiresDualActorCarryAndPreservesUnresolvedWorkIntoNextDay() throws Exception {
        String owner = token("SF-M0001");
        if (sql.queryForObject(
                        "SELECT COUNT(*) FROM " + ind("ind_store_policy") + " WHERE store_no=?",
                        Integer.class,
                        STORE)
                == 0)
            post(
                    "/biz/x/food/store-policy/create",
                    Map.of(
                            "timezone",
                            "UTC",
                            "cutoverMinute",
                            240,
                            "effectiveFrom",
                            Instant.now()
                                    .minus(7, ChronoUnit.DAYS)
                                    .truncatedTo(ChronoUnit.MILLIS)
                                    .toString(),
                            "payPolicy",
                            "POSTPAY",
                            "capabilities",
                            List.of(),
                            "version",
                            0),
                    owner,
                    key());
        var staff =
                post(
                        "/biz/staff",
                        Map.of(
                                "loginPhone",
                                "13900009901",
                                "displayName",
                                "native independent reviewer"),
                        owner,
                        key());
        String reviewerNo = staff.path("mchAccountNo").asString();
        assertThat(reviewerNo).isNotBlank();
        var role =
                post(
                        "/biz/roles",
                        Map.of(
                                "name",
                                "NF_" + key().substring(0, 6),
                                "perms",
                                List.of("biz:finance", "biz:order:view")),
                        owner,
                        key());
        post(
                "/biz/staff/store",
                Map.of("mchAccountNo", reviewerNo, "storeNo", STORE, "role", role.path("roleCode").asString(), "granted", true),
                owner,
                key());
        String reviewer = token(reviewerNo);
        var date = LocalDate.now(ZoneOffset.UTC).minusDays(3);
        var nextDate = date.plusDays(1);
        var day = post("/biz/x/food/business-day/open", Map.of("businessDate", date.toString()), owner, key());
        var next = post("/biz/x/food/business-day/open", Map.of("businessDate", nextDate.toString()), owner, key());
        String source = "NC" + key().replace("-", "").substring(0, 20),
                hash = PricingSnapshotHash.of(source);
        // Historical local pending-work fixture; source owner recovery is outside this scenario.
        var occurred = date.atTime(12, 0);
        sql.update(
                "INSERT INTO"
                    + " fnb_operation_case(entity_no,store_no,case_no,source_kind,source_no,active_source,owner_no,status,source_hash,reason,created_at,created_by,updated_at,updated_by)"
                    + " VALUES(?,?,?,'PRINT_JOB',?,?,?,'OPEN',?,'historical unconfirmed"
                    + " print',?,'SF-M0001',?,'SF-M0001')",
                "M0001",
                STORE,
                source,
                source,
                hash,
                "SF-M0001",
                hash,
                occurred,
                occurred);
        var close =
                post(
                        "/biz/x/food/business-day/close/preview",
                        Map.of("businessDate", date.toString(), "currency", "CNY"),
                        owner,
                        key());
        var sign =
                Map.of(
                        "closeNo",
                        close.path("closeNo").asString(),
                        "snapshotHash",
                        close.path("snapshotHash").asString());
        assertThat(
                        call("POST", "/biz/x/food/business-day/close/confirm", sign, reviewer, key())
                                .path("code")
                                .asInt())
                .isEqualTo(80121);
        var issues =
                post(
                        "/biz/x/food/business-day/exception/list",
                        Map.of("closeNo", close.path("closeNo").asString()),
                        owner,
                        key());
        assertThat(issues).hasSize(1);
        var issue = issues.get(0);
        assertThat(issue.path("kind").asString()).isEqualTo("SYNC");
        String propose = "/biz/x/food/business-day/carry/create", approvePath = "/biz/x/food/business-day/carry/approve";
        String proposalKey = key();
        var proposal =
                Map.of(
                        "closeNo",
                        close.path("closeNo").asString(),
                        "exceptionNo",
                        issue.path("exceptionNo").asString(),
                        "version",
                        issue.path("version").asLong(),
                        "ownerNo",
                        reviewerNo,
                        "nextDayNo",
                        next.path("dayNo").asString(),
                        "reason",
                        "native follow-up responsibility");
        var owners = post("/biz/x/food/business-day/carry-owner/list", Map.of(), reviewer, null);
        assertThat(owners.valueStream().map(one -> one.path("staffNo").asString())).contains(reviewerNo);
        assertThat(owners.valueStream().filter(one -> reviewerNo.equals(one.path("staffNo").asString())))
                .allSatisfy(one -> assertThat(one.path("name").asString()).isEqualTo("native independent reviewer"));
        var stranger = new HashMap<String, Object>(proposal);
        stranger.put("ownerNo", "NOT-A-STAFF");
        assertThat(call("POST", propose, stranger, owner, key()).path("code").asInt()).isEqualTo(80150);
        var assigned = post(propose, proposal, owner, proposalKey);
        assertThat(assigned.path("ownerName").asString()).isEqualTo("native independent reviewer");
        assertThat(assigned.path("proposedByName").asString()).isNotBlank();
        // 另一位主管用自己的手机预览，看到的是同一份，里面有等他同意的那条
        var theirs = post("/biz/x/food/business-day/close/preview",
                Map.of("businessDate", date.toString(), "currency", "CNY"), reviewer, key());
        assertThat(theirs).isEqualTo(close);
        var waiting = post("/biz/x/food/business-day/exception/list",
                Map.of("closeNo", theirs.path("closeNo").asString()), reviewer, null);
        assertThat(waiting).hasSize(1);
        assertThat(waiting.get(0)).isEqualTo(assigned);
        assertThat(post(propose, proposal, owner, proposalKey))
                .isEqualTo(assigned);
        var approve = Map.of("closeNo", close.path("closeNo").asString(), "exceptionNo",
                issue.path("exceptionNo").asString(), "version", assigned.path("version").asLong());
        assertThat(
                        call("POST", approvePath, approve, owner, key())
                                .path("code")
                                .asInt())
                .isEqualTo(80149);
        // 同意之前这天又多了一件：另建一份，提案带过去；旧的那份不再收
        String late = pending(date);
        close = post("/biz/x/food/business-day/close/preview",
                Map.of("businessDate", date.toString(), "currency", "CNY"), reviewer, key());
        assertThat(close.path("closeNo")).isNotEqualTo(theirs.path("closeNo"));
        assertThat(call("POST", approvePath, approve, reviewer, key()).path("code").asInt()).isEqualTo(80123);
        sql.update("UPDATE fnb_operation_case SET status='RESOLVED',active_source=NULL,resolution_hash=source_hash,"
                + "resolution_reason='native' WHERE case_no=?", late);
        close = post("/biz/x/food/business-day/close/preview",
                Map.of("businessDate", date.toString(), "currency", "CNY"), owner, key());
        issue = item(close.path("closeNo").asString(), source, reviewer);
        assertThat(issue.path("status").asString()).isEqualTo("ASSIGNED");
        assertThat(issue.path("proposedBy")).isEqualTo(assigned.path("proposedBy"));
        assertThat(issue.path("ownerName")).isEqualTo(assigned.path("ownerName"));
        approve = Map.of("closeNo", close.path("closeNo").asString(), "exceptionNo",
                issue.path("exceptionNo").asString(), "version", issue.path("version").asLong());
        sign = Map.of("closeNo", close.path("closeNo").asString(), "snapshotHash",
                close.path("snapshotHash").asString());
        String approvalKey = key();
        var carried = post(approvePath, approve, reviewer, approvalKey);
        assertThat(carried.path("status").asString()).isEqualTo("CARRIED");
        assertThat(carried.path("approvedByName").asString()).isEqualTo("native independent reviewer");
        assertThat(post(approvePath, approve, reviewer, approvalKey))
                .isEqualTo(carried);
        String signKey = key();
        var signed = post("/biz/x/food/business-day/close/confirm", sign, reviewer, signKey);
        assertThat(signed.path("status").asString()).isEqualTo("SIGNED");
        assertThat(signed.path("report")).isEqualTo(close.path("report"));
        assertThat(signed.path("snapshotHash")).isEqualTo(close.path("snapshotHash"));
        assertThat(post("/biz/x/food/business-day/close/confirm", sign, reviewer, signKey)).isEqualTo(signed);
        assertThat(signed.path("report").path("issues")).hasSize(1);
        assertThat(signed.path("signedByName").asString()).isEqualTo("native independent reviewer");
        assertThat(post("/biz/x/food/business-day/close/get", Map.of("closeNo", signed.path("closeNo").asString()),
                        reviewer, key())).isEqualTo(signed);
        var closing = post("/biz/x/food/business-day/report/get",
                        Map.of("businessDate", date.toString(), "currency", "CNY"), owner, key()).path("closing");
        assertThat(closing.path("dayStatus").asString()).isEqualTo("CLOSED");
        assertThat(closing.path("currencies")).hasSize(1);
        assertThat(closing.path("currencies").get(0).path("signed").asBoolean()).isTrue();
        assertThat(closing.path("currencies").get(0).path("closeNo")).isEqualTo(signed.path("closeNo"));
        assertThat(closing.path("currencies").get(0).path("signedAt")).isEqualTo(signed.path("signedAt"));
        var nextReport =
                post(
                        "/biz/x/food/business-day/report/get",
                        Map.of("businessDate", nextDate.toString(), "currency", "CNY"),
                        owner,
                        key());
        assertThat(nextReport.path("issues").toString())
                .contains(issue.path("exceptionNo").asString());
        assertThat(
                        sql.queryForObject(
                                "SELECT status FROM fnb_operation_case WHERE case_no=?",
                                String.class,
                                source))
                .isEqualTo("OPEN");
        assertThat(
                        sql.queryForObject(
                                "SELECT status FROM " + ind("fnb_business_day") + " WHERE day_no=?",
                                String.class,
                                day.path("dayNo").asString()))
                .isEqualTo("CLOSED");
        assertThat(
                        sql.queryForObject(
                                "SELECT COUNT(*) FROM " + ind("fnb_close_exception") + " WHERE exception_no=? AND"
                                        + " status='CARRIED' AND approved_by=? AND owner_no=? AND next_day_no=?",
                                Integer.class,
                                issue.path("exceptionNo").asString(),
                                reviewerNo,
                                reviewerNo,
                                next.path("dayNo").asString()))
                .isEqualTo(1);
    }

    private void policy(String owner) throws Exception {
        if (sql.queryForObject("SELECT COUNT(*) FROM " + ind("ind_store_policy") + " WHERE store_no=?",
                Integer.class, STORE) > 0) return;
        post("/biz/x/food/store-policy/create", Map.of("timezone", "UTC", "cutoverMinute", 240,
                "effectiveFrom", Instant.now().minus(7, ChronoUnit.DAYS).truncatedTo(ChronoUnit.MILLIS).toString(),
                "payPolicy", "POSTPAY", "capabilities", List.of(), "version", 0), owner, key());
    }

    private String staff(String owner, String phone, String name, String... perms) throws Exception {
        String account = post("/biz/staff", Map.of("loginPhone", phone, "displayName", name), owner, key())
                .path("mchAccountNo").asString();
        String role = post("/biz/roles", Map.of("name", "NF_" + key().substring(0, 6), "perms", List.of(perms)),
                owner, key()).path("roleCode").asString();
        post("/biz/staff/store", Map.of("mchAccountNo", account, "storeNo", STORE, "role", role, "granted", true),
                owner, key());
        return account;
    }

    /** 几台手机同时预览：开过营业日的都拿到同一份；没开过的可能有人要重试，但都只留一份 */
    @Test
    void previewingAtTheSameTimeLeavesOneClose() throws Exception {
        String owner = token("SF-M0001");
        policy(owner);
        String base = "/biz/x/food/business-day/";
        for (int round = 0; round < 6; round++) {
            boolean opened = round % 2 == 0;
            String date = LocalDate.now(ZoneOffset.UTC).minusDays(20 + round).toString();
            if (opened) post(base + "open", Map.of("businessDate", date), owner, key());
            var body = Map.of("businessDate", date, "currency", "CNY");
            var gate = new CyclicBarrier(4);
            var answers = new ArrayList<JsonNode>();
            try (var pool = Executors.newFixedThreadPool(4)) {
                var calls = new ArrayList<Future<JsonNode>>();
                for (int i = 0; i < 4; i++)
                    calls.add(pool.submit(() -> {
                        gate.await();
                        return call("POST", base + "close/preview", body, owner, key());
                    }));
                for (var one : calls) answers.add(one.get());
            }
            var codes = answers.stream().map(one -> one.path("code").asInt()).toList();
            if (opened) assertThat(codes).as(answers.toString()).containsOnly(0);
            else assertThat(codes).as(answers.toString()).contains(0).isSubsetOf(0, 10409);
            String closeNo = post(base + "close/preview", body, owner, key()).path("closeNo").asString();
            assertThat(answers.stream().filter(one -> one.path("code").asInt() == 0)
                    .map(one -> one.path("data").path("closeNo").asString())).containsOnly(closeNo);
            assertThat(sql.queryForObject("SELECT COUNT(*) FROM " + ind("fnb_close_run") + " r JOIN "
                    + ind("fnb_business_day") + " d ON d.day_no=r.day_no WHERE d.store_no=? AND d.business_date=?",
                    Integer.class, STORE, date)).isEqualTo(1);
        }
    }

    private String pending(LocalDate date) {
        String source = "NC" + key().replace("-", "").substring(0, 20), hash = PricingSnapshotHash.of(source);
        var at = date.atTime(12, 0);
        sql.update("INSERT INTO fnb_operation_case(entity_no,store_no,case_no,source_kind,source_no,active_source,"
                + "owner_no,status,source_hash,reason,created_at,created_by,updated_at,updated_by)"
                + " VALUES('M0001',?,?,'PRINT_JOB',?,?,'SF-M0001','OPEN',?,'native pending',?,'SF-M0001',?,'SF-M0001')",
                STORE, source, source, hash, hash, at, at);
        return source;
    }

    private JsonNode item(String closeNo, String source, String token) throws Exception {
        return post("/biz/x/food/business-day/exception/list", Map.of("closeNo", closeNo), token, null).valueStream()
                .filter(row -> source.equals(row.path("sourceRef").asString())).findFirst().orElseThrow();
    }

    /** 一台手机在旧单上提出，另一台正好重新预览：提成了就一定在新单上，没提成就明说，不会不见 */
    @Test
    void aProposalMadeWhileTheDayChangesIsNeverLost() throws Exception {
        String owner = token("SF-M0001");
        policy(owner);
        String base = "/biz/x/food/business-day/";
        String manager = staff(owner, "13900009921", "native closer", "biz:store", "biz:order:view");
        for (int round = 0; round < 8; round++) {
            var date = LocalDate.now(ZoneOffset.UTC).minusDays(60 - round * 2);
            var body = Map.of("businessDate", date.toString(), "currency", "CNY");
            String next = post(base + "open", Map.of("businessDate", date.plusDays(1).toString()), owner, key())
                    .path("dayNo").asString();
            String source = pending(date);
            String old = post(base + "close/preview", body, owner, key()).path("closeNo").asString();
            var row = item(old, source, owner);
            var proposal = Map.of("closeNo", old, "exceptionNo", row.path("exceptionNo").asString(),
                    "version", row.path("version").asLong(), "ownerNo", manager, "nextDayNo", next, "reason", "native");
            pending(date);
            var gate = new CyclicBarrier(2);
            JsonNode proposed;
            try (var pool = Executors.newFixedThreadPool(2)) {
                var propose = pool.submit(() -> {
                    gate.await();
                    return call("POST", base + "carry/create", proposal, owner, key());
                });
                var preview = pool.submit(() -> {
                    gate.await();
                    return call("POST", base + "close/preview", body, token(manager), key());
                });
                proposed = propose.get();
                assertThat(preview.get().path("code").asInt()).isIn(0, 10409);
            }
            String renewed = post(base + "close/preview", body, owner, key()).path("closeNo").asString();
            assertThat(renewed).isNotEqualTo(old);
            var kept = item(renewed, source, owner);
            if (proposed.path("code").asInt() == 0) {
                assertThat(kept.path("status").asString()).isEqualTo("ASSIGNED");
                assertThat(kept.path("ownerName").asString()).isEqualTo("native closer");
            } else {
                assertThat(proposed.path("code").asInt()).as(proposed.toString()).isIn(80123, 10409);
                assertThat(kept.path("status").asString()).isEqualTo("OPEN");
                assertThat(call("POST", base + "carry/create", proposal, owner, key()).path("code").asInt())
                        .isEqualTo(80123);
            }
        }
    }

    /** 关帐后补记：老板提，从真的有日结权限的店员里选同意人；选自己、选没权限的人都不行 */
    @Test
    void lateEntryNeedsAnotherManagerChosenFromTheRealStaff() throws Exception {
        String owner = token("SF-M0001");
        policy(owner);
        String manager = staff(owner, "13900009911", "native manager", "biz:store", "biz:order:view");
        String clerk = staff(owner, "13900009912", "native clerk", "biz:order:view");
        String base = "/biz/x/food/business-day/";
        var date = LocalDate.now(ZoneOffset.UTC).minusDays(5);
        post("/biz/x/food/business-day/open", Map.of("businessDate", date.toString()), owner, key());
        var close = post(base + "close/preview", Map.of("businessDate", date.toString(), "currency", "CNY"), owner,
                key());
        String closeNo = close.path("closeNo").asString();
        post(base + "close/confirm", Map.of("closeNo", closeNo, "snapshotHash", close.path("snapshotHash").asString()),
                owner, key());
        var today = Instant.now().minus(4, ChronoUnit.HOURS).atZone(ZoneOffset.UTC).toLocalDate();
        String dayNo = post("/biz/x/food/business-day/open", Map.of("businessDate", today.toString()), owner, key())
                .path("dayNo").asString();

        var approvers = post(base + "close-approver/list", Map.of(), owner, null);
        var numbers = new ArrayList<String>();
        approvers.path("approvers").forEach(one -> numbers.add(one.path("staffNo").asString()));
        assertThat(numbers).contains(manager).doesNotContain(clerk);
        String self = sql.queryForObject("SELECT mch_account_no FROM mch_account WHERE entity_no='M0001'"
                + " AND is_owner=1 AND deleted=0 LIMIT 1", String.class);
        assertThat(numbers).doesNotContain(self, "SF-M0001");
        assertThat(call("POST", base + "close-approver/list", Map.of(), token(manager), null).path("code").asInt())
                .isEqualTo(70006);

        String order = "SO" + key().replace("-", "").substring(0, 20);
        for (String refused : List.of(self, clerk, "native manager")) {
            assertThat(adjust(owner, closeNo, dayNo, order, refused).path("code").asInt()).as(refused)
                    .isEqualTo(80147);
        }
        assertThat(adjust(owner, closeNo, dayNo, order, manager).path("code").asInt()).isEqualTo(80148);
        String batch = "FB" + key().replace("-", "").substring(0, 20);
        sql.update("INSERT INTO " + ind("fnb_order_batch") + "(entity_no,created_at,created_by,updated_at,updated_by,"
                + "batch_no,store_no,request_key,request_hash,source,operator_no,status,frozen_request,cart_no,"
                + "cart_version,quote_ref,quote_hash,business_date,policy_no,fulfillment,pay_mode,actor_realm,"
                + "quota_claim_refs) VALUES('M0001',NOW(3),'T',NOW(3),'T',?,?,?,REPEAT('a',64),'STAFF','T','CANCELLED',"
                + "'{}','C1',1,'Q1',REPEAT('a',64),?,'P1','PICKUP','PREPAY','MERCHANT','[]')", batch, STORE, batch, date);
        sql.update("INSERT INTO " + ind("fnb_core_order_binding") + "(entity_no,created_at,created_by,updated_at,"
                + "updated_by,binding_no,batch_no,payment_root_no,store_order_no,status)"
                + " VALUES('M0001',NOW(3),'T',NOW(3),'T',?,?,?,?,'BOUND')", "B" + batch, batch, "R" + batch, order);
        var added = adjust(owner, closeNo, dayNo, order, manager);
        assertThat(added.path("code").asInt()).as(added.toString()).isZero();
        var rows = post(base + "close-adjustment/list", Map.of("closeNo", closeNo), token(clerk), null);
        assertThat(rows).hasSize(1);
        assertThat(rows.get(0).path("coreReference").asString()).isEqualTo(order);
        assertThat(rows.get(0).path("approverName").asString()).isEqualTo("native manager");
        assertThat(rows.get(0).path("approvalKind").asString()).isEqualTo("CHOSEN_BY_PROPOSER");
        assertThat(rows.get(0).path("proposerName").asString()).isNotBlank();
        assertThat(Duration.between(Instant.parse(rows.get(0).path("createdAt").asString()), Instant.now()).abs())
                .isLessThan(Duration.ofMinutes(5));
    }

    private JsonNode adjust(String token, String closeNo, String dayNo, String order, String approver)
            throws Exception {
        return call("POST", "/biz/x/food/business-day/close/adjust", Map.of("originalCloseNo", closeNo,
                "currentDayNo", dayNo, "coreReference", order, "reason", "native late entry",
                "approverNo", approver), token, key());
    }

    /** 公休与特殊日期：加、查、照平常营业、再加同一天 */
    @Test
    void specialDaysCanBeAddedListedAndPutBack() throws Exception {
        String owner = token("SF-M0001");
        policy(owner);
        String base = "/biz/x/food/calendar/", day = LocalDate.now(ZoneOffset.UTC).plusDays(20).toString();
        assertThat(post(base + "list", Map.of(), owner, null).path("days")).isEmpty();
        for (int round = 0; round < 2; round++) {
            post(base + "update", Map.of("localDate", day, "mode", "CLOSED", "intervals", List.of(), "version", 0),
                    owner, key());
            var changed = post(base + "update", Map.of("localDate", day, "mode", "OPEN",
                    "intervals", List.of("11:00-15:00"), "version", 1), owner, key());
            assertThat(changed.path("version").asLong()).isEqualTo(2);
            var days = post(base + "list", Map.of(), owner, null).path("days");
            assertThat(days).hasSize(1);
            assertThat(days.get(0).path("localDate").asString()).isEqualTo(day);
            assertThat(days.get(0).path("intervals").get(0).asString()).isEqualTo("11:00-15:00");
            post(base + "delete", Map.of("localDate", day, "version", 2), owner, key());
            assertThat(post(base + "list", Map.of(), owner, null).path("days")).isEmpty();
        }
    }
}
