package ai.neargo.shop.spi.trade;

import java.time.Instant;
import java.util.Optional;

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

    /** 入账后出一张充值小票，交给打印中心；同一张充值单只出一张 */
    void printRecharge(RechargeSlip slip);

    /** @param balanceMinor 这笔入账后的余额 */
    record RechargeSlip(String entityNo, String storeNo, String rechargeNo, String accountNo, String currency,
                        long principalMinor, long bonusMinor, long balanceMinor, Instant creditedAt) {
    }

    // ---- 用余额付门店订单 ----

    /** 收款尝试的状态：等顾客确认、已收下、已撤回、已过期 */
    String WAITING = "WAITING";
    String ACCEPTED = "ACCEPTED";
    String CANCELLED = "CANCELLED";
    String EXPIRED = "EXPIRED";

    /** 这个请求号发起过的那一笔；同号换了内容报冲突 */
    Optional<Attempt> replay(String storeNo, String requestId, String payloadHash);

    /**
     * 占住订单，等顾客确认。整张单一次付清，金额要等于应付、之前没收过钱。同单还没付的收款码先作废；正在刷卡、正在按人分账、不走门店统一收款的单拒绝。
     */
    Attempt open(OpenCmd cmd);

    Optional<Attempt> find(String paymentNo);

    /**
     * 收下这一笔：记收款、判付清。撤回了、过期了、订单应付变了就不收，返回 {@code false}，之后也不会再收。
     * 重做时已经收过的返回 {@code true}。
     */
    boolean accept(String paymentNo);

    /** 顾客没确认就撤回；{@code rejected} 是顾客自己点了不付。已收下的不动 */
    Attempt close(String paymentNo, boolean rejected);

    /** 整笔退回余额，走门店统一退款；重复调用只退一次，没退完的由退款对账任务接着做。权限由调用方先判 */
    void refund(String paymentNo, String operatorNo, String reason);

    record OpenCmd(String entityNo, String storeNo, String storeOrderNo, long amountMinor, String currency,
                   String requestId, String payloadHash, String operatorNo, int confirmMinutes) {
    }

    /** @param rejected 撤回是顾客点了不付 */
    record Attempt(String paymentNo, String entityNo, String storeNo, String storeOrderNo, String status,
                   boolean rejected, long amountMinor, String currency, long orderAmountMinor, Instant expireAt) {
    }
}
