package ai.neargo.shop.spi.trade;

/**
 * 行业代顾客要门店订单的付款链接（TDD-美业结账改走零售门店订单 S9：美业 H5 预约线上付）。宿主委托门店订单出码的同一套
 * （{@code /biz/store-orders/collections}）：金额 = 应付减已收，同一 {@code requestKey} 回同一条，有效期不超过 24 小时；
 * 同一订单同一时刻只有一笔收款尝试（ADR-071），顾客与柜台不会双收。没有店员在场：不向 near-pay 传操作员（照立牌收款）。
 */
public interface StoreOrderCollectionPort {

    /**
     * @param storeOrderNo  本店本主体的门店订单号（行业经 {@link IndustryStoreOrderPort#create} 建的）
     * @param requestKey    幂等键：同键回同一条链接
     * @param expireMinutes 有效分钟数；空 = near-pay 默认
     */
    record LinkCommand(String entityNo, String storeNo, String storeOrderNo, String requestKey, Integer expireMinutes) {}

    /** @param payUrl near-pay 收银台地址 */
    record Link(String storeOrderNo, String payOrderNo, String payUrl, java.time.OffsetDateTime expireAt) {}

    Link link(LinkCommand command);
}
