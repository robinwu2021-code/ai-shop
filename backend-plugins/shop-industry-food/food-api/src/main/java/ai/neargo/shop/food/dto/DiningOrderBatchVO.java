package ai.neargo.shop.food.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/**
 * Restaurant placement outcome; UNKNOWN is not order acceptance or payment success.
 *
 * <p>{@code settlementNo} 起的四样只有顾客凭登录身份看自己的先付单时才有，换一台手机也能接着付款、退菜。
 *
 * @param settlementNo 最近一张没取消的结帐单
 * @param confirmationDigest 下单时确认的那份，建结帐单时原样带回
 * @param payExpiresAt 还没付清时零售订单的付款截止；读不到就没有
 * @param returnNos 这张单的退菜申请，新的在前
 * @param partyName 散客外带的称呼
 * @param pickupPayment 店员后付外带收款的现状，只有店员看单个批次时有
 */
public record DiningOrderBatchVO(String batchNo, String storeNo, String checkNo, String cartNo,
        long cartVersion, String quoteNo, String status, String payMode, LocalDate businessDate,
        String orderNo, String subOrderNo, String coreStatus, String currency, Long amountMinor, long version,
        @JsonInclude(JsonInclude.Include.NON_NULL) String tableNo,
        @JsonInclude(JsonInclude.Include.NON_NULL) List<DiningBatchItemVO> items,
        @JsonInclude(JsonInclude.Include.NON_NULL) String settlementNo,
        @JsonInclude(JsonInclude.Include.NON_NULL) String confirmationDigest,
        @JsonInclude(JsonInclude.Include.NON_NULL) Instant payExpiresAt,
        @JsonInclude(JsonInclude.Include.NON_NULL) List<String> returnNos,
        @JsonInclude(JsonInclude.Include.NON_NULL) String partyName,
        @JsonInclude(JsonInclude.Include.NON_NULL) UnpaidPickupVO.Payment pickupPayment) {
    public DiningOrderBatchVO(String batchNo, String storeNo, String checkNo, String cartNo,
            long cartVersion, String quoteNo, String status, String payMode, LocalDate businessDate,
            String orderNo, String subOrderNo, String coreStatus, String currency, Long amountMinor, long version,
            String tableNo, List<DiningBatchItemVO> items, String settlementNo, String confirmationDigest,
            Instant payExpiresAt, List<String> returnNos, String partyName) {
        this(batchNo, storeNo, checkNo, cartNo, cartVersion, quoteNo, status, payMode, businessDate, orderNo,
                subOrderNo, coreStatus, currency, amountMinor, version, tableNo, items, settlementNo,
                confirmationDigest, payExpiresAt, returnNos, partyName, null);
    }

    public DiningOrderBatchVO withPickupPayment(UnpaidPickupVO.Payment payment) {
        return new DiningOrderBatchVO(batchNo, storeNo, checkNo, cartNo, cartVersion, quoteNo, status, payMode,
                businessDate, orderNo, subOrderNo, coreStatus, currency, amountMinor, version, tableNo, items,
                settlementNo, confirmationDigest, payExpiresAt, returnNos, partyName, payment);
    }

    public DiningOrderBatchVO(String batchNo, String storeNo, String checkNo, String cartNo,
            long cartVersion, String quoteNo, String status, String payMode, LocalDate businessDate,
            String orderNo, String subOrderNo, String coreStatus, String currency, Long amountMinor, long version) {
        this(batchNo, storeNo, checkNo, cartNo, cartVersion, quoteNo, status, payMode, businessDate, orderNo,
                subOrderNo, coreStatus, currency, amountMinor, version, null, null);
    }

    public DiningOrderBatchVO(String batchNo, String storeNo, String checkNo, String cartNo,
            long cartVersion, String quoteNo, String status, String payMode, LocalDate businessDate,
            String orderNo, String subOrderNo, String coreStatus, String currency, Long amountMinor, long version,
            String tableNo, List<DiningBatchItemVO> items) {
        this(batchNo, storeNo, checkNo, cartNo, cartVersion, quoteNo, status, payMode, businessDate, orderNo,
                subOrderNo, coreStatus, currency, amountMinor, version, tableNo, items, null, null, null, null, null);
    }
}
