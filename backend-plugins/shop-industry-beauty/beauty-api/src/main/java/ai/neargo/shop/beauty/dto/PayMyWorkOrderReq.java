package ai.neargo.shop.beauty.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

/**
 * 顾客自己付服务单；后两项是账单上看到的，对不上就不收。
 *
 * @param expectedRevision 账单的 {@code revision}
 * @param expectedDueMinor 账单的 {@code dueMinor}
 */
public record PayMyWorkOrderReq(@NotBlank @Size(max = 32) String workOrderNo,
        @NotNull @PositiveOrZero Long expectedRevision, @NotNull @PositiveOrZero Long expectedDueMinor) {}
