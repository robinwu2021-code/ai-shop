package ai.neargo.shop.spi.trade;

import java.util.List;

/** 营销 → 交易：发次卡、收次卡要用的订单现状。 */
public interface TimesCardOrderPort {

    /** 查不到时为空 */
    OrderFact find(String storeOrderNo);

    /**
     * 含次卡类商品、在 {@code [paidFrom, paidTo)} 付清的单，按单号升序分批给；后来退款、取消的也给。
     *
     * @param after 上一批最后一个单号；第一批传空串
     */
    List<OrderFact> paidWithCards(long paidFrom, long paidTo, String after, int limit);

    /**
     * @param userNo    买家；没有会员的柜台单为空
     * @param orderedAt 下单时间，毫秒
     * @param paidAt    付清时间，毫秒；没付清为 0
     * @param closed    已退完或已取消
     * @param cards     次卡类商品的行
     */
    record OrderFact(String storeOrderNo, String userNo, String entityNo, String storeNo, long orderedAt, long paidAt,
                     boolean closed, List<CardLine> cards) {
    }

    record CardLine(String lineNo, String skuNo, int qty, int refundedQty) {
    }
}
