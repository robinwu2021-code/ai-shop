package ai.neargo.shop.beauty.dto;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** 没退成的售后不再处理，要写明原因给申请人看。 */
public record CloseServiceAftersaleReq(
        @NotBlank @Size(max = 64) String aftersaleNo,
        @Min(0) long expectedRevision,
        @NotBlank @Size(max = 200) String reason) {}
