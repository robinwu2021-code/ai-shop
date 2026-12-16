package ai.neargo.shop.trade.order.machine;

import static ai.neargo.shop.trade.order.machine.order.OrderStatus.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.trade.order.machine.order.OrderContext;
import ai.neargo.shop.trade.order.machine.order.OrderEvent;
import ai.neargo.shop.trade.order.machine.order.OrderMachine;
import ai.neargo.shop.trade.order.machine.order.OrderStatus;
import ai.neargo.shop.trade.order.machine.order.StoreOrderGuards;
import ai.neargo.shop.trade.order.statemachine.Actor;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 订单改造 K1：门店订单新加的迁移（订单状态机-2026-12-15 §1.1）与操作守卫（§1.2），每条一测。 */
class StoreOrderMachineK1Test {

    private static final OrderContext OK = OrderContext.authorizedOnly();

    private static OrderStatus fire(OrderStatus from, OrderEvent e, Actor a, OrderContext c) {
        return OrderMachine.MACHINE.fire(from, e, a, c).to();
    }

    private static void rejected(OrderStatus from, OrderEvent e, Actor a, OrderContext c) {
        assertThatThrownBy(() -> fire(from, e, a, c)).isInstanceOf(BizException.class);
    }

    @Test
    @DisplayName("S1 启动结帐 → 待付款；S2 平台单导入 → 待履约；顾客不能导入平台单")
    void creation() {
        assertThat(fire(null, OrderEvent.PLACE, Actor.MERCHANT, OK)).isEqualTo(WAIT_PAY);
        assertThat(fire(null, OrderEvent.PLACE, Actor.BUYER, OK)).isEqualTo(WAIT_PAY);
        assertThat(fire(null, OrderEvent.CHANNEL_IMPORTED, Actor.CHANNEL, OK)).isEqualTo(WAIT_FULFILL);
        rejected(null, OrderEvent.CHANNEL_IMPORTED, Actor.BUYER, OK);
    }

    @Test
    @DisplayName("★★★ P1 付清：结帐即交付 → 已完成；服务类 → 履约中；其余 → 待履约；没付清被拒")
    void paid() {
        assertThat(fire(WAIT_PAY, OrderEvent.PAID, Actor.SYSTEM, OK.withPayment(true, true))).isEqualTo(COMPLETED);
        assertThat(fire(WAIT_PAY, OrderEvent.PAID, Actor.SYSTEM,
                OK.withPayment(true, false).withServiceClass(true))).isEqualTo(FULFILLING);
        assertThat(fire(WAIT_PAY, OrderEvent.PAID, Actor.SYSTEM, OK.withPayment(true, false))).isEqualTo(WAIT_FULFILL);
        rejected(WAIT_PAY, OrderEvent.PAID, Actor.SYSTEM, OK.withPayment(false, true));
        rejected(WAIT_FULFILL, OrderEvent.PAID, Actor.SYSTEM, OK.withPayment(true, true));
        rejected(WAIT_PAY, OrderEvent.PAID, Actor.MERCHANT, OK.withPayment(true, true));
    }

    @Test
    @DisplayName("★★ P2 店员、顾客取消：收过钱或有收款在等结果时被拒；级联取消不变")
    void cancel() {
        assertThat(fire(WAIT_PAY, OrderEvent.CANCEL, Actor.MERCHANT, OK)).isEqualTo(CANCELLED);
        assertThat(fire(WAIT_PAY, OrderEvent.CANCEL, Actor.BUYER, OK)).isEqualTo(CANCELLED);
        assertThat(fire(WAIT_PAY, OrderEvent.CANCEL, Actor.SYSTEM, OK)).isEqualTo(CANCELLED);
        rejected(WAIT_PAY, OrderEvent.CANCEL, Actor.MERCHANT, OK.withCollectionPending(true));
        rejected(WAIT_FULFILL, OrderEvent.CANCEL, Actor.MERCHANT, OK);
    }

    @Test
    @DisplayName("P3 逾期只在过了截止时间时；P4 合并支付单取消、逾期级联到已取消")
    void timeoutAndGroup() {
        assertThat(fire(WAIT_PAY, OrderEvent.PAY_TIMEOUT, Actor.SYSTEM, OK.withDeadlinePassed(true))).isEqualTo(CANCELLED);
        rejected(WAIT_PAY, OrderEvent.PAY_TIMEOUT, Actor.SYSTEM, OK);
        assertThat(fire(WAIT_PAY, OrderEvent.GROUP_CANCELLED, Actor.SYSTEM, OK)).isEqualTo(CANCELLED);
        assertThat(fire(WAIT_PAY, OrderEvent.GROUP_CLOSED, Actor.SYSTEM, OK)).isEqualTo(CANCELLED);
        rejected(WAIT_FULFILL, OrderEvent.GROUP_CANCELLED, Actor.SYSTEM, OK);
    }

    @Test
    @DisplayName("P5 积分确认、O3b 已备好：状态不变；有进行中售后不许点已备好")
    void stays() {
        assertThat(fire(WAIT_PAY, OrderEvent.POINTS_READY, Actor.SYSTEM, OK)).isEqualTo(WAIT_PAY);
        assertThat(fire(WAIT_FULFILL, OrderEvent.READY, Actor.MERCHANT, OK)).isEqualTo(WAIT_FULFILL);
        rejected(WAIT_FULFILL, OrderEvent.READY, Actor.MERCHANT, OK.withOpenAfterSale(true));
        rejected(FULFILLING, OrderEvent.READY, Actor.MERCHANT, OK);
    }

    @Test
    @DisplayName("★★ O12 拒单、商家取消：还没备货才行；平台取消由渠道回调")
    void reject() {
        assertThat(fire(WAIT_FULFILL, OrderEvent.REJECT, Actor.MERCHANT, OK)).isEqualTo(CANCELLED);
        assertThat(fire(WAIT_FULFILL, OrderEvent.MERCHANT_CANCEL, Actor.MERCHANT, OK)).isEqualTo(CANCELLED);
        assertThat(fire(WAIT_FULFILL, OrderEvent.PLATFORM_CANCEL, Actor.CHANNEL, OK)).isEqualTo(CANCELLED);
        rejected(WAIT_FULFILL, OrderEvent.REJECT, Actor.MERCHANT, OK.withPrepared(true));
        rejected(FULFILLING, OrderEvent.REJECT, Actor.MERCHANT, OK);
        rejected(WAIT_FULFILL, OrderEvent.PLATFORM_CANCEL, Actor.MERCHANT, OK);
    }

    @Test
    @DisplayName("§1.2 操作守卫：收款、取消、退款、拒单、补印；旧行短写也认")
    void guards() {
        assertThat(StoreOrderGuards.canCollect("WAIT_PAY", false)).isTrue();
        assertThat(StoreOrderGuards.canCollect("TO_PAY", false)).isTrue();
        assertThat(StoreOrderGuards.canCollect("WAIT_PAY", true)).isFalse();
        assertThat(StoreOrderGuards.canCancel("WAIT_PAY", true)).isFalse();
        assertThat(StoreOrderGuards.canCancel("COMPLETED", false)).isFalse();
        assertThat(StoreOrderGuards.canRefund("TO_FULFILL", 100, false)).isTrue();
        assertThat(StoreOrderGuards.canRefund("COMPLETED", 0, false)).isFalse();
        assertThat(StoreOrderGuards.canRefund("COMPLETED", 100, true)).isFalse();
        assertThat(StoreOrderGuards.canRefund("WAIT_PAY", 100, false)).isFalse();
        assertThat(StoreOrderGuards.canReject("WAIT_FULFILL", false)).isTrue();
        assertThat(StoreOrderGuards.canReject("WAIT_FULFILL", true)).isFalse();
        assertThat(StoreOrderGuards.canReprint("COMPLETED")).isTrue();
        assertThat(StoreOrderGuards.canReprint("WAIT_PAY")).isFalse();
        assertThat(StoreOrderGuards.canReprint("CANCELLED")).isFalse();
        assertThat(StoreOrderGuards.canReprint("BOGUS")).isFalse();
    }
}
