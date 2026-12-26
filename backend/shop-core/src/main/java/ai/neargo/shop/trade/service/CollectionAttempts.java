package ai.neargo.shop.trade.service;

import ai.neargo.shop.job.RecoveryBatch;
import java.time.Instant;

/**
 * 门店订单收款码、付款链接这两种收款尝试（ADR-071）：与终端收款记在同一张表、同一个占用键（同一张子单同一时刻只有一笔进行中）。
 * 它们经 near-pay 商家收银台建单、作废、回查，不走终端收款的内部口；建单的调用由支付网关一侧发，这里只管本地行。
 */
public interface CollectionAttempts {

    /**
     * 占位结果。
     *
     * @param replayed 同一请求键重放：行已在，调用方照常向 near-pay 再建一次（near-pay 按单号幂等，回同一张）
     * @param replaced 换码（Q1）时被替下的旧尝试号；没有为空
     * @param replacedStatus 旧尝试被替下前的状态（near-pay 拒绝换码时改回去）
     */
    record Begun(String attemptNo, boolean replayed, String replaced, String replacedStatus) {
    }

    /**
     * 子单行锁下占位（CREATING）。有终端收款进行中抛 {@code STORE_ORDER_TERMINAL_PAYMENT_IN_PROGRESS}；有待付的收款码 / 链接
     * 就替下它（REPLACED，Q1）；旧的还没定（建单中、作废中）抛 {@code STORE_ORDER_COLLECTION_IN_PROGRESS}。
     *
     * @param attemptNo 即 near-pay 的 outOrderNo（SOC…，同一请求键同一个号）
     */
    default Begun begin(String entityNo, String storeNo, String storeOrderNo, String presentAs, String attemptNo,
                long amountMinor, String currency, Instant expireAt, String operatorNo) {
        return begin(entityNo, storeNo, storeOrderNo, presentAs, attemptNo, amountMinor, currency, expireAt, operatorNo,
                null);
    }

    /**
     * 同上，{@code shareNo} 是分帐时收的那一份（空 = 整单剩余）：锁内核对金额等于这一份还没收的。只替下收同一份的旧码；
     * 别的份额（或整单）还在收时抛 {@code STORE_ORDER_COLLECTION_IN_PROGRESS}，不作废别人的码。同一个号换了份额抛 {@code CONFLICT}。
     */
    Begun begin(String entityNo, String storeNo, String storeOrderNo, String presentAs, String attemptNo,
                long amountMinor, String currency, Instant expireAt, String operatorNo, String shareNo);

    /** 已收成的一笔 */
    record Collected(String payOrderNo, long amountMinor, String currency, String entry, Instant expireAt) {
    }

    /** 按份收款的请求重送：这个号已经收成就回那一笔（没收成为空）；这个号收的不是这一份抛 {@code CONFLICT} */
    java.util.Optional<Collected> collected(String attemptNo, String storeOrderNo, String shareNo);

    /** near-pay 建成：PENDING，记支付单号与过期时间 */
    void created(String attemptNo, String payOrderNo, Instant expireAt);

    /** near-pay 明确拒绝：新行 FAILED；换码时把旧行改回原状态（旧码已发往渠道，near-pay 不作废它，NP-2） */
    void rejected(Begun begun, String failCode);

    /** 建单结果不明：UNKNOWN，交合并对账 */
    void unknown(String attemptNo);

    /**
     * 撤回同单待付的收款码 / 付款链接（终端发起前 Q2，取消订单前）：经 near-pay 作废，成功就释放子单。
     *
     * @return {@code true} 已没有占着子单的收款码 / 链接；{@code false} 顾客可能正在付款、或已付还没入账，调用方不能继续
     */
    boolean revokeActive(String storeNo, String storeOrderNo, String operatorNo);

    /**
     * 收这一份（{@code shareNo} 为空 = 整单剩余）之前撤回待付的收款码 / 付款链接：同 {@link #revokeActive}，但分帐时
     * 待付的那笔收的是别的份额就不撤，返回 {@code false}。
     */
    boolean revokeFor(String storeNo, String storeOrderNo, String shareNo, String operatorNo);

    /** 店员撤回这一笔（与 {@link #revokeActive} 同一套作废）；撤不了抛 {@code STORE_ORDER_COLLECTION_IN_PROGRESS} */
    void cancel(String attemptNo, String operatorNo);

    /** 这个调用方单号是哪个入口发起的（{@link CollectionEntry}）；没有这次尝试为空 */
    java.util.Optional<String> entryOf(String attemptNo);

    /** 合并对账（ADR-071 第 4 条）：未决的收款码 / 付款链接按 near-pay 现状收尾；还没有结果的算待办，没查成的算失败 */
    RecoveryBatch.Tally reconcile(int limit);

    /**
     * 已过期、已作废的收款码 / 付款链接在了结后一天内继续回查：渠道当时没有结果，之后仍可能付成，而推送不一定送到。
     * 查到付成就入账（订单已收齐记重复收款，已取消记晚到）；越查越稀，最多隔一小时。
     *
     * @return 查到付成的算完成，仍没付的算待办，没查成的算失败
     */
    RecoveryBatch.Tally recheckEnded(int limit);
}
