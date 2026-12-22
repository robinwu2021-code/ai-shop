package ai.neargo.shop.food.dto;

import ai.neargo.shop.spi.product.CatalogRevisionDeserializer;
import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import tools.jackson.databind.annotation.JsonDeserialize;

/**
 * Frozen source confirmation and intent only; no client amount or payer identity.
 *
 * @param returnUrl 付完跳回的地址，可空；只收 {@code shop.food.h5.return-origins} 里的来源。不属于付款内容：重放换了地址仍是同一笔
 */
public record PayDiningSettlementReq(@JsonProperty(required = true) @JsonDeserialize(using = CatalogRevisionDeserializer.class) @Min(0) long version,
        @NotBlank @Pattern(regexp = "[0-9a-f]{64}") String confirmationDigest,
        @NotBlank @Size(max = 32) String payChannel,
        @JsonInclude(JsonInclude.Include.NON_NULL) @Size(max = 512) String returnUrl) {
    public PayDiningSettlementReq(long version, String confirmationDigest, String payChannel) {
        this(version, confirmationDigest, payChannel, null);
    }

    public PayDiningSettlementReq withoutReturnUrl() {
        return returnUrl == null ? this : new PayDiningSettlementReq(version, confirmationDigest, payChannel);
    }

    @JsonAnySetter public void unknown(String key, Object value) { throw new IllegalArgumentException("Unknown settlement field"); }
}
