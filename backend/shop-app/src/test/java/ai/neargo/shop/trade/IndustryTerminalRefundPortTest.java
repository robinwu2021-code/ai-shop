package ai.neargo.shop.trade;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.settle.StoreTerminalRefundPort;
import ai.neargo.shop.spi.trade.IndustryOrderRefundPort;
import ai.neargo.shop.spi.trade.IndustryOrderRefundPort.Command;
import ai.neargo.shop.spi.trade.IndustryOrderRefundPort.View;
import ai.neargo.shop.spi.trade.IndustryTerminalRefundPort;
import ai.neargo.shop.spi.trade.IndustryTerminalRefundPort.Attempt;
import ai.neargo.shop.trade.service.StoreOrderSettlementService;
import ai.neargo.shop.trade.service.StoreTerminalRefundService;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/** 行业单退款里刷卡各笔的申请号（TDD-美业核心流程补齐-第三批「终端退款」）：退款计划与终端申请走真实的统一退款，支付通道与落帐是替身。 */
@SpringBootTest
@ActiveProfiles("test")
class IndustryTerminalRefundPortTest {
    private static final String E = "TRE", S = "TRS";

    @Autowired private IndustryTerminalRefundPort port;
    @Autowired private IndustryOrderRefundPort refunds;
    @Autowired private StoreTerminalRefundService terminalRefunds;
    @Autowired private JdbcTemplate jdbc;
    @MockitoBean private StoreTerminalRefundPort channel;
    /** 退款落帐不在本测试内，它的 UPDATE … JOIN 也只有 MySQL 跑得了 */
    @MockitoBean private StoreOrderSettlementService settlements;

    @BeforeEach
    void channelAccepts() {
        when(channel.prepare(any())).thenAnswer(call -> {
            StoreTerminalRefundPort.Prepare c = call.getArgument(0);
            return new StoreTerminalRefundPort.Prepared("RF-" + c.outRefundNo(), "RF-" + c.outRefundNo(), "REFUND", true,
                    c.amountMinor(), Instant.now().plusSeconds(1800));
        });
    }

    @Test
    @DisplayName("混合付款：刷卡两笔各有一个申请号，现金没有；只读本地，不问通道")
    void everyCardPaymentHasItsOwnAttempt() {
        String so = order();
        String card1 = card(so, 300), card2 = card(so, 400);
        cash(so, 200);
        var view = refund(so, 900, "K1");
        assertThat(view.legs()).extracting(IndustryOrderRefundPort.Leg::outcome)
                .containsExactlyInAnyOrder("TERMINAL_REQUIRED", "TERMINAL_REQUIRED", "CASH_TO_RETURN");
        clearInvocations(channel);

        assertThat(attempts(so, view)).containsExactlyInAnyOrder(
                new Attempt(card1, attemptNo(card1), "PREPARED"), new Attempt(card2, attemptNo(card2), "PREPARED"));
        verifyNoInteractions(channel);
    }

    @ParameterizedTest
    @CsvSource({"PREPARING,PREPARING", "UNKNOWN,UNKNOWN", "PREPARED,PREPARED", "PROCESSING,PROCESSING",
        "SUCCEEDED,SUCCEEDED", "FAILED,FAILED", "EXPIRED,EXPIRED", "NEW_STATE,UNKNOWN", "'',UNKNOWN"})
    @DisplayName("终端退款的每个状态各有归属；不认识的按结果不明，不当成功")
    void everyStatusIsMapped(String stored, String expected) {
        String so = order();
        String pay = card(so, 300);
        var view = refund(so, 300, "K1");
        jdbc.update("UPDATE ord_terminal_refund SET status=? WHERE pay_order_no=?", stored, pay);
        assertThat(attempts(so, view)).extracting(Attempt::status).containsExactly(expected);
    }

    @Test
    @DisplayName("别的商家、门店、订单、退款号都查不到")
    void nothingOutsideTheExactRefund() {
        String so = order(), other = order();
        card(so, 300);
        card(other, 300);
        var view = refund(so, 300, "K1");
        var otherView = refund(other, 300, "K1");
        assertThat(attempts(so, view)).hasSize(1);
        assertThat(port.attempts("OTHER", S, so, view.refundNo())).isEmpty();
        assertThat(port.attempts(E, "OTHER", so, view.refundNo())).isEmpty();
        assertThat(port.attempts(E, S, other, view.refundNo())).isEmpty();
        assertThat(port.attempts(E, S, so, otherView.refundNo())).isEmpty();
        assertThat(port.attempts(E, S, so, "SRX-NONE")).isEmpty();
        assertThat(port.attempts(E, S, so, null)).isEmpty();
    }

    @Test
    @DisplayName("没有刷卡的退款是空表")
    void cashOnlyRefundHasNone() {
        String so = order();
        cash(so, 300);
        assertThat(attempts(so, refund(so, 300, "K1"))).isEmpty();
    }

    @Test
    @DisplayName("同一笔收款申请过几次：各次退款只给自己那一次的，订单页另外发起的不混进来")
    void onlyTheAttemptOfThisRefund() {
        String so = order();
        String pay = card(so, 1000);
        var first = refund(so, 300, "K1");
        String expired = attemptNo(pay);
        jdbc.update("UPDATE ord_terminal_refund SET status='EXPIRED' WHERE refund_attempt_no=?", expired);
        assertThat(refunds.get(E, S, so, first.refundNo()).status()).isEqualTo("FAILED");

        var second = refund(so, 300, "K2");
        var direct = terminalRefunds.create(new StoreTerminalRefundService.Scope(E, S, "OP1", true), so,
                new StoreTerminalRefundService.CreateCmd("DIRECT-" + so, pay, 100, "AUTO", "订单页", null));

        assertThat(attempts(so, first)).containsExactly(new Attempt(pay, expired, "EXPIRED"));
        assertThat(attempts(so, second)).singleElement().satisfies(a -> {
            assertThat(a.payOrderNo()).isEqualTo(pay);
            assertThat(a.refundAttemptNo()).isNotIn(expired, direct.refundAttemptNo());
            assertThat(a.status()).isEqualTo("PREPARED");
        });
    }

    @Test
    @DisplayName("通道超时是结果不明、明确拒绝是没退成，都查得到申请号")
    void unknownAndRejectedAttemptsAreStillFound() {
        String slow = order(), refused = order();
        card(slow, 300);
        card(refused, 300);
        doThrow(new IllegalStateException("timeout")).when(channel).prepare(any());
        assertThat(attempts(slow, refund(slow, 300, "K1"))).extracting(Attempt::status).containsExactly("UNKNOWN");
        doThrow(BizException.of(ErrorCode.PAY_APP_REFUND_LIMIT)).when(channel).prepare(any());
        assertThat(attempts(refused, refund(refused, 300, "K1"))).extracting(Attempt::status)
                .containsExactly("FAILED");
    }

    @Test
    @DisplayName("申请已落库、还没回填到退款计划上（送出途中断掉）：照样查得到")
    void attemptIsFoundBeforeThePlanKnowsItsNumber() {
        String so = order();
        String pay = card(so, 300);
        var view = refund(so, 300, "K1");
        jdbc.update("UPDATE ord_terminal_refund SET status='PREPARING',refund_no=NULL WHERE pay_order_no=?", pay);
        jdbc.update("UPDATE ord_refund_obligation SET state='PENDING',authority_proof=NULL WHERE execution_no=?",
                view.refundNo());
        assertThat(attempts(so, view)).containsExactly(new Attempt(pay, attemptNo(pay), "PREPARING"));
    }

    // ------------------------------------------------------------------ 夹具

    private List<Attempt> attempts(String so, View view) {
        return port.attempts(E, S, so, view.refundNo());
    }

    private View refund(String so, long amount, String key) {
        return refunds.refund(new Command(E, S, "OP1", so, null, amount, "售后", key + so));
    }

    private String attemptNo(String pay) {
        return jdbc.queryForObject("SELECT refund_attempt_no FROM ord_terminal_refund WHERE pay_order_no=?",
                String.class, pay);
    }

    /** 付清的门店订单；收款由 {@link #card}、{@link #cash} 补 */
    private String order() {
        String so = "SO" + UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        jdbc.update("INSERT INTO ord_store_order (store_order_no, pay_group_no, tenant_no, entity_no, store_no, user_no,"
                + " status, fulfillment, pay_amount, goods_amount, freight_amount, admission_kind, customer_kind, caller,"
                + " order_kind, identity_revision, inventory_lifecycle_version, order_channel, currency, created_at,"
                + " updated_at) VALUES (?, ?, 'MAIN', ?, ?, 'U-TR', 'WAIT_FULFILL', 'DINE_IN', 1000, 1000, 0,"
                + " 'LEGACY_FUNDED', 'USER', 'FOOD', 'NORMAL', 1, 2, 'ONLINE', 'CNY', CURRENT_TIMESTAMP,"
                + " CURRENT_TIMESTAMP)", so, "PG" + so, E, S);
        return so;
    }

    private String card(String so, long amount) {
        String pay = pay(so, amount, "STORE_COLLECT", "CARD");
        String attempt = "TPA" + pay.substring(3);
        jdbc.update("INSERT INTO ord_terminal_payment (tenant_no, attempt_no, entity_no, store_no, store_order_no,"
                + " terminal_no, entry, pay_order_no, amount_minor, currency, status, idem_key, request_sha256,"
                + " expire_at, paid_minor, refunded_minor)"
                + " VALUES ('MAIN', ?, ?, ?, ?, 'T1', 'TERMINAL_READER', ?, ?, 'CNY', 'SUCCEEDED', ?, ?,"
                + " CURRENT_TIMESTAMP, ?, 0)", attempt, E, S, so, pay, amount, attempt, "0".repeat(64), amount);
        return pay;
    }

    private void cash(String so, long amount) {
        pay(so, amount, "OFFLINE", "CASH");
    }

    private String pay(String so, long amount, String source, String method) {
        String id = UUID.randomUUID().toString().replace("-", "").substring(0, 16), pay = "PAY" + id;
        jdbc.update("INSERT INTO ord_payment (tenant_no, entity_no, store_no, record_no, amount_minor, currency,"
                + " store_order_no, biz_type, biz_no, source, purpose, status, method, pay_order_no, request_key,"
                + " offline_request_hash, received_at) VALUES ('MAIN', ?, ?, ?, ?, 'CNY', ?, 'SUB_ORDER', ?, ?, 'PAY',"
                + " 'CONFIRMED', ?, ?, ?, ?, CURRENT_TIMESTAMP)", E, S, "R" + id, amount, so, so, source, method, pay,
                "RK" + id, "OFFLINE".equals(source) ? "0".repeat(64) : null);
        return pay;
    }
}
