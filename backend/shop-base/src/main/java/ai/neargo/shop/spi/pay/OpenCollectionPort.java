package ai.neargo.shop.spi.pay;

/**
 * 门店订单还开着的收款单（出码、付款链接，在支付服务那边）。订单改造 C6：取消订单前先作废它们，顾客再扫旧码付不了。
 */
public interface OpenCollectionPort {

    /**
     * 作废这张门店订单名下还没付的收款单。
     *
     * @return {@code true}：已经没有待确认的收款单（全部作废、过期，或本来就没有）；{@code false}：有一张作废不了（付款结果未定）
     *         或已经收了钱，调用方不能取消
     * @throws RuntimeException 支付服务不可达，调用方按失败处理（不取消）
     */
    boolean voidOpen(String storeNo, String storeOrderNo, String operatorNo);
}
