package ai.neargo.shop.spi.product;

/** 门店在售实物的现价，给行业随单卖商品用。与门店订单建单时比的是同一个价；服务项目看 {@link ServiceProductFactsPort}。 */
public interface StoreGoodsQuotePort {
    /**
     * 查不到、已下架、不是这家店的回 {@code NOT_FOUND}；不是实物的回 {@code GOODS_KIND_NOT_SELLABLE}。
     * 只是现在的价，不锁价也不锁库存。
     */
    Quote get(String entityNo, String storeNo, String skuNo);

    /**
     * @param priceMinor 门店现价，最小货币单位
     * @param salePaused 本店此刻临时停售（TDD-限量与临时停售）。只是告知，不在这里拒：真正拦在门店订单建单时
     */
    record Quote(String skuNo, String goodsNo, String title, long priceMinor, boolean salePaused) {}
}
