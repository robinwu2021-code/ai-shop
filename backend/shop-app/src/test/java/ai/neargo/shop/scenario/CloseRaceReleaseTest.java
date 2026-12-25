package ai.neargo.shop.scenario;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.event.DomainEvent;
import ai.neargo.shop.event.OutboxEventBus;
import ai.neargo.shop.spi.marketing.CouponPort;
import ai.neargo.shop.spi.pay.PaymentPort;
import ai.neargo.shop.spi.trade.OrderEvents.StoreOrderCancelled;
import ai.neargo.shop.spi.trade.OrderLogAction;
import ai.neargo.shop.spi.trade.StatusNote;
import ai.neargo.shop.support.FakeNearPay;
import ai.neargo.shop.support.TestLogin;
import ai.neargo.shop.trade.entity.OrdOrder;
import ai.neargo.shop.trade.order.entity.OrdPaymentResolution;
import ai.neargo.shop.trade.order.machine.payment.PaymentStatus;
import ai.neargo.shop.trade.order.mapper.PaymentMapper;
import ai.neargo.shop.trade.order.statemachine.Actor;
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
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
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
    @MockitoSpyBean
    private FakeNearPay nearPay;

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
        // 关单原因是包内的 CloseCause；到点关单用的是它的 TIMED_OUT
        Class<?> causeType = Class.forName("ai.neargo.shop.trade.service.impl.CloseCause");
        var timedOut = causeType.getDeclaredField("TIMED_OUT");
        timedOut.setAccessible(true);
        var m = target.getClass().getDeclaredMethod("closeOne", OrdOrder.class, causeType);
        m.setAccessible(true);
        assertThat(m.invoke(target, stale, timedOut.get(null))).isEqualTo(false);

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
        for (String no : subs) {
            assertThat(jdbc.queryForObject("SELECT operator_type FROM ord_status_log WHERE sub_order_no=?"
                    + " AND event='CANCEL'", String.class, no)).as("记下是顾客取消的").isEqualTo("USER");
        }
    }

    @Test
    @DisplayName("★★★ 平台代客取消未付单同样发取消事件（event=CANCEL）")
    void platformCancelPublishesStoreOrderCancelled() throws Exception {
        String payNo = placeOrder("13400152004", "cancel-by-platform-event");
        var subs = subOrderNos(payNo);

        orderService.cancelByPlatform(payNo, "顾客来电", "OP1");

        assertCancelPublished(payNo, subs, "顾客来电");
    }

    @Test
    @DisplayName("★★★ 逾期关单、买家取消、平台代取消都关掉在线支付单，各关一次")
    void everyUnpaidCloseAlsoClosesThePayOrder() throws Exception {
        String expired = payingOrder("13400152011", "close-pay-timeout");
        orderService.closeUnpaid(expired, "支付超时");
        verifyPayOrderClosed(expired, PaymentPort.MALL_ORDER, "支付超时");

        String token = TestLogin.consumer(mvc(), json, otpStore, "13400152012");
        String byBuyer = placeOrderAs(token, "close-pay-buyer");
        startPay(token, byBuyer);
        cancelAs(token, byBuyer, "不想要了");
        verifyPayOrderClosed(byBuyer, PaymentPort.MALL_ORDER, "不想要了");

        String byPlatform = payingOrder("13400152013", "close-pay-platform");
        orderService.cancelByPlatform(byPlatform, "顾客来电", "OP1");
        verifyPayOrderClosed(byPlatform, PaymentPort.MALL_ORDER, "顾客来电");
    }

    @Test
    @DisplayName("行业来源的单被取消：按行业单的业务类型关，不按商城单")
    void cancellingAnIndustryOrderClosesItsOwnPayOrderType() throws Exception {
        String payNo = placeOrder("13400152014", "close-pay-industry");
        jdbc.update("INSERT INTO ord_industry_order_source (tenant_no, order_no, sub_order_no, entity_no, store_no,"
                + " buyer_no, actor_no, source_system, source_type, source_no, source_version, source_hash, quote_no,"
                + " confirmation_digest, request_hash, order_mode, status, created_at, updated_at)"
                + " SELECT tenant_no, pay_group_no, store_order_no, entity_no, COALESCE(store_no, 'S'), user_no, user_no,"
                + " 'FOOD', 'CART', store_order_no, 1, ?, 'PQ', ?, ?, 'PREPAY', 'BOUND', CURRENT_TIMESTAMP,"
                + " CURRENT_TIMESTAMP FROM ord_store_order WHERE pay_group_no = ?",
                "a".repeat(64), "b".repeat(64), "c".repeat(64), payNo);

        orderService.cancelByPlatform(payNo, "顾客来电", "OP1");

        verifyPayOrderClosed(payNo, PaymentPort.FOOD_CHECK, "顾客来电");
        verify(nearPay, never()).closePayment(eq(PaymentPort.MALL_ORDER), eq(payNo), any(), any());
    }

    @Test
    @DisplayName("待当面收款的单从没建过在线支付单：取消时不去找支付服务")
    void cancellingAnOfflineOrderDoesNotCallThePaymentService() throws Exception {
        String payNo = placeOrder("13400152015", "close-pay-offline");
        jdbc.update("update ord_pay_group set status = ? where pay_group_no = ?",
                PaymentStatus.WAIT_OFFLINE_PAY.name(), payNo);

        orderService.cancelByPlatform(payNo, "顾客来电", "OP1");

        assertThat(paymentStatus(payNo)).isEqualTo("CANCELLED");
        verifyPayOrderUntouched(payNo);
    }

    @Test
    @DisplayName("★★★ 取消拿着旧数据、付款刚落库：取消失败，支付单不关、券不释放、订单仍已付")
    void cancelLosesToPayment() throws Exception {
        String payNo = payingOrder("13400152016", "cancel-race");
        OrdOrder stale = orderMapper.selectOne(Wrappers.<OrdOrder>lambdaQuery().eq(OrdOrder::getPayGroupNo, payNo));
        payCallback(payNo, "tx-cancel-race");
        assertThat(paymentStatus(payNo)).isEqualTo("PAID");

        Object target = ((org.springframework.aop.framework.Advised) orderService).getTargetSource().getTarget();
        var m = target.getClass().getDeclaredMethod("cancelPayment", OrdOrder.class, String.class, Actor.class,
                String.class, StatusNote.class);
        m.setAccessible(true);
        assertThatThrownBy(() -> m.invoke(target, stale, "不想要了", Actor.BUYER, stale.getUserNo(),
                OrderLogAction.ORDER_CANCELLED_BY_BUYER.note("不想要了")))
                .hasCauseInstanceOf(BizException.class);

        assertThat(paymentStatus(payNo)).isEqualTo("PAID");
        verify(couponPort, never()).release(payNo);
        verifyPayOrderUntouched(payNo);
    }

    @Test
    @DisplayName("★★★ 取消中途失败回滚：订单还能付，支付单也不能关（关支付单在提交之后）")
    void rolledBackCancelLeavesThePayOrderOpen() throws Exception {
        String payNo = payingOrder("13400152017", "cancel-rollback");
        doThrow(new IllegalStateException("coupon down")).when(couponPort).release(payNo);
        try {
            assertThatThrownBy(() -> orderService.cancelByPlatform(payNo, "顾客来电", "OP1"))
                    .isInstanceOf(IllegalStateException.class);
        } finally {
            reset(couponPort);
        }

        assertThat(paymentStatus(payNo)).isEqualTo("WAIT_PAY");
        verifyPayOrderUntouched(payNo);
    }

    @Test
    @DisplayName("★★★ 顾客已在支付侧付成、结果还没到就取消：订单已取消不复活，随后到的钱记成晚到付款")
    void paymentThatBeatTheCancelIsKeptAsLate() throws Exception {
        String token = TestLogin.consumer(mvc(), json, otpStore, "13400152018");
        String payNo = placeOrderAs(token, "cancel-after-paid");
        startPay(token, payNo);
        assertThat(nearPay.markPaid(payNo)).isNotNull();

        cancelAs(token, payNo, "不想要了");
        verifyPayOrderClosed(payNo, PaymentPort.MALL_ORDER, "不想要了");
        var paid = nearPay.paid(payNo);
        assertThatThrownBy(() -> orderService.markPaid(payNo, paid.payChannel(), paid.tradeNo()))
                .isInstanceOf(BizException.class);

        assertThat(paymentStatus(payNo)).isEqualTo("CANCELLED");
        assertThat(jdbc.queryForList("select reason from ord_payment_resolution where pay_no = ?", String.class, payNo))
                .containsExactly(OrdPaymentResolution.LATE_PAYMENT);
    }

    @Test
    @DisplayName("支付服务关不掉（不可达、结果不明）不影响取消：订单照样已取消")
    void failingToCloseThePayOrderDoesNotFailTheCancel() throws Exception {
        String token = TestLogin.consumer(mvc(), json, otpStore, "13400152019");
        String payNo = placeOrderAs(token, "cancel-pay-down");
        startPay(token, payNo);
        doThrow(new IllegalStateException("pay down")).when(nearPay).closePayment(any(), eq(payNo), any(), any());

        cancelAs(token, payNo, "不想要了");

        assertThat(paymentStatus(payNo)).isEqualTo("CANCELLED");
    }

    @Test
    @DisplayName("★★★ 买家取消行业先付单：店员已当面收了部分款就拒绝，支付单不关、券不释放")
    void buyerCannotCancelWhileTheCounterHasTakenMoney() throws Exception {
        String token = TestLogin.consumer(mvc(), json, otpStore, "13400152020");
        String payNo = placeOrderAs(token, "cancel-counter-partial");
        startPay(token, payNo);
        jdbc.update("update ord_store_order set caller = 'FOOD', admission_kind = 'LEGACY_FUNDED', order_kind = 'NORMAL'"
                + " where pay_group_no = ?", payNo);
        jdbc.update("INSERT INTO ord_payment (tenant_no, entity_no, store_no, record_no, amount_minor, currency,"
                + " pay_group_no, store_order_no, biz_type, biz_no, source, purpose, status, pay_order_no, pay_channel,"
                + " received_at) SELECT 'MAIN', entity_no, store_no, ?, 1, currency, pay_group_no, store_order_no,"
                + " 'SUB_ORDER', store_order_no, 'STORE_COLLECT', 'PAY', 'CONFIRMED', ?, 'LINEPAY', CURRENT_TIMESTAMP"
                + " FROM ord_store_order WHERE pay_group_no = ?", "R" + payNo, "P" + payNo, payNo);

        mvc().perform(post("/mp/order/" + payNo + "/cancel").header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\"不想要了\"}"))
                .andExpect(jsonPath("$.code").value(ErrorCode.STORE_ORDER_COLLECTION_PENDING.code()));

        assertThat(paymentStatus(payNo)).isEqualTo("WAIT_PAY");
        verify(couponPort, never()).release(payNo);
        verifyPayOrderUntouched(payNo);
    }

    private void verifyPayOrderClosed(String payNo, String bizType, String reason) {
        verify(nearPay).closePayment(eq(bizType), eq(payNo), eq(reason), any());
    }

    private void verifyPayOrderUntouched(String payNo) {
        verify(nearPay, never()).closePayment(any(), eq(payNo), any(), any());
    }

    /** 下单并点了去支付：支付侧已有一张开着的支付单 */
    private String payingOrder(String phone, String key) throws Exception {
        String token = TestLogin.consumer(mvc(), json, otpStore, phone);
        String payNo = placeOrderAs(token, key);
        startPay(token, payNo);
        return payNo;
    }

    private void startPay(String token, String payNo) throws Exception {
        mvc().perform(post("/mp/order/" + payNo + "/pay").header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.code").value(0));
    }

    private void cancelAs(String token, String payNo, String reason) throws Exception {
        mvc().perform(post("/mp/order/" + payNo + "/cancel").header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\"" + reason + "\"}"))
                .andExpect(jsonPath("$.code").value(0));
    }

    private void payCallback(String payNo, String tradeNo) throws Exception {
        mvc().perform(post("/pay/callback/stub").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"outTradeNo\":\"" + payNo + "\",\"transactionId\":\"" + tradeNo
                                + "\",\"sign\":\"stub-secret\"}"))
                .andExpect(status().isOk());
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
