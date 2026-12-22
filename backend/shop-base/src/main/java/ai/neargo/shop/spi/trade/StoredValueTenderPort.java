package ai.neargo.shop.spi.trade;

import java.time.Instant;

/**
 * storedvalue → trade：储值在门店交易库里的那一半。每个方法自己一个交易库事务，都能重复调用。
 */
public interface StoredValueTenderPort {

    /** 充值收的钱在收款记录里的业务类型（{@code ord_payment.biz_type}） */
    String RECHARGE_BIZ_TYPE = "SV_RECHARGE";

    /** 记一笔充值收款，返回收款记录号；同一张充值单只记一次 */
    String recordRecharge(RechargeReceipt receipt);

    /** 冲正充值收款：原行标已冲正，再记一行负数。还没记过收款的不处理 */
    void reverseRecharge(String entityNo, String storeNo, String rechargeNo, String operatorNo, Instant at);

    /** @param method {@code CASH} 或 {@code TRANSFER} */
    record RechargeReceipt(String entityNo, String storeNo, String rechargeNo, String method, long amountMinor,
                           String currency, String note, String operatorNo, Instant receivedAt) {
    }
}
