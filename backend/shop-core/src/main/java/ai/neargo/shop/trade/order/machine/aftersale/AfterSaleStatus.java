package ai.neargo.shop.trade.order.machine.aftersale;

import java.util.Set;

/**
 * 售后单（ord_after_sale）状态，12 个（完整方案 §5.1）。
 *
 * <p>{@link #REFUNDING} 只剩一义「钱在路上」；等寄回 / 已寄回拆成 {@link #WAIT_RETURN} / {@link #RETURNING}。
 */
public enum AfterSaleStatus {
    APPLIED, NEGOTIATING, WAIT_RETURN, RETURNING, WAIT_RECEIPT, REFUNDING,
    WAIT_OFFLINE_REFUND, OFFLINE_REFUNDED, REFUNDED, REJECTED, ARBITRATING, CLOSED;

    /**
     * 已结束的状态，只在这里定义；其余都算进行中。加新状态时漏登记只会让结算、发货多等一轮，不会把争议中的钱放出去。
     */
    public static final Set<String> ENDED = Set.of(REFUNDED.name(), REJECTED.name(), CLOSED.name());
    /** 同一份名单的 SQL 写法，注解 SQL 用 */
    public static final String ENDED_SQL = "('REFUNDED', 'REJECTED', 'CLOSED')";
}
