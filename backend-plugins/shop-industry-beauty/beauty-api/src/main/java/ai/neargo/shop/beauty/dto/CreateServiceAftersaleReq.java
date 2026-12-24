package ai.neargo.shop.beauty.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * 对做过的一项服务提售后（TDD-美业售后与按量退）。
 *
 * @param handling    {@code REFUND} 退款、{@code REDO} 补做
 * @param amountMinor 要退的金额；退款必填，补做不带
 * @param reason      原因，只给店里看
 * @param images      照片的素材键（{@code /biz/upload/image?bizType=AFTERSALE} 返回的 assetKey），没有传 []
 */
public record CreateServiceAftersaleReq(
        @NotBlank @Size(max = 64) String workOrderNo,
        @NotBlank @Size(max = 64) String taskNo,
        @NotNull @Pattern(regexp = ServiceAftersaleVO.REFUND + "|" + ServiceAftersaleVO.REDO) String handling,
        @Positive Long amountMinor,
        @NotBlank @Size(max = 200) String reason,
        @NotNull @Size(max = 6) List<@NotBlank @Size(max = 200) String> images) {}
