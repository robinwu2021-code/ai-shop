package ai.neargo.shop.food.dto;

import ai.neargo.shop.food.dto.BusinessReturnContracts.RefundVO;
import ai.neargo.shop.spi.trade.IndustryOrderAmendmentPort.Receipt;
import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public final class BusinessReturnApprovalContracts {
    private BusinessReturnApprovalContracts() {}

    public record ApproveReq(Long version, String reason, String replacementCartNo) {}

    public record ReplacementReq(Long version, String replacementBatchNo, String reason) {}

    public record ApprovalVO(
            String approvalNo,
            String returnNo,
            long version,
            String status,
            boolean pending,
            boolean originalPayableChanged,
            Receipt originalAmendment,
            String replacementBatchNo,
            String replacementOrderNo,
            @JsonInclude(JsonInclude.Include.NON_NULL) RefundVO refund) {}

    /** 补退：只退上一次没退成的那部分 */
    public record RefundRetryReq(@NotBlank @Size(max = 32) String returnNo) {}
}
