package ai.neargo.shop.trade.policy;

/** 门店订单写进 {@code ord_price_quote_allocation} 的取值；注解里的 SQL 用 {@link Sql} 拼，不写字面量。 */
public final class PriceQuoteAllocationCodes {
    private PriceQuoteAllocationCodes() {}

    /** {@code allocation_kind}：这一笔减在哪一步 */
    public static final class Kind {
        public static final String ACTIVITY = "ACTIVITY";
        /** 会员价：按权益等级打折 */
        public static final String MEMBER_PRICE = "MEMBER_PRICE";
        public static final String COUPON = "COUPON";
        /** 整单人工优惠 */
        public static final String MANUAL = "MANUAL";

        private Kind() {}
    }

    /** {@code status}：活动与券的占用状态；会员价、人工优惠没有可占用的东西，留空 */
    public static final class Status {
        public static final String APPLIED = "APPLIED";
        public static final String COMMITTED = "COMMITTED";
        public static final String CANCELLED = "CANCELLED";

        private Status() {}
    }

    /** {@code ord_price_quote_line.line_kind} */
    public static final class LineKind {
        public static final String GOODS = "GOODS";
        public static final String FREIGHT = "FREIGHT";

        private LineKind() {}
    }

    /** {@code owner}：这笔优惠谁出钱 */
    public static final class Owner {
        public static final String MERCHANT = "MERCHANT";

        private Owner() {}
    }

    /** 上面取值带单引号的写法 */
    public static final class Sql {
        public static final String ACTIVITY = "'" + Kind.ACTIVITY + "'";
        public static final String COUPON = "'" + Kind.COUPON + "'";
        public static final String MEMBER_PRICE = "'" + Kind.MEMBER_PRICE + "'";
        public static final String APPLIED = "'" + Status.APPLIED + "'";
        public static final String COMMITTED = "'" + Status.COMMITTED + "'";

        private Sql() {}
    }
}
