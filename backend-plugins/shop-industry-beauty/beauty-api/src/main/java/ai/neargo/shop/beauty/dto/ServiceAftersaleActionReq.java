package ai.neargo.shop.beauty.dto;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** 售后上不带别的参数的动作：重试退款、已补做。 */
public record ServiceAftersaleActionReq(
        @NotBlank @Size(max = 64) String aftersaleNo,
        @Min(0) long expectedRevision) {}
