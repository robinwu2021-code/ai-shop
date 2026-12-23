package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.auth.TokenStore;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.core.io.FileSystemResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.test.context.TestPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;

/** TDD-餐饮排队短号与再叫一次：真实接口与 MySQL 上的并发取号、再叫一次、换营业日，以及改表脚本的回退与重做。 */
@TestPropertySource(properties = {"shop.seed.enabled=true", "shop.merchant.default-market=TW",
        "shop.services.internal-token=food-native-only"})
class FoodQueueNumberNativeIT extends FoodEmbeddedStartupIT {
    private static final String FOOD = "/biz/x/food/";
    private static final String STORE = "ST-M0001";
    private static final String TICKET = ind("fnb_queue_ticket");

    @LocalServerPort int port;
    @Autowired TokenStore tokens;
    @Autowired ObjectMapper json;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private String owner;

    @BeforeEach
    void emptyQueue() throws Exception {
        owner = tokens.issue(TokenStore.SessionData.of(LoginUser.merchant("SF-M0001", "native queue")));
        sql.update("UPDATE mch_store SET open_hours='00:00-00:00' WHERE store_no=?", STORE);
        if (post("store-policy/get", Map.of(), STORE, null).path("code").asInt() != 0)
            write("store-policy/create", Map.of("timezone", "UTC", "cutoverMinute", 240,
                    "effectiveFrom", Instant.now().minus(7, ChronoUnit.DAYS).truncatedTo(ChronoUnit.MILLIS).toString(),
                    "payPolicy", "POSTPAY", "capabilities", List.of(), "version", 0));
        sql.update("DELETE FROM " + TICKET);
    }

    /** AC1、AC2、AC3：两种人数各 20 个请求同时取号，都成功、连号、不重复；换营业日从 01 开始。 */
    @Test
    void parallelTicketsGetConsecutiveNumbersAndRestartOnAnotherDay() throws Exception {
        var work = new ArrayList<Callable<String>>();
        for (int i = 0; i < 40; i++) {
            int party = i % 2 == 0 ? 2 : 4;
            work.add(() -> write("queue-tickets", Map.of("partySize", party)).path("displayNo").asString());
        }
        var numbers = new ArrayList<String>();
        try (var pool = Executors.newFixedThreadPool(10)) {
            for (var done : pool.invokeAll(work)) numbers.add(done.get());
        }
        var expected = new ArrayList<String>();
        for (int i = 1; i <= 20; i++) expected.addAll(List.of("A%02d".formatted(i), "B%02d".formatted(i)));
        assertThat(numbers).containsExactlyInAnyOrderElementsOf(expected);

        sql.update("UPDATE " + TICKET + " SET business_date=business_date - INTERVAL 1 DAY");
        assertThat(write("queue-tickets", Map.of("partySize", 2)).path("displayNo").asString()).isEqualTo("A01");
    }

    /** AC5、AC6、AC7：再叫走真实接口；重发、过号、缺编号、别家门店。 */
    @Test
    void callingAgainThroughTheRealEndpoint() throws Exception {
        String no = write("queue-tickets", Map.of("partySize", 2)).path("ticketNo").asString();
        JsonNode called = write("queue-ticket/call", Map.of("ticketNo", no, "version", 0));
        assertThat(called.path("callCount").asInt()).isOne();
        var body = Map.<String, Object>of("ticketNo", no, "version", called.path("version").asLong());
        String key = UUID.randomUUID().toString();
        JsonNode again = post("queue-ticket/call/retry", body, STORE, key).path("data");
        assertThat(again.path("status").asString()).isEqualTo("CALLED");
        assertThat(again.path("callCount").asInt()).isEqualTo(2);
        assertThat(again.path("calledAt")).isEqualTo(called.path("calledAt"));
        assertThat(post("queue-ticket/call/retry", body, STORE, key).path("data")).isEqualTo(again);
        assertThat(write("queue-ticket/get", Map.of("ticketNo", no))).isEqualTo(again);

        assertThat(code("queue-ticket/call/retry", body, STORE)).as("旧版本").isEqualTo("10409");
        assertThat(code("queue-ticket/call/retry", Map.of("version", 1), STORE)).as("缺编号").isEqualTo("10400");
        assertThat(code("queue-ticket/call/retry", body, "ST-M0002")).as("别家门店").isEqualTo("10403");
        long version = again.path("version").asLong();
        JsonNode gone = write("queue-ticket/no-show", Map.of("ticketNo", no, "version", version, "reason", "absent"));
        var late = Map.<String, Object>of("ticketNo", no, "version", gone.path("version").asLong());
        assertThat(code("queue-ticket/call/retry", late, STORE)).as("过号").isEqualTo("10409");
        assertThat(write("queue-ticket/get", Map.of("ticketNo", no)).path("status").asString()).isEqualTo("NO_SHOW");
    }

    /** 改表脚本：回退后短号还在、旧代码的写法能写；重做后次数按第一次叫号补回。 */
    @Test
    void deployScriptRollsBackAndRunsAgain() throws Exception {
        String no = write("queue-tickets", Map.of("partySize", 2)).path("ticketNo").asString();
        write("queue-ticket/call", Map.of("ticketNo", no, "version", 0));
        var industry = industry();
        script(industry, "11-n_industry-queue-short-no-rollback.sql");
        var row = industry.queryForMap("SELECT * FROM fnb_queue_ticket WHERE ticket_no=?", no);
        assertThat(row).doesNotContainKeys("call_count", "last_called_at").containsEntry("display_no", "A01");
        industry.update("INSERT INTO fnb_queue_ticket(entity_no,store_no,ticket_no,business_date,party_size,status)"
                + " VALUES('M0001',?,'OLD1','2026-12-23',2,'WAITING'),('M0001',?,'OLD2','2026-12-23',2,'WAITING')",
                STORE, STORE);
        script(industry, "11-n_industry-queue-short-no.sql");
        assertThat(write("queue-ticket/get", Map.of("ticketNo", no)).path("callCount").asInt()).isOne();
        assertThat(industry.queryForObject("SELECT COUNT(*) FROM fnb_queue_ticket WHERE last_called_at=called_at",
                Integer.class)).isOne();
    }

    private static void script(JdbcTemplate db, String name) throws Exception {
        Path root = Path.of("").toAbsolutePath();
        while (!Files.isDirectory(root.resolve("deploy/ume/food-tables"))) root = root.getParent();
        new ResourceDatabasePopulator(new FileSystemResource(root.resolve("deploy/ume/food-tables").resolve(name)))
                .execute(db.getDataSource());
    }

    private static JdbcTemplate industry() {
        return new JdbcTemplate(new DriverManagerDataSource(System.getenv("FOOD_HOST_SMOKE_JDBC_URL")
                + "_ind?allowPublicKeyRetrieval=true&useSSL=false", databaseUser(), databasePassword()));
    }

    private JsonNode write(String path, Map<String, Object> body) throws Exception {
        JsonNode answer = post(path, body, STORE, UUID.randomUUID().toString());
        assertThat(answer.path("code").asInt()).as(path + " " + answer).isZero();
        return answer.path("data");
    }

    private String code(String path, Map<String, Object> body, String store) throws Exception {
        return post(path, body, store, UUID.randomUUID().toString()).path("code").asString();
    }

    private JsonNode post(String path, Map<String, Object> body, String store, String key) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + FOOD + path))
                .timeout(Duration.ofSeconds(30)).header("X-Store-No", store)
                .header("Authorization", "Bearer " + owner).header("Content-Type", "application/json");
        if (key != null) request.header("Idempotency-Key", key);
        var answer = http.send(request.POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body))).build(),
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        return json.readTree(answer.body());
    }
}
