package ai.neargo.shop.beauty.dto;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.List;

/** 到店后撤单或撤项（TDD-美业加项撤单与排班维护）：{@code taskNos} 空 = 整单；只能撤没开工、没付的。 */
public record CancelWorkOrderReq(@Min(0) long expectedRevision,
        @NotNull @Size(max = 10) List<@NotBlank @Size(max = 32) String> taskNos,
        @NotBlank @Size(max = 500) String reason) {}
