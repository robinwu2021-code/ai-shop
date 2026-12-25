package ai.neargo.shop.beauty.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** 给哪一张服务单出码，或收回它的码。 */
public record WorkOrderPassReq(@NotBlank @Size(max = 32) String workOrderNo) {}
