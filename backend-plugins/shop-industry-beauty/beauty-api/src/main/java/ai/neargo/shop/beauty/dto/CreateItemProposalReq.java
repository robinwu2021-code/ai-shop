package ai.neargo.shop.beauty.dto;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.OffsetDateTime;

/** 请顾客确认加一项；各字段与直接加项（{@link AddWorkOrderItemReq}）同义。 */
public record CreateItemProposalReq(@NotBlank @Size(max = 32) String workOrderNo,
        @NotNull @Min(0) Long expectedRevision, @NotBlank @Size(max = 32) String skuNo,
        @Size(min = 1, max = 32) String personnelNo, OffsetDateTime startAt,
        @Size(min = 1, max = 32) String requestedPersonnelNo) {}
