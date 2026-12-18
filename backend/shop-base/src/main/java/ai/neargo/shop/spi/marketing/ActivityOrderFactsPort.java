package ai.neargo.shop.spi.marketing;

/** Trusted persisted order facts used when committing or returning marketing capacity. */
public interface ActivityOrderFactsPort {
    Fact find(String tenantNo, String orderNo, String entityNo, String storeNo);
    /** 这一笔下单成没成（不看之后取消没有）：会员营销库占住的券据此算用掉还是放开 */
    boolean placed(String tenantNo, String orderNo);
    record Fact(String subOrderNo, String userNo, String status, long goodsAmountMinor, int goodsQuantity) { }
}
