package ai.neargo.shop.food.dto;

import ai.neargo.shop.food.dto.BusinessReturnContracts.RefundVO;
import ai.neargo.shop.spi.trade.IndustryOrderAmendmentPort.Receipt;
import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public final class BusinessReturnApprovalContracts {
    private BusinessReturnApprovalContracts() {}

    public record ApproveReq(Long version, String reason, String replacementCartNo) {}

    /** 批准的对外请求：编号放请求体。{@link ApproveReq} 会存档并算进防重指纹，不往里加字段。 */
    public record DecideReq(
            @NotBlank @Size(max = 32) String returnNo,
            Long version,
            String reason,
            String replacementCartNo) {
        public ApproveReq command() {
            return new ApproveReq(version, reason, replacementCartNo);
        }
    }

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
