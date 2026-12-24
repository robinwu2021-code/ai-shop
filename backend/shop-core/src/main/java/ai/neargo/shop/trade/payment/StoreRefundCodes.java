package ai.neargo.shop.trade.payment;

import java.util.List;

/** 门店退款单列表对外的取值，只在这里定义（TDD-Pocket只读数据补充 §7.2）。列表的 SQL 用 {@link Sql} 拼。 */
public final class StoreRefundCodes {

    /** near-pay 给的处理中子原因：待人工确认。记在退款单的 {@code error_code}、终端退款的 {@code fail_code} 上 */
    public static final String MANUAL_CONFIRM = "MANUAL_CONFIRM";

    /** 退到哪一步；词与订单列表的 {@code refundState} 相同，多一个已退 */
    public static final class State {
        /** 结果待人工确认 */
        public static final String TO_CONFIRM = "TO_CONFIRM";
        /** 待到收款终端上操作 */
        public static final String TERMINAL_REQUIRED = "TERMINAL_REQUIRED";
        public static final String PROCESSING = "PROCESSING";
        public static final String FAILED = "FAILED";
        public static final String SUCCEEDED = "SUCCEEDED";
        /** 一次退款有几笔时，整次的状态取排在前面的那个 */
        public static final List<String> URGENT_FIRST =
                List.of(TO_CONFIRM, TERMINAL_REQUIRED, PROCESSING, FAILED, SUCCEEDED);

        private State() {
        }
    }

    /** 这一条从哪来，决定能去哪里查进度 */
    public static final class Origin {
        /** 统一退款单，进度查 {@code GET /biz/store-orders/refund} */
        public static final String ORDER = "ORDER";
        /** 直接在收款终端发起，进度查终端退款 */
        public static final String TERMINAL = "TERMINAL";
        /** 只有退款流水（线下记录整笔退、在支付那边退的），已经退完，没有进度可查 */
        public static final String RECORD = "RECORD";

        private Origin() {
        }
    }

    public static final class Sql {
        public static final String TO_CONFIRM = "'" + State.TO_CONFIRM + "'";
        public static final String TERMINAL_REQUIRED = "'" + State.TERMINAL_REQUIRED + "'";
        public static final String PROCESSING = "'" + State.PROCESSING + "'";
        public static final String FAILED = "'" + State.FAILED + "'";
        public static final String SUCCEEDED = "'" + State.SUCCEEDED + "'";
        public static final String ORDER = "'" + Origin.ORDER + "'";
        public static final String TERMINAL = "'" + Origin.TERMINAL + "'";
        public static final String RECORD = "'" + Origin.RECORD + "'";

        private Sql() {
        }
    }

    private StoreRefundCodes() {
    }
}
