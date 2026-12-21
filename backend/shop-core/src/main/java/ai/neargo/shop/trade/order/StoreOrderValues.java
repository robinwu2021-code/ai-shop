package ai.neargo.shop.trade.order;

import java.util.Set;

/**
 * 门店订单建单时写定的三个取值域：订单类型、受理方式、所属行业。取值与 {@code ord_store_order} 列注释一致；
 * 代码里判断或写入这三列一律引用这里，不写字面量。
 */
public final class StoreOrderValues {

    private StoreOrderValues() {}

    /** {@code order_kind} */
    public static final class Kind {
        /** 业务订单：有商品、服务或结帐单 */
        public static final String NORMAL = "NORMAL";
        /** 快捷支付：只输金额收款 */
        public static final String QUICK_PAY = "QUICK_PAY";
        /** 堂食一次点菜：钱由结帐单收 */
        public static final String DINE_BATCH = "DINE_BATCH";
        public static final Set<String> ALL = Set.of(NORMAL, QUICK_PAY, DINE_BATCH);

        private Kind() {}
    }

    /** {@code admission_kind} */
    public static final class Admission {
        /** 顾客自助下单、经平台收款（库默认） */
        public static final String LEGACY_FUNDED = "LEGACY_FUNDED";
        /** 商家代客录入、线下收款 */
        public static final String MANUAL_OFFLINE = "MANUAL_OFFLINE";
        /** 门店销售单（收银台） */
        public static final String STORE_SALE = "STORE_SALE";
        /** 外部渠道导入 */
        public static final String CHANNEL = "CHANNEL";
        public static final Set<String> ALL = Set.of(LEGACY_FUNDED, MANUAL_OFFLINE, STORE_SALE, CHANNEL);

        private Admission() {}
    }

    /** {@code caller}：所属行业 */
    public static final class Caller {
        public static final String RETAIL = "RETAIL";
        public static final String FOOD = "FOOD";
        public static final String BEAUTY = "BEAUTY";
        public static final Set<String> ALL = Set.of(RETAIL, FOOD, BEAUTY);

        private Caller() {}
    }
}
