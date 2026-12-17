package ai.neargo.shop.food.dto;

import ai.neargo.shop.spi.trade.IndustryCheckoutPort.PaymentVO;

/**
 * Single original-root settlement; paid cash and kitchen acceptance remain separate facts.
 *
 * <p>订单改造 V2：后付一桌结帐也用这个视图 —— {@code batchNo} 为空（一桌多批），{@code storeOrderNo} 是结帐建的门店订单号
 * （还没建成时为空，{@code orderNo}、{@code subOrderNo} 同它），之后按门店订单号走通用收款。
 */
public record DiningSettlementVO(String settlementNo, String storeNo, String batchNo, String checkNo,
        String orderNo, String subOrderNo, String status, String currency, long dueMinor, String scopeHash,
        String confirmationDigest, long version, String batchStatus, String coreOrderStatus,
        PaymentVO payment, boolean readyToAccept, String storeOrderNo) {
    public DiningSettlementVO(String settlementNo, String storeNo, String batchNo, String checkNo, String orderNo,
            String subOrderNo, String status, String currency, long dueMinor, String scopeHash,
            String confirmationDigest, long version, String batchStatus, String coreOrderStatus, PaymentVO payment,
            boolean readyToAccept) {
        this(settlementNo, storeNo, batchNo, checkNo, orderNo, subOrderNo, status, currency, dueMinor, scopeHash,
                confirmationDigest, version, batchStatus, coreOrderStatus, payment, readyToAccept, null);
    }
}
