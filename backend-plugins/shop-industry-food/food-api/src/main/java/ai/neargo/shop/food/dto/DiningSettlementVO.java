package ai.neargo.shop.food.dto;

import ai.neargo.shop.spi.trade.IndustryCheckoutPort.PaymentVO;
import ai.neargo.shop.spi.trade.IndustryStoreOrderPort.Discount;
import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;

/**
 * Single original-root settlement; paid cash and kitchen acceptance remain separate facts.
 *
 * <p>订单改造 V2：后付一桌结帐也用这个视图 —— {@code batchNo} 为空（一桌多批），{@code storeOrderNo} 是结帐建的门店订单号
 * （还没建成时为空，{@code orderNo}、{@code subOrderNo} 同它），之后按门店订单号走通用收款。
 *
 * @param payMethods 这张先付单现在能在线上付的方式；取不到支付方式目录时是空列表，没去读（取消、店员看、后付）时不带
 * @param discounts 一桌结帐选了会员、活动或券时，零售算出来的各项优惠；没选为空。{@code dueMinor} 已扣掉它们
 */
public record DiningSettlementVO(String settlementNo, String storeNo, String batchNo, String checkNo,
        String orderNo, String subOrderNo, String status, String currency, long dueMinor, String scopeHash,
        String confirmationDigest, long version, String batchStatus, String coreOrderStatus,
        PaymentVO payment, boolean readyToAccept, String storeOrderNo,
        @JsonInclude(JsonInclude.Include.NON_NULL) List<PayMethod> payMethods,
        @JsonInclude(JsonInclude.Include.NON_NULL) List<Discount> discounts) {
    /** @param name 展示名，字典里没有时同 {@code payChannel} */
    public record PayMethod(String payChannel, String name) {
    }

    public DiningSettlementVO(String settlementNo, String storeNo, String batchNo, String checkNo, String orderNo,
            String subOrderNo, String status, String currency, long dueMinor, String scopeHash,
            String confirmationDigest, long version, String batchStatus, String coreOrderStatus, PaymentVO payment,
            boolean readyToAccept, String storeOrderNo) {
        this(settlementNo, storeNo, batchNo, checkNo, orderNo, subOrderNo, status, currency, dueMinor, scopeHash,
                confirmationDigest, version, batchStatus, coreOrderStatus, payment, readyToAccept, storeOrderNo, null,
                null);
    }

    public DiningSettlementVO(String settlementNo, String storeNo, String batchNo, String checkNo, String orderNo,
            String subOrderNo, String status, String currency, long dueMinor, String scopeHash,
            String confirmationDigest, long version, String batchStatus, String coreOrderStatus, PaymentVO payment,
            boolean readyToAccept) {
        this(settlementNo, storeNo, batchNo, checkNo, orderNo, subOrderNo, status, currency, dueMinor, scopeHash,
                confirmationDigest, version, batchStatus, coreOrderStatus, payment, readyToAccept, null, null, null);
    }
}
