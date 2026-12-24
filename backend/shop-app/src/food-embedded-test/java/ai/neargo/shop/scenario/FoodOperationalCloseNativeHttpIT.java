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
import java.util.List;
import java.util.Map;
import java.util.UUID;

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
        var assigned = post(propose, proposal, owner, proposalKey);
        assertThat(post(propose, proposal, owner, proposalKey))
                .isEqualTo(assigned);
        var approve = Map.of("closeNo", close.path("closeNo").asString(), "exceptionNo",
                issue.path("exceptionNo").asString(), "version", assigned.path("version").asLong());
        assertThat(
                        call("POST", approvePath, approve, owner, key())
                                .path("code")
                                .asInt())
                .isEqualTo(10409);
        String approvalKey = key();
        var carried = post(approvePath, approve, reviewer, approvalKey);
        assertThat(carried.path("status").asString()).isEqualTo("CARRIED");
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
}
