package ai.neargo.shop.trade.service;

/**
 * 商家自送的配送任务用到的取值，只在这里定义；Java 与注解 SQL 都引用它，不写字面量（TDD-自送配送任务指派 §2.1）。
 *
 * <p>任务就是 {@code ord_fulfillment} 的一行。那张表还装别的履约，靠来源与类型三列认出「这是自送的配送任务」。
 */
public final class DeliveryTaskCodes {

    /** {@code source_system}：商家自己履约，不是外部平台 */
    public static final String SOURCE_SYSTEM = "SELF";
    /** {@code source_type}：由门店订单触发 */
    public static final String SOURCE_TYPE = "SUB_ORDER";
    /** {@code fulfillment_kind}：自送。订单上的履约方式另有取值，见 {@code Fulfillments.MERCHANT_DELIVERY} */
    public static final String KIND = "SELF_DELIVERY";
    /** {@code rider_ref} 的前缀，后面接店员号（{@code mch_account_no}） */
    public static final String RIDER_PREFIX = "MCH_ACTOR:";

    /** {@code ord_fulfillment.status}。 */
    public static final class Status {
        /** 已指派，还没出发 */
        public static final String PENDING = "PENDING";
        /** 配送中 */
        public static final String DOING = "DOING";
        /** 已送达 */
        public static final String DELIVERED = "DELIVERED";
        /** 指派被取消，或改派给了别人 */
        public static final String CANCELLED = "CANCELLED";
        /** 只在查询结果里出现、不写库：任务没走完，订单已从别的路收尾（直接标送达、退款、改成快递） */
        public static final String CLOSED = "CLOSED";
        /** 查询条件允许的取值，给接口校验用 */
        public static final String PATTERN = PENDING + "|" + DOING + "|" + DELIVERED + "|" + CANCELLED + "|" + CLOSED;

        private Status() {
        }
    }

    /** {@code ord_fulfillment.stage}，沿用列上已有的取值。 */
    public static final class Stage {
        /** 已派到人 */
        public static final String ASSIGNED = "RIDER_ASSIGNED";
        /** 已取货出发 */
        public static final String PICKED = "PICKED";
        /** 已送达 */
        public static final String DELIVERED = "DELIVERED";

        private Stage() {
        }
    }

    private DeliveryTaskCodes() {
    }
}
