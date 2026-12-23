package ai.neargo.shop.trade.payment;

/**
 * 收款记录 {@code ord_payment} 的取值，只在这里定义（TDD-收款事实与异常收款统一 §1.5）。注解里的 SQL 用 {@link Sql} 拼，
 * 不写字面量，由 {@code OrderPaymentCodesGateTest} 守住。
 *
 * <p>这张表只记已经发生的钱；等付款、失败、结果不明在收款尝试表，取值见 {@code CollectionAttemptStatus}。
 */
public final class OrderPaymentCodes {

    /** {@code status} */
    public static final class Status {
        /** 已收 */
        public static final String CONFIRMED = "CONFIRMED";
        /** 记错作废，钱没收过 */
        public static final String CANCELLED = "CANCELLED";
        /** 整笔退过现金的原行：钱收过，退出去的是另一行负数 */
        public static final String REVERSED = "REVERSED";

        private Status() {
        }
    }

    /** {@code source}：钱从哪条路进来 */
    public static final class Source {
        /** 店员记的现金、转账、外部刷卡机 */
        public static final String OFFLINE = "OFFLINE";
        /** 收款码、付款链接、指定终端 */
        public static final String STORE_COLLECT = "STORE_COLLECT";
        /** 顾客线上付 */
        public static final String ONLINE = "ONLINE";

        private Source() {
        }
    }

    /** {@code purpose} */
    public static final class Purpose {
        public static final String PAY = "PAY";
        public static final String DEPOSIT = "DEPOSIT";
        /** 退出去的一行，金额为负 */
        public static final String REFUND = "REFUND";

        private Purpose() {
        }
    }

    /** 退款行的 {@code note}：怎么退的。同一列在线上晚到的收款行上记 near-pay 业务类型，不在这组里 */
    public static final class RefundKind {
        /** 终端撤销 */
        public static final String VOID = "VOID";
        /** 终端退货，或原路退 */
        public static final String REFUND = "REFUND";
        /** 退回异常收款：这笔钱从没算作订单的退款 */
        public static final String RETURN = "RETURN";
        /** 退现金 */
        public static final String CASH = "CASH";
        /** 转账、外接刷卡机等由店员当面退，钱不从钱箱出 */
        public static final String EXTERNAL = "EXTERNAL";

        private RefundKind() {
        }
    }

    /** {@code exception_reason}：钱收到了，订单用不上 */
    public static final class AbnormalReason {
        /** 订单取消之后才到账 */
        public static final String LATE = "LATE";
        /** 付清之后又到一笔 */
        public static final String DUPLICATE = "DUPLICATE";
        /** 超出应付 */
        public static final String AMOUNT_MISMATCH = "AMOUNT_MISMATCH";

        private AbnormalReason() {
        }
    }

    /** 上面取值带单引号的写法，给注解里的 SQL 拼接 */
    public static final class Sql {
        public static final String CONFIRMED = "'" + Status.CONFIRMED + "'";
        public static final String CANCELLED = "'" + Status.CANCELLED + "'";
        public static final String REVERSED = "'" + Status.REVERSED + "'";
        public static final String OFFLINE = "'" + Source.OFFLINE + "'";
        public static final String STORE_COLLECT = "'" + Source.STORE_COLLECT + "'";
        public static final String ONLINE = "'" + Source.ONLINE + "'";
        public static final String PAY = "'" + Purpose.PAY + "'";
        public static final String DEPOSIT = "'" + Purpose.DEPOSIT + "'";
        public static final String REFUND = "'" + Purpose.REFUND + "'";
        public static final String RETURN = "'" + RefundKind.RETURN + "'";
        public static final String LATE = "'" + AbnormalReason.LATE + "'";
        public static final String DUPLICATE = "'" + AbnormalReason.DUPLICATE + "'";
        public static final String AMOUNT_MISMATCH = "'" + AbnormalReason.AMOUNT_MISMATCH + "'";

        private Sql() {
        }
    }

    private OrderPaymentCodes() {
    }
}
