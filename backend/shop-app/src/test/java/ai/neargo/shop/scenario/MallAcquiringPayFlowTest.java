package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.pay.client.AcquiringOrderApi;
import ai.neargo.shop.payclient.PaySourceLinkApi;
import ai.neargo.shop.payclient.port.AcquiringPaymentInitiationPort;
import ai.neargo.shop.payclient.port.AcquiringPaymentPort;
import ai.neargo.shop.payclient.port.InMemoryAcquiring;
import ai.neargo.shop.payclient.port.StandaloneSettlePort;
import ai.neargo.shop.spi.settle.SettlePort;
import ai.neargo.shop.support.MerchantApplications;
import ai.neargo.shop.support.TestLogin;
import ai.neargo.shop.support.TestPlan;
import ai.neargo.shop.support.TestStoreCategory;
import ai.neargo.shop.trade.entity.OrdOrder;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.mapper.TradeMappers;
import ai.neargo.shop.trade.service.MerchantOrderService;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 商城单接 near-pay 收单 v2（TDD-订单支付改走near-pay收单v2 · 第三批）：真的下单、真的 v2 端口，
 * 只有 near-pay 的 HTTP 接口换成进程内的 {@link InMemoryAcquiring}。
 */
@SpringBootTest(properties = {"shop.pay.acquiring.mode=v2", "shop.pay.internal-caller-credentials.MALL=cred"})
@ActiveProfiles("test")
class MallAcquiringPayFlowTest {

    @TestConfiguration
    static class Acquiring {
        @Bean
        @Primary
        InMemoryAcquiring inMemoryAcquiring() {
            return new InMemoryAcquiring("PAY_GROUP", null);
        }

        /** 测试世界的 FakeNearPay 是 @Primary；这里把结算端口接回真的 v2 端口 */
        @Bean
        @Primary
        SettlePort acquiringSettlePort(AcquiringPaymentInitiationPort initiation, AcquiringPaymentPort payments,
                                       TradeMappers.OrderMapper orders) {
            return new StandaloneSettlePort(initiation, payments, no -> order(orders, no).getUserNo());
        }
    }

    @Autowired private ai.neargo.shop.common.OtpStore otpStore;
    @Autowired private WebApplicationContext context;
    @Autowired private ObjectMapper json;
    @Autowired private ai.neargo.shop.merchant.plan.mapper.PlanMappers.EntityPlanMapper planMapper;
    @Autowired private TradeMappers.OrderMapper orders;
    @Autowired private TradeMappers.SubOrderMapper subOrders;
    @Autowired private InMemoryAcquiring nearPay;
    @Autowired private MerchantOrderService merchantOrders;
    @Autowired private JdbcTemplate jdbc;
    @MockitoBean private PaySourceLinkApi links;

    @BeforeEach
    void linked() {
        when(links.status(any(), any())).thenReturn(new PaySourceLinkApi.Status("APPROVED", "PM1", "VERIFIED", null, null));
    }

    private MockMvc mvc() {
        return MockMvcBuilders.webAppContextSetup(context)
                .apply(org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity())
                .build();
    }

    @Test
    @DisplayName("★ 单店商城单：预览与订单都是 TWD，重复发起只有一笔，付完回查转已付")
    void singleStoreOrderIsPaidOnce() throws Exception {
        String biz = merchant("19600350010", "收单v2·单店");
        String store = defaultStoreNo(biz);
        String buyer = TestLogin.consumer(mvc(), json, otpStore, "13000350010");
        cartAdd(buyer, listedGoods(biz, store, "收单v2·货"));

        JsonNode preview = data(call(buyer, "/mp/order/preview", null)
                .andExpect(jsonPath("$.code").value(0)).andReturn().getResponse().getContentAsString());
        assertThat(preview.get("amount").get("currency").asString()).isEqualTo("TWD");
        assertThat(preview.get("subOrders").get(0).get("amount").get("currency").asString()).isEqualTo("TWD");

        String orderNo = data(call(buyer, "/mp/order", "acq-1").andExpect(jsonPath("$.code").value(0))
                .andReturn().getResponse().getContentAsString()).get("payOrderNo").asString();
        assertThat(order(orders, orderNo).getCurrency()).isEqualTo("TWD");

        String first = pay(buyer, orderNo);
        String second = pay(buyer, orderNo);

        assertThat(second).isEqualTo(first);
        assertThat(nearPay.attemptCount(orderNo)).isEqualTo(1);
        AcquiringOrderApi.CreateOrder sent = nearPay.command(orderNo);
        assertThat(sent.bizType()).isEqualTo("MALL_ORDER");
        assertThat(sent.owner()).isEqualTo(new AcquiringOrderApi.Owner("PM1", store));
        assertThat(sent.currency()).isEqualTo("TWD");
        assertThat(sent.amountMinor()).isEqualTo(order(orders, orderNo).getPayAmount());

        payResult(buyer, orderNo);
        assertThat(order(orders, orderNo).getStatus()).as("还没付，回查不能转已付").isEqualTo(OrdOrder.WAIT_PAY);

        nearPay.pay(orderNo);
        payResult(buyer, orderNo);
        assertThat(order(orders, orderNo).getStatus()).isEqualTo(OrdOrder.PAID);
    }

    @Test
    @DisplayName("★★ 顾客线上付的单：商家详情与收款流水都有付款方式；near-pay 没给或给了不认识的就留空，不拿渠道码顶替")
    void onlinePaymentKeepsHowItWasPaid() throws Exception {
        String biz = merchant("19600350030", "收单v2·方式");
        String store = defaultStoreNo(biz);
        String buyer = TestLogin.consumer(mvc(), json, otpStore, "13000350030");
        String goods = listedGoods(biz, store, "收单v2·方式货");

        assertThat(methodsAfterPaying(buyer, goods, "acq-m1", "LINE_PAY")).containsExactly("LINE_PAY", "LINE_PAY");
        assertThat(methodsAfterPaying(buyer, goods, "acq-m2", null)).containsExactly(null, null);
        assertThat(methodsAfterPaying(buyer, goods, "acq-m3", "NO_SUCH_METHOD")).containsExactly(null, null);
    }

    /** 下单、付款、回查，返回 {商家详情, 收款流水} 上的付款方式 */
    private String[] methodsAfterPaying(String buyer, String goods, String idem, String method) throws Exception {
        cartAdd(buyer, goods);
        String orderNo = data(call(buyer, "/mp/order", idem).andExpect(jsonPath("$.code").value(0))
                .andReturn().getResponse().getContentAsString()).get("payOrderNo").asString();
        pay(buyer, orderNo);
        nearPay.pay(orderNo, method);
        payResult(buyer, orderNo);
        assertThat(order(orders, orderNo).getStatus()).isEqualTo(OrdOrder.PAID);
        return DataScopeContext.executeWithoutScope(() -> {
            var sub = subOrders.selectOne(Wrappers.<OrdSubOrder>lambdaQuery().eq(OrdSubOrder::getPayGroupNo, orderNo));
            var shown = merchantOrders.full(sub.getEntityNo(), sub.getStoreNo(), sub.getStoreOrderNo()).payments();
            assertThat(shown).singleElement().satisfies(p -> {
                assertThat(p.kind()).isEqualTo("ONLINE");
                assertThat(p.amountMinor()).isEqualTo(sub.getPayAmount());
                assertThat(p.channel()).as("渠道仍是支付单上的").isEqualTo(order(orders, orderNo).getPayChannel());
            });
            String recorded = jdbc.queryForObject("SELECT method FROM ord_payment WHERE store_order_no = ?",
                    String.class, sub.getStoreOrderNo());
            return new String[] {shown.getFirst().paymentMethod(), recorded};
        });
    }

    @Test
    @DisplayName("★ 两家店的线上单在下单时拒绝，不留订单")
    void multiStoreOnlineOrderIsRejectedAtPlacement() throws Exception {
        String biz = merchant("19600350020", "收单v2·多店");
        String storeA = defaultStoreNo(biz);
        TestPlan.grantPro(mvc(), json, planMapper, biz);
        String storeB = createStore(biz, "收单v2·分店");
        String buyer = TestLogin.consumer(mvc(), json, otpStore, "13000350020");
        cartAdd(buyer, listedGoods(biz, storeA, "收单v2·总店货"));
        cartAdd(buyer, listedGoods(biz, storeB, "收单v2·分店货"));

        call(buyer, "/mp/order", "acq-2").andExpect(jsonPath("$.code").value(ErrorCode.PAY_MODE_NOT_SUPPORTED.code()));

        assertThat(DataScopeContext.executeWithoutScope(() -> subOrders.selectCount(
                Wrappers.<OrdSubOrder>lambdaQuery().in(OrdSubOrder::getStoreNo, storeA, storeB)))).isZero();
    }

    private org.springframework.test.web.servlet.ResultActions call(String buyer, String path, String idem) throws Exception {
        var req = post(path).header("Authorization", "Bearer " + buyer).contentType(MediaType.APPLICATION_JSON)
                .content("{\"fulfillment\":\"STORE_PICKUP\",\"pickupNo\":\"PP0001\"}");
        return mvc().perform(idem == null ? req : req.header("Idempotency-Key", idem));
    }

    private String pay(String buyer, String orderNo) throws Exception {
        return data(mvc().perform(post("/mp/order/" + orderNo + "/pay").header("Authorization", "Bearer " + buyer))
                .andExpect(jsonPath("$.code").value(0)).andReturn().getResponse().getContentAsString())
                .get("payParams").get("url").asString();
    }

    private void payResult(String buyer, String orderNo) throws Exception {
        mvc().perform(get("/mp/order/" + orderNo + "/pay-result").header("Authorization", "Bearer " + buyer))
                .andExpect(jsonPath("$.code").value(0));
    }

    private static OrdOrder order(TradeMappers.OrderMapper orders, String orderNo) {
        return DataScopeContext.executeWithoutScope(() -> orders.selectOne(
                Wrappers.<OrdOrder>lambdaQuery().eq(OrdOrder::getPayGroupNo, orderNo)));
    }

    // ---------------------------------------------------------------- 装配

    private JsonNode data(String body) {
        return json.readTree(body).get("data");
    }

    private void cartAdd(String buyer, String goodsNo) throws Exception {
        String skuNo = data(mvc().perform(get("/mp/goods/" + goodsNo)).andReturn().getResponse()
                .getContentAsString()).get("skus").get(0).get("skuNo").asString();
        mvc().perform(post("/mp/cart/add").header("Authorization", "Bearer " + buyer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"goodsNo\":\"" + goodsNo + "\",\"skuNo\":\"" + skuNo + "\",\"qty\":1}"))
                .andExpect(jsonPath("$.code").value(0));
    }

    /** 在指定门店下建一件过审、在架的货 */
    private String listedGoods(String token, String storeNo, String title) throws Exception {
        TestStoreCategory.open(mvc(), json, token, storeNo, "CAT210");
        String body = mvc().perform(post("/biz/goods/save").header("Authorization", "Bearer " + token)
                        .header("X-Store-No", storeNo)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"categoryNo\":\"CAT210\",\"title\":\"" + title + "\",\"type\":\"NORMAL\","
                                + "\"skus\":[{\"optionValues\":[],\"price\":1000,\"stock\":50}]}"))
                .andExpect(jsonPath("$.code").value(0))
                .andReturn().getResponse().getContentAsString();
        String goodsNo = data(body).get("goodsNo").asString();
        mvc().perform(post("/ops/goods/" + goodsNo + "/audit")
                .header("Authorization", "Bearer " + TestLogin.admin(mvc(), json))
                .contentType(MediaType.APPLICATION_JSON).content("{\"approved\":true}"));
        mvc().perform(post("/biz/goods/" + goodsNo + "/toggle").header("Authorization", "Bearer " + token)
                        .header("X-Store-No", storeNo)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"onSale\":true}"))
                .andExpect(jsonPath("$.code").value(0));
        return goodsNo;
    }

    private String defaultStoreNo(String token) throws Exception {
        String body = mvc().perform(get("/biz/store/list").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return data(body).get(0).get("storeNo").asString();
    }

    private String createStore(String token, String name) throws Exception {
        String body = mvc().perform(post("/biz/store/create").header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"" + name + "\",\"address\":\"某某路 9 号\"}"))
                .andExpect(jsonPath("$.code").value(0))
                .andReturn().getResponse().getContentAsString();
        return data(body).get("storeNo").asString();
    }

    private String merchant(String phone, String name) throws Exception {
        String user = TestLogin.merchantOwner(mvc(), json, otpStore, phone);
        String body = MerchantApplications.submit(mvc(), json, user, "{\"name\":\"" + name + "\",\"subject\":\"INDIVIDUAL_BIZ\","
                                + "\"contactName\":\"张三\",\"contactPhone\":\"13900000000\","
                                + "\"category\":\"食品\",\"serviceScope\":\"COMMUNITY\","
                                + "\"communityNos\":[\"CM001\"]}");
        String applyNo = data(body).get("applyNo").asString();
        mvc().perform(post("/ops/merchant/apply/" + applyNo + "/audit")
                .header("Authorization", "Bearer " + TestLogin.admin(mvc(), json))
                .contentType(MediaType.APPLICATION_JSON).content("{\"approved\":true}"));
        return TestLogin.merchantOwner(mvc(), json, otpStore, phone);
    }
}
