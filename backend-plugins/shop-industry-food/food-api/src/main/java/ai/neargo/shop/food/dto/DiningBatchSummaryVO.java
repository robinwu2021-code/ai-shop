package ai.neargo.shop.food.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/** {@code tableNo}, {@code quotedAmountMinor}, {@code items} are what was ordered, not current due or returns.
 * {@code partyName} 是散客外带下单时留的称呼。
 * Local source summary only: original quote/binding references do not assert current due or payment status.
 */
public record DiningBatchSummaryVO(String batchNo,String storeNo,String originalCheckNo,List<String> currentCheckNos,
        boolean membershipAuthoritative,String status,String orderSource,LocalDate businessDate,String fulfillment,
        String payMode,String quoteNo,String quoteHash,Instant createdAt,Instant acceptedAt,Instant scheduledAt,
        long version,List<OriginalBindingVO> originalBindings,
        @JsonInclude(JsonInclude.Include.NON_NULL) String tableNo,
        @JsonInclude(JsonInclude.Include.NON_NULL) Long quotedAmountMinor,
        @JsonInclude(JsonInclude.Include.NON_NULL) String currency,
        @JsonInclude(JsonInclude.Include.NON_NULL) List<DiningBatchItemVO> items,
        @JsonInclude(JsonInclude.Include.NON_NULL) String partyName) {
    public DiningBatchSummaryVO(String batchNo,String storeNo,String originalCheckNo,List<String> currentCheckNos,
            boolean membershipAuthoritative,String status,String orderSource,LocalDate businessDate,String fulfillment,
            String payMode,String quoteNo,String quoteHash,Instant createdAt,Instant acceptedAt,Instant scheduledAt,
            long version,List<OriginalBindingVO> originalBindings) {
        this(batchNo,storeNo,originalCheckNo,currentCheckNos,membershipAuthoritative,status,orderSource,businessDate,
                fulfillment,payMode,quoteNo,quoteHash,createdAt,acceptedAt,scheduledAt,version,originalBindings,
                null,null,null,null,null);
    }
    public DiningBatchSummaryVO {
        currentCheckNos=List.copyOf(currentCheckNos); originalBindings=List.copyOf(originalBindings);
        if(items!=null) items=List.copyOf(items);
    }
    /** Binding status is the local BOUND/REVERSED association state, never a funds result. */
    public record OriginalBindingVO(String bindingNo,String paymentRootNo,String storeOrderNo,String bindingStatus) { }
}
