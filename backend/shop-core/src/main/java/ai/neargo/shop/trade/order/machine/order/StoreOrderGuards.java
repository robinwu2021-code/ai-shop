package ai.neargo.shop.trade.order.machine.order;

import ai.neargo.shop.trade.state.TradeStates;

/**
 * 门店订单的操作守卫（订单状态机-2026-12-15 §1.2）：页面按钮能不能点、接口收不收，都先问这里。
 * 状态读库里的值，长名、旧行短写都认（{@link TradeStates#orderStatus}）。
 */
public final class StoreOrderGuards {

    private StoreOrderGuards() {}

    private static OrderStatus of(String stored) {
        try {
            return stored == null ? null : TradeStates.orderStatus(stored);
        } catch (RuntimeException unknown) {
            return null;
        }
    }

    /** 再建一笔收款（刷卡、扫码、付款链接、现金）：待付款，且没有终端尝试在进行中 */
    public static boolean canCollect(String status, boolean terminalAttemptInFlight) {
        return of(status) == OrderStatus.WAIT_PAY && !terminalAttemptInFlight;
    }

    /** 取消订单：待付款，没收过钱，没有收款在等结果 */
    public static boolean canCancel(String status, boolean collectionPending) {
        return of(status) == OrderStatus.WAIT_PAY && !collectionPending;
    }

    /** 退款、换货：已付款的三种状态，可退金额 &gt; 0，没有进行中的售后 */
    public static boolean canRefund(String status, long refundableMinor, boolean openAfterSale) {
        OrderStatus s = of(status);
        return (s == OrderStatus.WAIT_FULFILL || s == OrderStatus.FULFILLING || s == OrderStatus.COMPLETED)
                && refundableMinor > 0 && !openAfterSale;
    }

    /** 拒单、取消线上单：待履约且还没开始备货 */
    public static boolean canReject(String status, boolean prepared) {
        return of(status) == OrderStatus.WAIT_FULFILL && !prepared;
    }

    /** 补印、电子收据、开发票：除待付款、已取消外 */
    public static boolean canReprint(String status) {
        OrderStatus s = of(status);
        return s != null && s != OrderStatus.WAIT_PAY && s != OrderStatus.CANCELLED;
    }
}
