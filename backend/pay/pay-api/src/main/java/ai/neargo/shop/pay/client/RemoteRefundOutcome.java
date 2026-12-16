package ai.neargo.shop.pay.client;

/**
 * near-pay 退款单状态在 ai-shop 这一侧的三种结论（TDD-扫码付款与退款统一 AS-3）。
 * 收款码退款、商城退款、迟到款退回都按这里判，不再各写一份 switch。
 * 没认出的状态（申请中、复核中、已受理……）一律当处理中，宁可再查也不误判成功或失败。
 */
public enum RemoteRefundOutcome {
    SUCCEEDED, FAILED, PROCESSING;

    public static RemoteRefundOutcome of(String remoteStatus) {
        if (remoteStatus == null) return PROCESSING;
        return switch (remoteStatus) {
            case "SUCCEEDED" -> SUCCEEDED;
            case "FAILED", "REJECTED", "CLOSED" -> FAILED;
            default -> PROCESSING;
        };
    }
}
