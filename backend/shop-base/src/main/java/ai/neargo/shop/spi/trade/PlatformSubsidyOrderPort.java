package ai.neargo.shop.spi.trade;

/** 营销 → 交易：算平台补贴要用的订单现状。 */
public interface PlatformSubsidyOrderPort {

    /** 查不到时为空 */
    OrderFact find(String storeOrderNo);

    /**
     * @param platformAmount      平台出资的优惠，下单时定死
     * @param goodsPaidAmount     商品实付（实付减运费），分摊冲回的分母
     * @param refundedGoodsAmount 累计已退的货款，不含运费
     * @param paid                付清过
     * @param closed              已退完或已取消，补贴要全部冲回
     * @param offline             线下收款：平台没经手这笔钱，补贴不随结算单
     * @param paidAt              付清时间，毫秒
     */
    record OrderFact(String tenantNo, String storeOrderNo, String payGroupNo, String entityNo, String storeNo,
                     String currency, long platformAmount, long goodsPaidAmount, long refundedGoodsAmount,
                     boolean paid, boolean closed, boolean offline, long paidAt) {
    }
}
