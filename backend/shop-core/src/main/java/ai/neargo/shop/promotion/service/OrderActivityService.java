package ai.neargo.shop.promotion.service;

import ai.neargo.shop.spi.marketing.ActivityRefusal;
import java.util.List;

/**
 * 一个活动减多少、怎么占、怎么放回。只在会员营销里用：几个活动与券之间怎么排在 {@code OrderBenefitPort}，别的模块调那一个。
 */
public interface OrderActivityService {
    record Line(String goodsNo, String categoryNo, int quantity, long unitPriceMinor) {}
    record Use(String applyNo, String versionNo, long[] weights, boolean orderOffer) {}

    /** Locks selected heads in stable order before POS evaluates item benefits followed by one order benefit. */
    java.util.Set<String> itemOffers(String tenant, List<String> activityNos);
    Use apply(String tenant, String entity, String store, String orderNo, String subOrderNo,
            String userNo, String currency, String activityNo, long expectedMinor, List<Line> lines);
    /** 把这一单占掉的名额与预算退回去（执行计划 B6）。幂等 */
    void release(String orderNo);

    /**
     * 只退一次提交里某一家门店那张单占的。没记是哪家门店单的旧记录不动，等整笔都退完由 {@link #release} 退。幂等
     *
     * @param orderNo 占用时给的单号，线上是合并支付单号
     */
    default void releaseStoreOrder(String orderNo, String storeOrderNo) {
        throw new UnsupportedOperationException();
    }

    /**
     * 试算时一个活动能减多少（TDD-零售柜台服务端算价 §2.6）。{@code orderOffer} 为真是整单类，一单至多一个
     *
     * @param versionNo    按哪一版规则算的；规则没变时与 {@link Use#versionNo} 相同
     * @param limitedPrice 是限时特价：逐行独立，同一行有几个时取减得最多的
     */
    record Offer(String activityNo, String name, long amountMinor, long[] weights, boolean orderOffer,
            String versionNo, boolean limitedPrice) {
        public Offer(String activityNo, String name, long amountMinor, long[] weights, boolean orderOffer,
                String versionNo) {
            this(activityNo, name, amountMinor, weights, orderOffer, versionNo, false);
        }

        public Offer(String activityNo, String name, long amountMinor, long[] weights, boolean orderOffer) {
            this(activityNo, name, amountMinor, weights, orderOffer, null);
        }
    }

    /**
     * 只读求值：与 {@link #apply} 同一段算法，但不加锁、不扣配额与预算、不写使用记录。
     *
     * @return 这一车此刻用不上这个活动（不在期、不适用、额度不够、减 0）时为 null
     */
    Offer evaluate(String tenant, String entity, String store, String userNo, String currency, String activityNo,
            List<Line> lines);

    /**
     * {@link #evaluate} 给空时，为什么用不上：同一段判断，只在要告诉店员原因时再问一次。
     *
     * @return 此刻其实用得上时为 null
     */
    default ActivityRefusal refusal(String tenant, String entity, String store, String userNo, String currency,
            String activityNo, List<Line> lines) {
        return null;
    }

    /** 这几个活动里非有顾客账号不可的：限定了人群，或按人记次数。次序不变 */
    default List<String> accountOnly(String tenant, List<String> activityNos) {
        return List.of();
    }

    /** 本店此刻进行中的活动号，柜台试算自动带出时逐个 {@link #evaluate} */
    List<String> running(String tenant, String entity, String store);

    /** {@link #running} 里的限时特价：店员没选活动时，按标价卖的行也要问它们 */
    default List<String> limitedPrices(String tenant, String entity, String store) {
        return List.of();
    }

    // ------------------------------------------------------------------ 线上下单（TDD-试算与报价统一 §6.8）

    /** 谁在哪家店买、按什么币种算 */
    record Shopper(String tenantNo, String entityNo, String storeNo, String userNo, String currency) {}

    /**
     * 线上能用的一个活动。买赠的赠品另加在单上，所以 {@code offer.amountMinor} 是赠品值多少，不从应付里减。
     *
     * @param platformMinor 减额里平台出的部分；商家活动为 0
     * @param enrollmentNo  平台活动的报名号，其余为空
     * @param gifts         每行送几件，与行同序；不是买赠为空
     */
    record OnlineOffer(Offer offer, long platformMinor, String enrollmentNo, List<Integer> gifts) {}

    /**
     * 这家店此刻对这些行能用的全部活动，只读。与 {@link #evaluate} 的差别：买 N 送 M 的 N 件都是付钱的；收平台活动；
     * 新模型活动不核对币种标签（2026-12-22 之前发布的一律标成 CNY），减额照样取到下单币种的步长。
     *
     * @param lines 让出的行件数为 0
     */
    default List<OnlineOffer> onlineOffers(Shopper shopper, List<Line> lines) {
        throw new UnsupportedOperationException();
    }

    /**
     * 线上占一个活动：重算一遍，与 {@code expectedMinor} 对不上或名额不够就整单拒绝。
     *
     * @param payGroupNo 使用记录按它找，取消时按它放回
     */
    default Use applyOnline(Shopper shopper, String payGroupNo, String storeOrderNo, String activityNo, long expectedMinor,
            List<Line> lines) {
        throw new UnsupportedOperationException();
    }
}
