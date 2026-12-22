package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import ai.neargo.shop.common.OtpStore;
import ai.neargo.shop.promotion.service.CouponTemplateService;
import ai.neargo.shop.support.TestLogin;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 线上的新库没有旧券表。这里把它们全删掉再走一遍真实接口：领券、下单抵扣、取消退券；
 * 没用券的单也要能下、能取消。还有哪一句查旧表，在这里就会报表不存在。
 *
 * <p>{@code pmt_apply} 留着：优惠使用记录还在它上面（任务清单 库-03）。
 */
@SpringBootTest(properties =
        "spring.datasource.url=jdbc:h2:mem:no-legacy-coupon;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1")
@ActiveProfiles("test")
class MemberMarketingWithoutLegacyTablesTest {

    private static final String MERCHANT = "M0001";
    private static final String[] LEGACY = {"mkt_coupon", "mkt_coupon_issue", "mkt_user_coupon", "pmt_coupon",
            "pmt_coupon_version", "pmt_coupon_scope", "pmt_coupon_issue", "pmt_user_coupon", "pmt_migration_source",
            "pmt_migration_decision", "pmt_migration_return", "pmt_pay_coupon_projection", "ord_legacy_coupon_checkout"};

    @Autowired private WebApplicationContext context;
    @Autowired private ObjectMapper json;
    @Autowired private OtpStore otp;
    @Autowired private CouponTemplateService coupons;
    @Autowired private JdbcTemplate db;
    private MockMvc mvc;

    @BeforeEach
    void dropLegacyTables() {
        for (String table : LEGACY) {
            db.execute("DROP TABLE IF EXISTS " + table);
        }
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(SecurityMockMvcConfigurers.springSecurity()).build();
    }

    @Test
    @DisplayName("领券 → 下单抵扣 → 取消 → 券回到券包，再下一单还能用")
    void couponSurvivesOrderAndCancel() throws Exception {
        String token = TestLogin.consumer(mvc, json, otp, "13000320001");
        String couponNo = new CouponFixture(coupons).cash(MERCHANT, "没有旧表", 500L, 1_000L, 10, 1);
        String held = ok(send(post("/mp/coupon/" + couponNo + "/receive"), token, "{}")).get("userCouponNo").asString();

        JsonNode order = order(token, held);
        String subNo = order.get("subOrders").get(0).get("orderNo").asString();
        assertThat(status(token, held)).isEqualTo("USED");
        assertThat(detail(token, subNo).get("discountLines")).singleElement().satisfies(line -> {
            assertThat(line.get("kind").asString()).isEqualTo("COUPON");
            assertThat(line.get("name").asString()).isEqualTo("没有旧表");
            assertThat(line.get("amountMinor").asLong()).isEqualTo(500L);
            assertThat(line.get("funder").asString()).isEqualTo("MERCHANT");
        });

        cancel(token, order);
        assertThat(status(token, held)).isEqualTo("UNUSED");
        assertThat(detail(token, subNo).get("returned").get("couponTitle").asString()).isEqualTo("没有旧表");

        order(token, held);
        assertThat(status(token, held)).isEqualTo("USED");
    }

    @Test
    @DisplayName("没用券的单照样能下、能取消")
    void ordersWithoutCoupon() throws Exception {
        String token = TestLogin.consumer(mvc, json, otp, "13000320002");
        JsonNode order = order(token, null);
        cancel(token, order);
        assertThat(detail(token, order.get("payOrderNo").asString()).get("status").asString()).isEqualTo("CANCELLED");
    }

    private JsonNode order(String token, String held) throws Exception {
        send(post("/mp/cart/add"), token, "{\"goodsNo\":\"G0002\",\"skuNo\":\"SK0003\",\"qty\":1}");
        String coupon = held == null ? "" : ",\"couponNo\":\"" + held + "\"";
        String body = "{\"fulfillment\":\"STORE_PICKUP\",\"pickupNo\":\"PP0001\"" + coupon + "}";
        ok(send(post("/mp/order/preview"), token, body));
        return ok(send(post("/mp/order"), token, body));
    }

    private void cancel(String token, JsonNode order) throws Exception {
        ok(send(post("/mp/order/" + order.get("payOrderNo").asString() + "/cancel"), token, "{}"));
    }

    private JsonNode detail(String token, String no) throws Exception {
        return ok(send(get("/mp/order/" + no), token, null));
    }

    private String status(String token, String held) throws Exception {
        for (JsonNode n : ok(send(get("/mp/coupon/mine"), token, null))) {
            if (held.equals(n.get("userCouponNo").asString())) {
                return n.get("status").asString();
            }
        }
        return null;
    }

    private JsonNode send(MockHttpServletRequestBuilder request, String token, String body) throws Exception {
        request.header("Authorization", "Bearer " + token).header("Idempotency-Key", UUID.randomUUID().toString());
        if (body != null) {
            request.contentType(MediaType.APPLICATION_JSON).content(body);
        }
        return json.readTree(mvc.perform(request).andReturn().getResponse().getContentAsString());
    }

    private static JsonNode ok(JsonNode response) {
        assertThat(response.get("code").asInt()).as(response.toString()).isZero();
        return response.get("data");
    }
}
