package ai.neargo.shop.trade.order.policy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.user.MerchantQueryPort;
import ai.neargo.shop.trade.entity.OrdOrder;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.order.StoreOrderValues.Admission;
import ai.neargo.shop.trade.order.StoreOrderValues.Caller;
import ai.neargo.shop.trade.order.StoreOrderValues.Kind;
import ai.neargo.shop.trade.order.machine.payment.PaymentContext;
import ai.neargo.shop.trade.order.machine.payment.PaymentEvent;
import ai.neargo.shop.trade.order.machine.payment.PaymentMachine;
import ai.neargo.shop.trade.order.machine.payment.PaymentStatus;
import ai.neargo.shop.trade.order.mapper.PaymentMapper;
import ai.neargo.shop.trade.order.mapper.StoreOrderMapper;
import ai.neargo.shop.trade.order.statemachine.Actor;
import ai.neargo.shop.trade.service.StoreOrderSettlementService;
import ai.neargo.shop.trade.service.StoreTerminalPaymentService;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

/** 能不能取消的那一个判断（TDD-取消未付单关支付单 §7）：逐状态、逐身份对照支付单状态机，再逐条看它自己加的限制 */
class PaymentImpactPolicyCancelTest {
    private final StoreTerminalPaymentService attempts = mock(StoreTerminalPaymentService.class);
    private final StoreOrderSettlementService settlements = mock(StoreOrderSettlementService.class);
    private final PaymentImpactPolicy policy = policy();

    @Test
    @DisplayName("状态与支付单状态机一致；唯一的差别是平台和商家不能取消积分还在预占的单")
    void statusesFollowThePaymentMachine() {
        for (PaymentStatus status : PaymentStatus.values()) {
            for (Actor actor : List.of(Actor.BUYER, Actor.PLATFORM, Actor.MERCHANT)) {
                boolean machine = PaymentMachine.MACHINE.allowed(status, actor, new PaymentContext(false, true, true, false))
                        .contains(PaymentEvent.CANCEL);
                boolean expected = machine && !(actor != Actor.BUYER && status == PaymentStatus.POINTS_PENDING);
                assertThat(policy.cancelRefusal(set(status.name(), sub()), actor).isEmpty())
                        .as("%s %s", actor, status).isEqualTo(expected);
            }
        }
    }

    @Test
    @DisplayName("后付点菜单、有一张订单已不是待付款：状态不允许")
    void postpayAndMovedOrdersAreRefused() {
        var postpay = sub();
        postpay.setInventoryLifecycleVersion(3);
        assertRefused(set(OrdOrder.WAIT_PAY, postpay), ErrorCode.ORDER_STATE_ILLEGAL);
        var moved = sub();
        moved.setStatus(OrdSubOrder.WAIT_FULFILL);
        assertRefused(set(OrdOrder.WAIT_PAY, sub(), moved), ErrorCode.ORDER_STATE_ILLEGAL);
    }

    @Test
    @DisplayName("不是顾客自助下的单：只有还没登记收款的待当面收款单能取消，与落库那条 SQL 的条件一致")
    void otherAdmissionsOnlyCancelBeforeAReceiptIsDeclared() {
        var waiting = set(OrdOrder.WAIT_OFFLINE_PAY, sub());
        waiting.payment().setAdmissionKind(Admission.MANUAL_OFFLINE);
        assertThat(policy.cancelRefusal(waiting, Actor.PLATFORM)).isEmpty();
        waiting.payment().setReceiptProvenance("MANUAL_DECLARATION");
        assertRefused(waiting, ErrorCode.ORDER_STATE_ILLEGAL);
        for (String kind : List.of(Admission.MANUAL_OFFLINE, Admission.STORE_SALE)) {
            var online = set(OrdOrder.WAIT_PAY, sub());
            online.payment().setAdmissionKind(kind);
            assertRefused(online, ErrorCode.ORDER_STATE_ILLEGAL);
        }
    }

    @Test
    @DisplayName("行业先付单有收款没了结、或已收了款：收款中；商城单不受影响")
    void collectingIndustryOrdersAreRefused() {
        when(attempts.hasActive(anyString())).thenReturn(true);
        assertRefused(set(OrdOrder.WAIT_PAY, prepay()), ErrorCode.STORE_ORDER_COLLECTION_PENDING);
        assertThat(policy.cancelRefusal(set(OrdOrder.WAIT_PAY, sub()), Actor.BUYER)).isEmpty();
        when(attempts.hasActive(anyString())).thenReturn(false);
        when(settlements.paidMinor(any(), any(), any(), any())).thenReturn(1L);
        assertRefused(set(OrdOrder.WAIT_PAY, prepay()), ErrorCode.STORE_ORDER_COLLECTION_PENDING);
        when(settlements.paidMinor(any(), any(), any(), any())).thenReturn(0L);
        assertThat(policy.cancelRefusal(set(OrdOrder.WAIT_PAY, prepay()), Actor.PLATFORM)).isEmpty();
    }

    private void assertRefused(PaymentImpactPolicy.PaymentSet set, ErrorCode code) {
        for (Actor actor : List.of(Actor.BUYER, Actor.PLATFORM, Actor.MERCHANT)) {
            assertThat(policy.cancelRefusal(set, actor)).as(actor.name()).contains(code);
        }
    }

    private PaymentImpactPolicy policy() {
        var beans = new StaticListableBeanFactory();
        beans.addBean("attempts", attempts);
        beans.addBean("settlements", settlements);
        return new PaymentImpactPolicy(mock(PaymentMapper.class), mock(StoreOrderMapper.class),
                mock(MerchantQueryPort.class), beans.getBeanProvider(StoreTerminalPaymentService.class),
                beans.getBeanProvider(StoreOrderSettlementService.class));
    }

    private static PaymentImpactPolicy.PaymentSet set(String status, OrdSubOrder... subs) {
        var payment = new OrdOrder();
        payment.setPayGroupNo("PG");
        payment.setStatus(status);
        payment.setAdmissionKind(Admission.LEGACY_FUNDED);
        return new PaymentImpactPolicy.PaymentSet(payment, List.of(subs));
    }

    private static OrdSubOrder sub() {
        var sub = new OrdSubOrder();
        sub.setStoreOrderNo("SO");
        sub.setStatus(OrdSubOrder.WAIT_PAY);
        sub.setInventoryLifecycleVersion(2);
        return sub;
    }

    private static OrdSubOrder prepay() {
        var sub = sub();
        sub.setCaller(Caller.FOOD);
        sub.setAdmissionKind(Admission.LEGACY_FUNDED);
        sub.setOrderKind(Kind.NORMAL);
        return sub;
    }
}
