package ai.neargo.shop.spi.marketing;

import java.util.List;

/** Records a locked merchant offer and returns its verified allocation weights in cart order. */
public interface PosActivityPort {
    record Line(String goodsNo, String categoryNo, int quantity, long unitPriceMinor) {}
    record Use(String applyNo, String versionNo, long[] weights, boolean orderOffer) {}

    /** Locks selected heads in stable order before POS evaluates item benefits followed by one order benefit. */
    java.util.Set<String> itemOffers(String tenant, List<String> activityNos);
    Use apply(String tenant, String entity, String store, String orderNo, String subOrderNo,
            String userNo, String currency, String activityNo, long expectedMinor, List<Line> lines);
    void cancel(String orderNo);

    /** 试算时一个活动能减多少（TDD-零售柜台服务端算价 §2.6）。{@code orderOffer} 为真是整单类，一单至多一个 */
    record Offer(String activityNo, String name, long amountMinor, long[] weights, boolean orderOffer) {}

    /**
     * 只读求值：与 {@link #apply} 同一段算法，但不加锁、不扣配额与预算、不写使用记录。
     *
     * @return 这一车此刻用不上这个活动（不在期、不适用、额度不够、减 0）时为 null
     */
    Offer evaluate(String tenant, String entity, String store, String userNo, String currency, String activityNo,
            List<Line> lines);

    /** 本店此刻进行中的活动号，柜台试算自动带出时逐个 {@link #evaluate} */
    List<String> running(String tenant, String entity, String store);
}
