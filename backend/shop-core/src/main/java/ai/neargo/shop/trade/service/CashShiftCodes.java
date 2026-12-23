package ai.neargo.shop.trade.service;

import ai.neargo.shop.trade.payment.OrderPaymentCodes;

/**
 * 班次、钱箱、日结用到的取值，只在这里定义；Java 与注解 SQL 都引用它，不写字面量（TDD-班次钱箱日结上服务端 §2.2）。
 *
 * <p>分成几组是因为它们各属一列：班次状态、营业日状态碰巧都叫 OPEN、CLOSED，但换值时互不相干。
 */
public final class CashShiftCodes {

    /** {@code ord_cash_shift.status}：只有一条变化，当班中 → 已交班（交班）。 */
    public static final class ShiftStatus {
        /** 当班中 */
        public static final String OPEN = "OPEN";
        /** 已交班 */
        public static final String CLOSED = "CLOSED";

        private ShiftStatus() {
        }
    }

    /** {@code ord_business_day.status} 里零售用到的两个；日结中（CLOSING）是餐饮的多步日结才有，零售一步结完不经过它。 */
    public static final class DayStatus {
        /** 营业中 */
        public static final String OPEN = "OPEN";
        /** 已日结 */
        public static final String CLOSED = "CLOSED";

        private DayStatus() {
        }
    }

    /** {@code ord_cash_entry.kind}：进钱箱的是备用金、存入、长款，出钱箱的是取出、短款。 */
    public static final class EntryKind {
        /** 备用金：开班时一笔 */
        public static final String OPENING = "OPENING";
        /** 存入 */
        public static final String PAY_IN = "PAY_IN";
        /** 取出 */
        public static final String PAY_OUT = "PAY_OUT";
        /** 清点长款：实点比应有多 */
        public static final String OVER = "OVER";
        /** 清点短款：实点比应有少 */
        public static final String SHORT = "SHORT";

        private EntryKind() {
        }
    }

    /** {@code ord_cash_count.purpose} */
    public static final class CountPurpose {
        /** 班中点钞：只留记录，不动账 */
        public static final String SPOT = "SPOT";
        /** 交班清点 */
        public static final String CLOSE = "CLOSE";

        private CountPurpose() {
        }
    }

    /** {@code ord_cash_entry.reason_code}：前两个只用于存入，中间三个只用于取出，最后一个两边都可以。 */
    public static final class Reason {
        public static final String CHANGE_FUND = "CHANGE_FUND";
        public static final String OWNER_DEPOSIT = "OWNER_DEPOSIT";
        public static final String BANK_DEPOSIT = "BANK_DEPOSIT";
        public static final String EXPENSE = "EXPENSE";
        public static final String WITHDRAW = "WITHDRAW";
        public static final String OTHER = "OTHER";
        /** 入口校验用的写法 */
        public static final String PATTERN = CHANGE_FUND + "|" + OWNER_DEPOSIT + "|" + BANK_DEPOSIT + "|" + EXPENSE
                + "|" + WITHDRAW + "|" + OTHER;

        private Reason() {
        }
    }

    /**
     * 班次要读的 {@code ord_payment} 取值，状态引用 {@link OrderPaymentCodes}。
     */
    public static final class Payment {
        /** {@code method}：现金 */
        public static final String CASH = "CASH";
        /** {@code status}：已收 */
        public static final String CONFIRMED = OrderPaymentCodes.Status.CONFIRMED;
        /** {@code status}：已冲正（钱当时进过钱箱，退出去的是另一行负数） */
        public static final String REVERSED = OrderPaymentCodes.Status.REVERSED;

        private Payment() {
        }
    }

    /** {@code ord_business_day.policy_no}：零售没有切日规则，按门店时区的自然日。 */
    public static final String NATURAL_DAY_POLICY = "NATURAL";

    private CashShiftCodes() {
    }
}
