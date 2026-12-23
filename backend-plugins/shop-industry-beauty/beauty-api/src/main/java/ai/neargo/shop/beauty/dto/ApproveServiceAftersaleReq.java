package ai.neargo.shop.beauty.dto;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

/** 批准售后。{@code amountMinor} 是同意退的金额，可以和申请的不同；退款必填，补做不带。 */
public record ApproveServiceAftersaleReq(
        @NotBlank @Size(max = 64) String aftersaleNo,
        @Min(0) long expectedRevision,
        @Positive Long amountMinor) {}
