package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import ai.neargo.shop.common.OtpStore;
import ai.neargo.shop.promotion.dto.ActivityVOs.ActivityDraft;
import ai.neargo.shop.promotion.entity.PmtActivity;
import ai.neargo.shop.promotion.service.ActivityService;
import ai.neargo.shop.spi.marketing.CampaignPort;
import ai.neargo.shop.spi.product.StockPort;
import ai.neargo.shop.support.TestLogin;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest(properties = {
        "spring.datasource.url=${order.phase1.fallback.test.url:jdbc:h2:mem:order-stock-fallback;MODE=MySQL;"
                + "DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1}"
})
@ActiveProfiles("test")
class OrderCreateStockFallbackFlowTest {
    @Autowired private WebApplicationContext context;
    @Autowired private OtpStore otp;
    @Autowired private ObjectMapper json;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private CampaignPort campaigns;
    @Autowired private ActivityService activities;
    @MockitoSpyBean private StockPort stock;

    @Test
    void shortageReturnedByPortCannotCreateUnreservedOrder() throws Exception {
        doReturn(List.of("SK0003")).when(stock).lock(anyString(), anyList());
        JsonNode result = create("13107200001");
        assertThat(result.path("code").asInt()).isEqualTo(20001);
    }

    @Test
    void missingReservationResultCannotBeTreatedAsSuccess() throws Exception {
        doReturn((List<String>) null).when(stock).lock(anyString(), anyList());
        assertThat(create("13107200004").path("code").asInt()).isNotZero();
        verify(stock, times(1)).lock(anyString(), anyList());
    }

    @Test
    void unknownReservationFailureNeverRetriesChangedContent() throws Exception {
        doThrow(new IllegalStateException("inventory response unknown")).when(stock).lock(anyString(), anyList());
        JsonNode result = create("13107200002");
        assertThat(result.path("code").asInt()).isNotZero();
        verify(stock, times(1)).lock(anyString(), anyList());
    }

    @Test
    void giftShortageFallsBackWithoutPoisoningOrderTransaction() throws Exception {
        jdbc.update("update prd_store_sku set sellable_qty=1, locked_qty=0 where store_no='' and sku_no='SK0003'");
        jdbc.update("update prd_sku set presale_quota=0 where sku_no='SK0003'");
        jdbc.update("update prd_store_sku set sellable_qty=1, locked_qty=0 where sku_no='SK0003' and sellable_qty is not null");
        long now = System.currentTimeMillis();
        String gift = activities.save("M0001", new ActivityDraft(null, "buy one gift one", "BASKET", null,
                PmtActivity.TRIGGER_QTY, null, 1, PmtActivity.BENEFIT_GIFT, null, 1, "G0002",
                PmtActivity.ONE_OFF, now - 1000, now + 60_000, null, 50, null,
                List.of(), List.of("G0002")), "OP").activityNo();
        try {
            assertThat(campaigns.giftRules(List.of("G0002"))).as("活动没生效的话，下面的「没有赠品」什么也没测到")
                    .containsKey("G0002");
            JsonNode result = create("13107200003");
            assertThat(result.path("code").asInt()).as(result.toString()).isZero();
            String no = result.path("data").path("payOrderNo").asString();
            assertThat(jdbc.queryForObject("select sum(qty) from prd_stock_lock where lock_no=?", Integer.class, no))
                    .isEqualTo(1);
            assertThat(jdbc.queryForObject("select count(*) from ord_item where pay_group_no=? and is_gift=1",
                    Integer.class, no)).isZero();
        } finally {
            MerchantActivityFixtures.drop(jdbc, gift);
            jdbc.update("delete from pmt_activity where activity_no=?", gift);
            jdbc.update("update prd_store_sku set sellable_qty=120, locked_qty=0 where store_no='' and sku_no='SK0003'");
            jdbc.update("update prd_store_sku set sellable_qty=120, locked_qty=0 where sku_no='SK0003' and sellable_qty is not null");
        }
    }

    private JsonNode create(String phone) throws Exception {
        MockMvc mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        String token = TestLogin.consumer(mvc, json, otp, phone);
        return json.readTree(mvc.perform(post("/mp/order").header("Authorization", "Bearer " + token)
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"items\":[{\"goodsNo\":\"G0002\","
                                + "\"skuNo\":\"SK0003\",\"qty\":1}],\"fulfillment\":\"STORE_PICKUP\","
                                + "\"pickupNo\":\"PP0001\"}"))
                .andReturn().getResponse().getContentAsString());
    }
}
