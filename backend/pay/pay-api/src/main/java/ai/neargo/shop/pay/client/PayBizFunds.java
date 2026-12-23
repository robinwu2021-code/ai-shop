package ai.neargo.shop.pay.client;

import java.time.LocalDate;
import java.util.List;

/**
 * 商户资金页各接口的返回，与 near-pay 同名类逐字段一致（near-pay docs/api/资金与销户查询接口-2026-12-23.md §2）；
 * 含义见《TDD-商户App资金》§2.3 与 §2.7。
 *
 * <p>共同约定：金额是最小单位（TWD 1 元 = 100）；日期是门店市场的业务日，含首尾；时间是 UTC 毫秒；可空字段照样返回 null。
 * <b>费用不知道就是 null，不是 0</b>；依赖费用的数跟着为 null。{@code fundsPath}：DIRECT 直收，钱在商家自己的渠道账户；
 * AGGREGATED 代收，钱在平台账户。两种钱不能相加。
 */
public interface PayBizFunds {

    record Count(int count, long amountMinor) {
    }

    /**
     * 一种资金方式的钱。三个推算的净额各算各的：自己那部分有一笔费用未知就是 null。
     *
     * @param feeKnown              有一笔费用不知道就是 false，feeMinor 为 null
     * @param paidOutMinor          渠道回报的已拨款。还没有渠道回报，恒为 0，要连同 payoutSource 一起看
     * @param estimatedPaidOutMinor 预计到账日已过的净额（推算，渠道没有确认）
     * @param pendingMinor          预计到账日是今天或以后的净额
     * @param unscheduledMinor      没有预计到账日的净额：钱留在渠道账户由商家自己提，或等渠道到款
     */
    record Money(int count, long collectedMinor, int refundCount, long refundedMinor, long netMinor, Long feeMinor, boolean feeEstimated,
                 boolean feeKnown, long paidOutMinor, Long estimatedPaidOutMinor, Long pendingMinor, Long unscheduledMinor) {
    }

    /** 按资金方式分开的一条 */
    record PathMoney(String fundsPath, Money money) {
    }

    /**
     * 渠道一行 = 渠道 + 资金方式。
     *
     * @param settleCycle    没有配结算规则为 null
     * @param nextPayoutDate 最近的预计到账日，没有待到账的为 null
     * @param payoutDateBasis {@code nextPayoutDate} 的依据：RULE 结算规则 / DEFAULT 默认 T+1
     */
    record ChannelMoney(String channel, String fundsPath, List<String> payMethods, int count, long collectedMinor, int refundCount,
                        long refundedMinor, long netMinor, Long feeMinor, boolean feeEstimated, boolean feeKnown, long paidOutMinor,
                        Long estimatedPaidOutMinor, Long pendingMinor, Long unscheduledMinor, String settleCycle, LocalDate nextPayoutDate,
                        String payoutDateBasis) {
    }

    /**
     * 资金总览。{@code collected / refunded / netMinor} 是营业额，与收款汇总相同，直收代收都算在内。
     *
     * @param fundsPath DIRECT / AGGREGATED / MIXED（两种都有）/ null（没有交易）。MIXED 时顶层的费用、待到账等为 null，看 byFundsPath
     */
    record Overview(String currency, LocalDate from, LocalDate to, long generatedAt, Count collected, Count refunded, long netMinor,
                    String fundsPath, Long feeMinor, boolean feeEstimated, boolean feeKnown, Long paidOutMinor, Long estimatedPaidOutMinor,
                    Long pendingMinor, Long unscheduledMinor, String payoutSource, int diffCount, String reconcileCoverage,
                    List<PathMoney> byFundsPath, List<ChannelMoney> channels) {
    }

    /** 当天费用按资金方式分开的一条 */
    record PathDay(String fundsPath, int count, long collectedMinor, int refundCount, long refundedMinor, Long feeMinor, boolean feeKnown) {
    }

    /** 一天。两种资金方式都有时 {@code feeMinor} 为 null，看 byFundsPath */
    record Day(LocalDate date, int count, long collectedMinor, int refundCount, long refundedMinor, Long feeMinor, boolean feeEstimated,
               boolean feeKnown, List<PathDay> byFundsPath) {
    }

    /** 只有门店范围；主体范围由 ai-shop 逐店相加 */
    record Daily(String currency, LocalDate from, LocalDate to, String month, String scope, int storeCount, List<Day> days) {
    }

    /**
     * 一条预计到账 = 渠道账户 + 预计到账日。线下退款和重复付款的退回不经渠道结算，不算在内。
     *
     * @param beforeFeeMinor 未扣费用的金额；费用未知时只能看它
     * @param expectedBasis  RULE 结算规则 / DEFAULT 默认 T+1
     * @param reportedMinor  渠道实拨，还没有回报，恒为 null
     */
    record Payout(String payoutNo, String estimateNo, String channel, String fundsPath, String status, String source, LocalDate periodFrom,
                  LocalDate periodTo, LocalDate expectedDate, String expectedBasis, LocalDate paidDate, int count, long grossMinor,
                  int refundCount, long refundedMinor, long beforeFeeMinor, Long feeMinor, boolean feeEstimated, boolean feeKnown,
                  Long feeRateBps, Long netMinor, Long reportedMinor, String accountMasked) {
    }

    record PayoutPage(String currency, String payoutSource, List<Payout> items, String nextCursor) {
    }

    /** @param channelCount 渠道账单的笔数，没有渠道账单为 null */
    record ChannelCoverage(String channel, String coverage, int platformCount, Integer channelCount) {
    }

    /**
     * @param diffType PLATFORM_ONLY / CHANNEL_ONLY / AMOUNT_DIFF / FEE_DIFF / DUPLICATE / STATUS_TIME
     * @param status   PENDING 待处理 / RESOLVED 已解决 / IGNORED 有证据接受，不再处理
     */
    record Diff(String diffNo, String channel, String diffType, String source, String status, LocalDate bizDate, Long occurredAt,
                String payOrderNo, String channelTxnNo, Long platformAmountMinor, Long channelAmountMinor) {
    }

    record Reconcile(LocalDate from, LocalDate to, String coverage, int platformCount, Integer channelCount, List<ChannelCoverage> byChannel,
                     List<Diff> diffs, String currency) {
    }

    /**
     * @param payMethod   支付方式码，* = 该渠道全部方式
     * @param productCode 同一方式有几个产品、费率不同时用来区分；* 行为 null
     * @param rateBps     万分比，除不尽取最近的值；准确值看 {@code ratePpm}（百万分比）
     * @param fixedMinor  每笔固定费
     * @param source      CHANNEL_RATE 有价目 / UNAVAILABLE 没配价目，费率为 null，不是免费
     */
    record Rate(String channel, boolean opened, String fundsPath, String payMethod, String productCode, Long rateBps, Integer ratePpm,
                Long fixedMinor, Long minFeeMinor, Long maxFeeMinor, String settleCycle, LocalDate effectiveFrom, String rateNo, String source) {
    }

    record Rates(List<Rate> items, String currency) {
    }

    /**
     * @param settleAccountType   还没有数据，恒为 null
     * @param settleAccountMasked 只有掩码
     * @param activatedAt         本店绑定这个账户的时间
     */
    record Account(String channel, String payMerchantNo, String fundsPath, String status, String settleAccountType,
                   String settleAccountMasked, String settleCycle, Long activatedAt) {
    }

    record Accounts(List<Account> items) {
    }
}
