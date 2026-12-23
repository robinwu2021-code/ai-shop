package ai.neargo.shop.beauty.dto;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;

/**
 * 提前结束一项服务（TDD-美业换人接手与提前结束）。
 *
 * @param expectedTaskRevision 任务的期望版本（详情里的 taskRevision）
 * @param doneQty 做了的份数，小于任务的份数；0 表示一点没做，任务记作废。做满的走完工
 * @param reason 原因，只给店里看
 */
public record StopServiceTaskReq(
        @Min(0) long expectedTaskRevision,
        @NotNull @DecimalMin("0") @Digits(integer = 6, fraction = 2) BigDecimal doneQty,
        @NotBlank @Size(max = 100) String reason) {}
