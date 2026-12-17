package ai.neargo.shop.spi.pay;

import ai.neargo.shop.spi.pay.PaidCollectionPort.PaidCollection;

/**
 * 门店订单一张收款单（出码、付款链接）在支付服务那边的现状与作废（扫码篇 M6a，ADR-071）：合并对账按收款尝试表逐笔收尾、
 * 终端发起前撤回待付的收款码（Q2）时用。按支付单号只动这一张，不像 {@link OpenCollectionPort} 那样整单作废。
 */
public interface CollectionStatusPort {

    String PAID = "PAID", PENDING = "PENDING", VOIDED = "VOIDED", EXPIRED = "EXPIRED";

    /**
     * @param state {@link #PAID} / {@link #PENDING} / {@link #VOIDED} / {@link #EXPIRED}
     * @param paid  已付时可入账的收款（回查过金额、业务单号）；其余为空
     */
    record Status(String state, PaidCollection paid) {
    }

    /**
     * @return 查不到这张收款单时为空（调用方当作还没定，下一轮再查）
     * @throws RuntimeException 支付服务不可达，调用方下一轮再查
     */
    java.util.Optional<Status> status(String storeNo, String storeOrderNo, String payOrderNo);

    /**
     * 作废这一张收款单（near-pay 先向渠道补查收口，已付或结果不明不作废）。
     *
     * @return 作废后已经付不了（VOIDED / EXPIRED）才为 {@code true}
     * @throws RuntimeException 支付服务不可达
     */
    boolean voidOne(String storeNo, String payOrderNo, String operatorNo);
}
