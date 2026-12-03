package ai.neargo.shop.food.dto;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** Full receivable of one root order in one method; no partial, mixed or caller payer identity. */
public record CollectTenderReq(@NotBlank @Pattern(regexp = "CASH|CARD|SCAN") String method,
        @JsonProperty(required = true) @Min(0) long amountMinor,
        @NotBlank @Pattern(regexp = "[A-Z]{3}") String currency,
        @Size(min = 1, max = 64) String authCode,
        @Size(min = 1, max = 64) String terminalRef) {
    @JsonAnySetter public void unknown(String key, Object value) { throw new IllegalArgumentException("Unknown tender field"); }
}
