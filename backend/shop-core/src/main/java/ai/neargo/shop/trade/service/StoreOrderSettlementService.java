package ai.neargo.shop.trade.service;

import ai.neargo.shop.spi.pay.PaidCollectionPort.PaidCollection;
import ai.neargo.shop.trade.payment.OfflineReceipt;

/**
 * 门店零售单的收款挂单与付清（TDD-统一订单与开票资料 AC7 / AC16）。
 *
 * <p><b>键是子单号</b>：现金记录的 {@code orderNo}、收款码 / 付款链接支付单的 {@code biz_no} 都填子单号（POS 已这么送）。
 * 挂上的收款 = 未作废的现金记录 + 已成功的收款码 / 付款链接；同币别加总 ≥ 订单总额即付清。
 * 店员记的收款不能超过应收（找零由 POS 算，不报上来）；收款码、付款链接的钱已经到帐，多收照记并标异常。
 *
 * <p><b>只认门店零售单</b>（{@code admission_kind='STORE_SALE'}）：其他订单号一律不碰，现金记录对它们仍按决策 D3「只记、不改订单」。
 *
 * <p>付清 = 子单行锁下一次条件更新（{@code WAIT_PAY → COMPLETED}），与 {@code OrderServiceImpl#markPaidSource} 同样发
 * {@code ORDER_PAID} / {@code SUB_ORDER_PAID}（同一事务写 outbox），两笔收款同时到也只转一次、只发一次。
 */
public interface StoreOrderSettlementService {

    /** 行业先付单当面收齐时合并支付单的交易号前缀（餐饮点餐 M9 步骤 7c）：后面接门店订单号；线上付款结果见到它就把线上那笔记晚到 */
    String COUNTER_TRADE_PREFIX = "COUNTER:";

    /**
     * 现金记录写进本店、挂在 {@code orderNo} 上之后（调用方事务内、记录已插入）：是门店零售单就校验状态与币别并跑付清判断。
     * 不是门店零售单什么都不做。门店零售单已付清或已取消回 {@code STORE_ORDER_STATE_INVALID}，币别不同回
     * {@code STORE_ORDER_CURRENCY_MISMATCH}（调用方事务随之回滚，记录不落）。
     * 加上已收的超过应收回 {@code STORE_ORDER_PAYMENT_OVER_DUE}，带还差多少。有生效分帐时记到份额上。
     * @param record  刚插入的记录：金额、记录号、订单号、币别
     * @param shareNo 收的是哪一份；不按份收为空。给了就必须正好等于这一份还没收的
     * @param receivedAt 实收时间：离线补传的单付清时间取它，其余按现在
     */
    void afterOfflineRecorded(OfflineReceipt record, String shareNo, java.time.Instant receivedAt);

    /**
     * 作废 / 更正一条挂单现金记录之前（调用方事务内、记录行已锁）：所挂的门店零售单已付清回 {@code STORE_ORDER_PAYMENT_LOCKED}。
     * 未付清的放行，调用方改完再调 {@link #afterOfflineChanged} 重算。
     */
    void requireMutable(String entityNo, String storeNo, String orderNo);

    /** 作废 / 更正之后重算（更正成更大的金额可能就此付清，超过应收同样拒绝）。不是门店零售单什么都不做。 */
    void afterOfflineChanged(OfflineReceipt changed);

    /** 在收款退款交易中鎖定子單、核對付款與發票，並標記全額退款。 */
    void refundCash(OfflineReceipt record, String actorNo);

    /**
     * 收款码 / 付款链接收款成功：{@code bizNo} 是本店门店零售单的子单号就挂上（一张支付单只挂一次）并跑付清判断。
     * 自成事务。挂上返回 true；不是门店零售单、别店、币别不符或已挂过返回 false。
     */
    boolean attachCollection(PaidCollection collection);

    /**
     * 支付单号收款成功（回调 / 对账补单交给交易侧的是支付单号）：按支付域确认的事实挂单。内嵌形态才有事实来源，
     * 独立形态没有本地实现时什么都不做。
     */
    void onPayOrderSucceeded(String payOrderNo);

    /** 已挂收款合计（与订单同币别）：现金记录 + 收款码 / 付款链接。 */
    long paidMinor(String entityNo, String storeNo, String subOrderNo, String currency);

    /** 同上，一次算一批：门店订单号 → 已收；没收过的不在里面。 */
    java.util.Map<String, Long> paidMinor(java.util.Collection<ai.neargo.shop.trade.entity.OrdSubOrder> orders);

    /** 这张子单的终端退款（P3 刷卡 T-10）：按入账顺序，金额为正 */
    java.util.List<TerminalRefundLine> terminalRefunds(String entityNo, String subOrderNo);

    /** @param refundedThroughMinor 退完这一笔，这张单一共退了多少（现金、线上、售后都算，退回异常收款不算） */
    record TerminalRefundLine(String refundNo, long amountMinor, String kind, java.time.LocalDateTime refundedAt,
                              long refundedThroughMinor) { }

    /**
     * 终端撤销 / 退款入账（P3 刷卡任务书 S-8）：写一行退款流水（{@code ord_payment} 负数、purpose=REFUND），
     * {@code full} 时子单置 REFUNDED，发 {@code SUB_ORDER_REFUNDED}。须在调用方的交易库事务内、子单已锁时调用；
     * 退款单号幂等由调用方先查。
     */
    void recordTerminalRefund(TerminalRefund refund);

    /**
     * 异常收款整笔退回（P3 review B5）：那笔已挂进订单（{@code ord_payment} 有原收款行）时记一行负数流水抵掉，
     * {@code note=RETURN}；不改子单状态、不发 {@code SUB_ORDER_REFUNDED}（没有对应的销售可折让）。事务与幂等同
     * {@link #recordTerminalRefund}。
     */
    void recordTerminalReturn(TerminalRefund refund);

    /**
     * 订单改造 C8：记一笔退款（现金或收款单原路退），同一 {@code source} + {@code requestKey} 只记一次。锁门店订单，退款累计不能超过已收；
     * 退完经 O10 转已退款并归还库存，发 {@code StoreOrderRefunded}。
     *
     * @return 这次真的记了（重放回 false）
     */
    boolean recordOrderRefund(OrderRefund refund);

    /**
     * 执行方的退款号是后来才记到计划上的（成功事件比应答先到）：把流水已记的几笔收掉，按行退的份数随之记上。锁门店订单，可重复调用。
     */
    void closeRefund(String storeOrderNo);

    /**
     * 行业先付单先锁合并支付单。要接着锁门店订单并收款的都先调它：与付清、超时关单同序，不互等。须在事务内调用；不是先付单什么都不做。
     */
    void lockPayGroup(String storeOrderNo);

    /**
     * 订单改造 C8：收款单（出码、付款链接）的退款成功结果（near-pay 事件或回查）。找不到那笔收款挂在哪张门店订单上回 false。
     */
    boolean recordCollectionRefund(String payOrderNo, String refundNo, long refundMinor, java.time.LocalDateTime refundedAt,
                                   String operator);

    /** 异常收款（晚到、重复、多收）原路退回了：记一行退回（note RETURN）抵掉，不算订单退款。同一退款单号只记一次 */
    boolean recordCollectionReturn(String payOrderNo, String refundNo, long refundMinor, java.time.LocalDateTime refundedAt,
                                   String operator);

    /**
     * @param source           OFFLINE（现金退款）或 STORE_COLLECT（收款单原路退）
     * @param requestKey       去重键：现金退款是退款计划给的键，收款单是 near-pay 退款单号
     * @param correctsRecordNo 退的是哪一行收款
     * @param refundedAt       原样写进流水，一律 UTC，见 {@code OrderPaymentTimes#utc}
     */
    record OrderRefund(String subOrderNo, String source, String method, String payOrderNo, String payChannel,
                       String requestKey, String correctsRecordNo, long refundMinor, String kind,
                       java.time.LocalDateTime refundedAt, String operator) { }

    record TerminalRefund(String subOrderNo, String payOrderNo, String payChannel, String refundNo, long refundMinor,
                          long refundedMinorTotal, boolean full, String kind, java.time.LocalDateTime refundedAt,
                          String operator) { }

    /**
     * 订单改造 C7 / G4：线上单（合并支付单）关了之后才付成功。记在第一张门店订单上，异常 LATE，不转状态；
     * 由 {@code LateCollectionReturnJob} 原路退全额。同一支付单只记一次。
     *
     * @return 这次记上了
     */
    default boolean recordLateOnline(String payGroupNo, String payOrderNo, String bizType, long paidMinor,
                                     String currency, String payChannel) {
        return false;
    }

    /**
     * near-pay 推来的线上付款退款成功。关单后到账的、多收的记一行退回；统一退款发起的记进订单、收掉那一笔（含先判过失败、后来才成功的）。
     *
     * @return 假 = 不是这两种（售后自己退的等），没有记
     */
    default boolean recordOnlineRefund(String payOrderNo, String refundNo, long refundMinor,
                                       java.time.LocalDateTime refundedAt, String operator) {
        return false;
    }

    /**
     * 线上晚到的（订单改造 C7）或多收的那笔退回了，记一行退回（note RETURN）抵掉；同一退款号只记一次。没有这笔返回 false
     *
     * @param operator 谁退的；自动退的为空
     */
    default boolean recordLateOnlineReturn(String payOrderNo, String refundNo, long refundMinor,
                                           java.time.LocalDateTime refundedAt, String operator) {
        return false;
    }

    /** 这张支付单收在哪张门店订单上；没有为 null。有的话退款要走订单，不能直接退支付单 */
    String orderOfPayment(String payOrderNo);
}
