package ai.neargo.shop.storedvalue.dto;

/** 储值充值的出参。金额是最小货币单位，时间是毫秒时间戳。 */
public final class StoredValueRechargeVOs {

    private StoredValueRechargeVOs() {
    }

    /**
     * @param status       {@code WAIT_COLLECTION} 待收款 / {@code SUBMITTED} 已收款、正在入账 / {@code CREDITED} 已入账 /
     *                     {@code CANCELLED} 已取消 / {@code REVERSING} 正在撤销 / {@code REVERSED} 已撤销
     * @param balanceMinor 入账后的账户余额（本金加赠金），没入账时为空
     */
    public record RechargeVO(String rechargeNo, String status, String planNo, String planTitle, long principalMinor,
                             long bonusMinor, String currency, String collectionMethod, String collectionNote,
                             String paymentRecordNo, String accountNo, Long balanceMinor, Long createdAt,
                             Long receivedAt, Long creditedAt, Long reversedAt, String closeReason) {
    }
}
