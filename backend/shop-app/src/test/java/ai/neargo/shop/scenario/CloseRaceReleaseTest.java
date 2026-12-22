package ai.neargo.shop.scenario;

import ai.neargo.shop.event.DomainEvent;
import ai.neargo.shop.event.OutboxEventBus;
import ai.neargo.shop.spi.marketing.CouponPort;
import ai.neargo.shop.spi.trade.OrderEvents.StoreOrderCancelled;
import ai.neargo.shop.support.TestLogin;
import ai.neargo.shop.trade.entity.OrdOrder;
import ai.neargo.shop.trade.order.mapper.PaymentMapper;
import ai.neargo.shop.trade.service.OrderService;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.junit.jupiter.api.DisplayName;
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
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * ★★★ 超时关单撞上付款回调（TDD-订单状态机 AC13）。
 *
 * <p><b>判据是「有没有释放」，不是状态</b>：旧写法拿旧对象 {@code updateById}，会被 {@code @Version} 乐观锁
 * 静默拒掉（写 0 行）—— 所以状态本来就写不回 CLOSED，只看状态的断言对旧写法也是绿的。
 * 旧写法真正的危害在后面：照样释放库存 / 券 / 活动配额 / 积分。这里用 spy 盯住券的 release。
 *
 * <p>另开一个库：@MockitoSpyBean 会让本类拿到新上下文，同库重跑种子会起不来（见 PayScenePassedThroughTest）。
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:close-race;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
})
@ActiveProfiles("test")
@DisplayName("超时关单撞上付款")
class CloseRaceReleaseTest {

    @Autowired
    private WebApplicationContext context;
    @Autowired
    private ObjectMapper json;
    @Autowired
    private ai.neargo.shop.common.OtpStore otpStore;
    @Autowired
    private OrderService orderService;
    @Autowired
    private PaymentMapper orderMapper;
    @Autowired
    private JdbcTemplate jdbc;
    @MockitoSpyBean
    private CouponPort couponPort;
    @MockitoSpyBean
    private OutboxEventBus events;

    private MockMvc mvc() {
        return MockMvcBuilders.webAppContextSetup(context)
                .apply(org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity())
                .build();
    }

    @Test
    @DisplayName("★★★ 关单拿着旧数据、付款刚落库：关单什么都不做 —— 不改状态、不取消订单、不释放券")
    void closeLosesToPayment() throws Exception {
        String token = TestLogin.consumer(mvc(), json, otpStore, "13400152001");
        mvc().perform(post("/mp/cart/add").header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"goodsNo\":\"G0002\",\"skuNo\":\"SK0003\",\"qty\":1}"))
                .andExpect(status().isOk());
        String body = mvc().perform(post("/mp/order").header("Authorization", "Bearer " + token)
                        .header("Idempotency-Key", "close-race").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"fulfillment\":\"STORE_PICKUP\",\"pickupNo\":\"PP0001\"}"))
                .andExpect(jsonPath("$.code").value(0)).andReturn().getResponse().getContentAsString();
        String payNo = json.readTree(body).get("data").get("payOrderNo").asString();

        // 关单任务先读到了 WAIT_PAY 的那一行（旧数据）……
        OrdOrder stale = orderMapper.selectOne(Wrappers.<OrdOrder>lambdaQuery().eq(OrdOrder::getPayGroupNo, payNo));
        // ……付款回调在这一刻落库
        mvc().perform(post("/mp/order/" + payNo + "/pay").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk());
        mvc().perform(post("/pay/callback/stub").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"outTradeNo\":\"" + payNo + "\",\"transactionId\":\"tx-close-race\",\"sign\":\"stub-secret\"}"))
                .andExpect(status().isOk());
        assertThat(paymentStatus(payNo)).isEqualTo("PAID");

        // 关单接着拿旧数据关（closeOne 是包级方法，按真实入口的写法反射调用）
        Object target = org.springframework.aop.support.AopUtils.isAopProxy(orderService)
                ? ((org.springframework.aop.framework.Advised) orderService).getTargetSource().getTarget()
                : orderService;
        var m = target.getClass().getDeclaredMethod("closeOne", OrdOrder.class, String.class);
        m.setAccessible(true);
        m.invoke(target, stale, "支付超时");

        verify(couponPort, never()).release(anyString());
        verify(events, never()).publish(any(StoreOrderCancelled.class));
        assertThat(paymentStatus(payNo)).isEqualTo("PAID");
        assertThat(jdbc.queryForList("select status from ord_store_order where pay_group_no = ?", String.class, payNo))
                .doesNotContain("CANCELLED");
    }

    @Test
    @DisplayName("★★★ 超时关单对每张被取消的门店订单发取消事件（event=TIMEOUT）—— 行业靠它收尾（餐饮点餐 M9 步骤 5）")
    void timeoutClosePublishesStoreOrderCancelled() throws Exception {
        String payNo = placeOrder("13400152002", "close-timeout-event");
        var subs = jdbc.queryForList("select store_order_no from ord_store_order where pay_group_no = ?",
                String.class, payNo);
        assertThat(subs).isNotEmpty();

        // 对账关单与定时关单走同一段 closeOne；这里走带事务的公开入口
        orderService.closeUnpaid(payNo, "支付超时");

        assertThat(paymentStatus(payNo)).isEqualTo("CLOSED");
        for (String sub : subs) {
            verify(events).publish(argThat((DomainEvent d) -> d instanceof StoreOrderCancelled e
                    && sub.equals(e.storeOrderNo()) && payNo.equals(e.payGroupNo())
                    && "TIMEOUT".equals(e.event()) && "支付超时".equals(e.reason())));
        }
    }

    @Test
    @DisplayName("★★★ 买家取消未付单也对每张门店订单发取消事件（event=CANCEL），与超时关单一致（零售任务 T4.7）")
    void buyerCancelPublishesStoreOrderCancelled() throws Exception {
        String token = TestLogin.consumer(mvc(), json, otpStore, "13400152003");
        String payNo = placeOrderAs(token, "cancel-by-buyer-event");
        var subs = subOrderNos(payNo);

        mvc().perform(post("/mp/order/" + payNo + "/cancel").header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\"不想要了\"}"))
                .andExpect(jsonPath("$.code").value(0));

        assertCancelPublished(payNo, subs, "不想要了");
    }

    @Test
    @DisplayName("★★★ 平台代客取消未付单同样发取消事件（event=CANCEL）")
    void platformCancelPublishesStoreOrderCancelled() throws Exception {
        String payNo = placeOrder("13400152004", "cancel-by-platform-event");
        var subs = subOrderNos(payNo);

        orderService.cancelByPlatform(payNo, "顾客来电", "OP1");

        assertCancelPublished(payNo, subs, "顾客来电");
    }

    private java.util.List<String> subOrderNos(String payNo) {
        var subs = jdbc.queryForList("select store_order_no from ord_store_order where pay_group_no = ?",
                String.class, payNo);
        assertThat(subs).isNotEmpty();
        return subs;
    }

    private void assertCancelPublished(String payNo, java.util.List<String> subs, String reason) {
        assertThat(paymentStatus(payNo)).isEqualTo("CANCELLED");
        for (String sub : subs) {
            verify(events).publish(argThat((DomainEvent d) -> d instanceof StoreOrderCancelled e
                    && sub.equals(e.storeOrderNo()) && payNo.equals(e.payGroupNo())
                    && "CANCEL".equals(e.event()) && reason.equals(e.reason())));
        }
    }

    private String placeOrder(String phone, String key) throws Exception {
        return placeOrderAs(TestLogin.consumer(mvc(), json, otpStore, phone), key);
    }

    private String placeOrderAs(String token, String key) throws Exception {
        mvc().perform(post("/mp/cart/add").header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"goodsNo\":\"G0002\",\"skuNo\":\"SK0003\",\"qty\":1}"))
                .andExpect(status().isOk());
        String body = mvc().perform(post("/mp/order").header("Authorization", "Bearer " + token)
                        .header("Idempotency-Key", key).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"fulfillment\":\"STORE_PICKUP\",\"pickupNo\":\"PP0001\"}"))
                .andExpect(jsonPath("$.code").value(0)).andReturn().getResponse().getContentAsString();
        return json.readTree(body).get("data").get("payOrderNo").asString();
    }

    private String paymentStatus(String payNo) {
        return jdbc.queryForObject("select status from ord_pay_group where pay_group_no = ?", String.class, payNo);
    }
}
