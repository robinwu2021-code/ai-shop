package ai.neargo.shop.food.dto;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** 口味组、加料、配方、餐牌改状态共用；各自只认自己支持的目标状态，其余按参数错误拒绝。 */
public record SetConfigStatusReq(@NotBlank @Size(max = 32) String configNo, @NotNull @Min(0) Long version,
        @NotBlank @Size(max = 16) String status, @NotBlank @Size(max = 255) String reason) {
    @JsonAnySetter
    public void rejectUnknown(String name, Object value) {
        throw new IllegalArgumentException("Unknown status field");
    }
}
