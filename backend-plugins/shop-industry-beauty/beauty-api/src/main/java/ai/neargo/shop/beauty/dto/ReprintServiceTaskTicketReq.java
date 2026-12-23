package ai.neargo.shop.beauty.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** 补印自己这一项的任务单。 */
public record ReprintServiceTaskTicketReq(
        @NotBlank @Size(max = 64) String workOrderNo,
        @NotBlank @Size(max = 64) String taskNo,
        @NotBlank @Size(max = 60) String reason) {}
