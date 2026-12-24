package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.commerce.api.common.StoreRef;
import ai.neargo.commerce.api.subscription.AccessSegment;
import ai.neargo.commerce.persistence.platform.JdbcPlatformEndGrantStore;
import ai.neargo.commerce.persistence.platform.JdbcPlatformEndGrantStore.Change;
import ai.neargo.commerce.persistence.platform.JdbcPlatformEndGrantStore.Task;
import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.FileSystemResource;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.test.context.TestPropertySource;
import tools.jackson.databind.JsonNode;

/**
 * 首店单独开通餐饮入口：照部署脚本开、看、撤（deploy/ume/food-entry）。商城没有接上，权益只看本库的授权；
 * 授权两张表照 n_base 的设计脚本建，门店标成正式新店的样子。
 */
@TestPropertySource(properties = {"shop.auth.token-store=db", "commerce.enabled=true",
    "commerce.access.active-key-id=test",
    "commerce.access.keys.test=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA="})
class FoodEntryGrantNativeIT extends FoodPayFlowNativeSupport {

    private static final String ROWS = "SELECT COUNT(*) FROM mch_store_end_grant WHERE store_no=? AND"
            + " entitlement_code='END_FNB'";

    @Override String payPolicy() {
        return "POSTPAY";
    }

    @BeforeEach
    void newModelFoodStore() throws Exception {
        String design = Files.readString(Path.of("src/test/resources/db/n_base/V1__platform_design.sql"));
        int from = design.indexOf("CREATE TABLE `mch_store_end_grant`");
        sql.execute("DROP TABLE IF EXISTS mch_store_end_grant, mch_store_end_grant_revision");
        sql.execute(design.substring(from, design.indexOf(";", design.indexOf(") COMMENT=", from))));
        for (String script : List.of("V3__mall_end_activation.sql", "V4__store_end_grant_revision.sql"))
            sql.execute((ConnectionCallback<Void>) connection -> {
                ScriptUtils.executeSqlScript(connection,
                        new FileSystemResource("src/main/resources/db/n_base/" + script));
                return null;
            });
        sql.update("UPDATE mch_store SET commerce_model='STORE_V1',business_type_code='FOOD' WHERE store_no=?", STORE);
    }

    @Test
    void scriptOpensAndClosesTheFoodEntryForOneStore() throws Exception {
        assertThat(food(staff)).as("开通前没有餐饮入口").isEmpty();

        run("01-open.sql", STORE);
        run("01-open.sql", STORE);
        assertThat(rows()).as("重复执行只有一行").isOne();
        assertThat(food(staff)).hasSize(5).allSatisfy((feature, status) -> assertThat(status).isEqualTo("AVAILABLE"));

        run("02-close.sql", STORE);
        assertThat(food(staff)).as("撤回后入口消失").isEmpty();
        run("01-open.sql", STORE);
        assertThat(food(staff)).as("撤回后能再开").hasSize(5);
        assertThat(rows()).as("撤回的那行留着").isEqualTo(2);
    }

    @Test
    void scriptRefusesAStoreThatIsNotAFoodStore() {
        run("01-open.sql", "NO_SUCH_STORE");
        sql.update("UPDATE mch_store SET business_type_code='RETAIL' WHERE store_no=?", STORE);
        run("01-open.sql", STORE);
        assertThat(sql.queryForObject("SELECT COUNT(*) FROM mch_store_end_grant", Long.class)).isZero();
    }

    /** 以后商城正式开通同一项：接手这一行，不会两行并存；撤回脚本也不再动它 */
    @Test
    void aLaterMallGrantReplacesTheManualOne() throws Exception {
        run("01-open.sql", STORE);
        var from = Instant.now().minusSeconds(60);
        new JdbcPlatformEndGrantStore(sql.getDataSource()).applyAll(new StoreRef("MAIN", STORE), List.of(new Task("T1",
                new Change(STORE, "END_FNB", "END_FNB", "biz-app", "ORDER-1", Instant.now().toEpochMilli(), 1, "ops",
                        "PURCHASE", Set.of(), List.of(new AccessSegment("PERIOD-1", "END_FNB", from, null))))));
        run("02-close.sql", STORE);
        run("01-open.sql", STORE);

        assertThat(sql.queryForList("SELECT period_no FROM mch_store_end_grant WHERE store_no=? AND"
                + " entitlement_code='END_FNB' AND deleted=0", String.class, STORE)).containsExactly("PERIOD-1");
        assertThat(food(staff)).hasSize(5);
    }

    /** App 进餐饮页先换端会话（固定地址，编号在请求内容里）；换不到整页就是「没有使用权限」 */
    @Test
    void appEntersTheFoodPagesOnlyWhereTheStoreOpenedThem() throws Exception {
        var waiter = colleague(role("biz:order:view"), STORE);
        var cook = colleague(role("biz:receive"), STORE);
        var reviewer = colleague(role("biz:review"), STORE);
        assertThat(enter(staff).path("code").asInt()).as("没开通，老板也换不到").isEqualTo(40040);

        run("01-open.sql", STORE);
        var owner = enter(staff);
        assertThat(owner.path("code").asInt()).as(owner::toString).isZero();
        String proof = owner.path("data").path("value").asString();
        assertThat(proof).isNotBlank();
        assertThat(call("POST", "/biz/x/food/table/list", Map.of("page", 1, "size", 20), staff, proof)
                .path("code").asInt()).as("带着换到的头照常进餐饮接口").isZero();
        assertThat(enter(waiter.token()).path("code").asInt()).isZero();
        assertThat(enter(cook.token()).path("code").asInt()).as("只管出品的人也进得去").isZero();
        assertThat(enter(reviewer.token()).path("code").asInt()).as("没有任何餐饮权限").isEqualTo(70006);
        assertThat(call("POST", "/biz/x/food/table/list", Map.of("page", 1, "size", 20), cook.token(), proof)
                .path("code").asInt()).as("进得去不等于什么都能看，各接口照旧判权").isEqualTo(70006);

        run("02-close.sql", STORE);
        assertThat(enter(staff).path("code").asInt()).as("撤回后换不到").isEqualTo(40040);
    }

    private JsonNode enter(String token) throws Exception {
        return call("POST", "/biz/store/end-sessions",
                Map.of("storeNo", STORE, "endCode", "END_FNB", "clientId", "biz-app"), token, null);
    }

    /** 被拒时 HTTP 不是 200，{@code host.request} 不收，这里只看业务码 */
    private JsonNode call(String method, String path, Object body, String token, String proof) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .header("X-Store-No", STORE).header("Authorization", "Bearer " + token)
                .header("Content-Type", "application/json");
        if (proof != null) request.header("X-Client-Id", "biz-app").header("X-End-Context", proof);
        return json.readTree(HTTP.send(request.method(method, HttpRequest.BodyPublishers.ofString(
                json.writeValueAsString(body))).build(), HttpResponse.BodyHandlers.ofString()).body());
    }

    private long rows() {
        return sql.queryForObject(ROWS, Long.class, STORE);
    }

    private Map<String, String> food(String token) throws Exception {
        var result = new TreeMap<String, String>();
        var reply = host.request("GET", "/biz/stores/" + STORE + "/features", null, token, host.key());
        assertThat(reply.path("code").asInt()).as(reply::toString).isZero();
        for (var feature : reply.path("data").path("features"))
            if ("FNB".equals(feature.path("group").asString()))
                result.put(feature.path("featureCode").asString(), feature.path("status").asString());
        return result;
    }

    private void run(String script, String store) {
        sql.execute((ConnectionCallback<Void>) connection -> {
            try (var set = connection.prepareStatement("SET @store_no=?, @operator='native-test'")) {
                set.setString(1, store);
                set.execute();
            }
            ScriptUtils.executeSqlScript(connection, new FileSystemResource("../../deploy/ume/food-entry/" + script));
            return null;
        });
    }
}
