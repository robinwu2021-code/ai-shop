package ai.neargo.shop.spi.marketing;

import java.util.List;

/**
 * Records a locked merchant offer and returns its verified allocation weights in cart order.
 *
 * <p>一个活动减多少、怎么占。几个活动与券之间怎么排在 {@link OrderBenefitPort}，零售调那一个，不直接调这里。
 */
public interface PosActivityPort {
    record Line(String goodsNo, String categoryNo, int quantity, long unitPriceMinor) {}
    record Use(String applyNo, String versionNo, long[] weights, boolean orderOffer) {}

    /** Locks selected heads in stable order before POS evaluates item benefits followed by one order benefit. */
    java.util.Set<String> itemOffers(String tenant, List<String> activityNos);
    Use apply(String tenant, String entity, String store, String orderNo, String subOrderNo,
            String userNo, String currency, String activityNo, long expectedMinor, List<Line> lines);
    void cancel(String orderNo);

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

    /** 本店此刻进行中的活动号，柜台试算自动带出时逐个 {@link #evaluate} */
    List<String> running(String tenant, String entity, String store);

    /** {@link #running} 里的限时特价：店员没选活动时，按标价卖的行也要问它们 */
    default List<String> limitedPrices(String tenant, String entity, String store) {
        return List.of();
    }
}
