package ai.neargo.shop.food.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.LocalDate;
import java.util.List;

/** Restaurant placement outcome; UNKNOWN is not order acceptance or payment success. */
public record DiningOrderBatchVO(String batchNo, String storeNo, String checkNo, String cartNo,
        long cartVersion, String quoteNo, String status, String payMode, LocalDate businessDate,
        String orderNo, String subOrderNo, String coreStatus, String currency, Long amountMinor, long version,
        @JsonInclude(JsonInclude.Include.NON_NULL) String tableNo,
        @JsonInclude(JsonInclude.Include.NON_NULL) List<DiningBatchItemVO> items) {
    public DiningOrderBatchVO(String batchNo, String storeNo, String checkNo, String cartNo,
            long cartVersion, String quoteNo, String status, String payMode, LocalDate businessDate,
            String orderNo, String subOrderNo, String coreStatus, String currency, Long amountMinor, long version) {
        this(batchNo, storeNo, checkNo, cartNo, cartVersion, quoteNo, status, payMode, businessDate, orderNo,
                subOrderNo, coreStatus, currency, amountMinor, version, null, null);
    }
}
