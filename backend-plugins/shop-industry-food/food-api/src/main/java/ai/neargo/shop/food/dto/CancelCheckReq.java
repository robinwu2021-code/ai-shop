package ai.neargo.shop.food.dto;

import com.fasterxml.jackson.annotation.JsonAnySetter;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * 作废一张已放台的帐单。
 *
 * @param writeOff 还有没收的钱时必须为真（按坏帐作废）；空 = 假
 */
public record CancelCheckReq(@NotNull @Min(0) Long version, @NotBlank @Size(max = 255) String reason,
        Boolean writeOff) {
    @JsonAnySetter
    public void rejectUnknown(String name, Object value) {
        throw new IllegalArgumentException("Unknown check parameter");
    }
}
