package ai.neargo.shop.spi.trade;

import java.util.List;
import java.util.function.Predicate;

/**
 * 先吃后付的一批菜，钱由哪几张结帐单收、各收多少（TDD-餐饮后付批次零售订单收尾 §3）。餐饮实现，零售读。
 *
 * <p>零售为每批建的点菜单自己不收钱；一批可以拆到两桌各自结帐，只看批次号认不出收清没有。
 * 只读，不改任何东西。独立部署时是一次远程调用，不要在收款的事务里调。
 */
public interface IndustryBatchCollectionPort {
    /** 一次最多问几批 */
    int MAX_BATCHES = 200;

    /** 报表来源编号：没有零售订单的批次写成「前缀 + 批次号」，零售见到就按批次号来问，不当成零售单号查 */
    String REPORT_REF_PREFIX = "BATCH:";

    /**
     * 不是先吃后付的堂食批次、本店没有的批次都不在结果里，调用方照原来的规则处理。
     *
     * @param batchNos 批次号（零售建点菜单时的幂等键），不重复
     */
    List<Batch> collections(String entityNo, String storeNo, List<String> batchNos);

    /** @param shares 按菜现在归哪桌分，一桌一份；没拆过的只有一份 */
    record Batch(String batchNo, List<Share> shares) {
        public Batch {
            shares = List.copyOf(shares);
        }

        /**
         * 不会再有钱要收了：每一份都收清、没有应收或已作废。
         *
         * @param paid 这张门店订单付清了没有。零售自己的单以零售为准，餐饮稍后才会收到付清通知
         */
        public boolean concluded(Predicate<String> paid) {
            return !shares.isEmpty() && shares.stream().allMatch(s -> switch (s.status()) {
                case OPEN -> false;
                case COLLECTING -> paid.test(s.storeOrderNo());
                case SETTLED, NOTHING_DUE, WRITTEN_OFF -> true;
            });
        }

        /** 已经收到的那几份，退款不减；没收清的、作废的都不算。 */
        public long collectedMinor(Predicate<String> paid) {
            return shares.stream().filter(s -> s.status() == Status.SETTLED
                            || s.status() == Status.COLLECTING && paid.test(s.storeOrderNo()))
                    .mapToLong(Share::amountMinor).reduce(0, Math::addExact);
        }
    }

    /**
     * @param storeOrderNo 收这一份的门店订单；只有 COLLECTING、SETTLED 有
     * @param amountMinor  这一份分到的应收，已扣整单优惠；整桌附加费不属于哪一批，不算在内，
     *                     所以同一张结帐单各份加起来等于它的应收减掉整桌附加费
     * @param currency     同上，只有 COLLECTING、SETTLED 有
     */
    record Share(String checkNo, Status status, String storeOrderNo, long amountMinor, String currency) { }

    enum Status {
        /** 还没开始结帐 */
        OPEN,
        /** 结帐单已建，餐饮还没收到付清 */
        COLLECTING,
        /** 已付清 */
        SETTLED,
        /** 没有应收：菜全退光，或整桌没有欠款收掉了 */
        NOTHING_DUE,
        /** 整桌作废时还有没收的钱，按坏帐记了 */
        WRITTEN_OFF
    }
}
