package ai.neargo.shop.storedvalue.dto;

/** 储值付款的出参。金额是最小货币单位，时间是毫秒时间戳。 */
public final class StoredValuePaymentVOs {

    private StoredValuePaymentVOs() {
    }

    /**
     * 店员看的一笔付款。
     *
     * @param status     {@code WAIT_CONFIRM} 等顾客确认 / {@code PROCESSING} 顾客已确认、正在入账 / {@code SUCCEEDED} 已付 /
     *                   {@code REJECTED} 顾客点了不付 / {@code CANCELLED} 已撤回 / {@code EXPIRED} 已过期 /
     *                   {@code REFUNDING} 正在退回余额 / {@code REFUNDED} 已退回余额
     * @param confirmUrl 顾客扫码打开的确认页；没配地址时为空，端上自己拼
     */
    public record PaymentVO(String paymentNo, String status, String storeOrderNo, long amountMinor, String currency,
                            Long expireAt, String confirmUrl) {
    }

    /**
     * 顾客的确认页；不分本金和赠金。
     *
     * @param balanceMinor      现在的余额
     * @param balanceAfterMinor 确认后剩多少；已经付完的等于现在的余额
     */
    public record MyPaymentVO(String paymentNo, String status, String storeNo, String storeName, String storeOrderNo,
                              String currency, long orderAmountMinor, long amountMinor, long balanceMinor,
                              long balanceAfterMinor, Long expireAt) {
    }

    /** @param balanceMinor 现在的余额 */
    public record ConfirmVO(String paymentNo, String status, long balanceMinor) {
    }
}
