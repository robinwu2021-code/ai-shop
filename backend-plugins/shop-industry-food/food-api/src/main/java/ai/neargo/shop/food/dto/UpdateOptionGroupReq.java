package ai.neargo.shop.food.dto;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;

/** 改口味组的名称与可选数量；条目与适用菜品走整组替换。 */
public record UpdateOptionGroupReq(@NotBlank @Size(max = 32) String configNo, @NotNull @Min(0) Long version,
        @NotBlank @Size(max = 64) String name,
        @NotNull @DecimalMin("0") @Digits(integer = 12, fraction = 6) BigDecimal minQty,
        @NotNull @DecimalMin("0") @Digits(integer = 12, fraction = 6) BigDecimal maxQty) {
    @JsonAnySetter
    public void rejectUnknown(String name, Object value) {
        throw new IllegalArgumentException("Unknown group field");
    }
}
