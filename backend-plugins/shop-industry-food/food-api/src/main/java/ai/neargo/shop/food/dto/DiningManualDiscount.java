package ai.neargo.shop.food.dto;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * 结帐时的人工折扣（TDD-餐饮结帐折扣抹零与会员券 §3），种类与数值同零售柜台。在活动之后的菜钱上算，不减服务费；不能和券一起用。
 *
 * @param kind          {@code AMOUNT} 减 {@code amountMinor} / {@code PERCENT} 收 {@code payableRateBp}（九折 = 9000）
 * @param reason        为什么打折，必填
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record DiningManualDiscount(@NotNull @Pattern(regexp = "AMOUNT|PERCENT") String kind,
        @Min(1) @Max(99_999_999_999L) Long amountMinor, @Min(0) @Max(9_999) Integer payableRateBp,
        @NotBlank @Size(max = 64) String reason) {
    public static final String AMOUNT = "AMOUNT";
    public static final String PERCENT = "PERCENT";

    @JsonIgnore
    @AssertTrue(message = "AMOUNT takes amountMinor; PERCENT takes payableRateBp")
    public boolean isShapeValid() {
        return AMOUNT.equals(kind) ? amountMinor != null && payableRateBp == null
                : payableRateBp != null && amountMinor == null;
    }
}
