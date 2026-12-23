package ai.neargo.shop.food.dto;

import ai.neargo.shop.spi.inventory.MaterialCatalogFacts;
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
 * Staff chooses the real customer; neither employee identity nor merchant scope can come from this
 * body.
 */
public record CreateStaffDiningOrderReq(
        @JsonDeserialize(using = MaterialCatalogFacts.TextDeserializer.class) @Size(max = 32)
                String buyerNo,
        @JsonDeserialize(using = MaterialCatalogFacts.TextDeserializer.class)
                @NotBlank
                @Size(max = 32)
                String cartNo,
        @JsonProperty(required = true)
                @JsonDeserialize(using = CatalogRevisionDeserializer.class)
                @Min(0)
                long version,
        @JsonDeserialize(using = MaterialCatalogFacts.TextDeserializer.class)
                @NotBlank
                @Size(max = 32)
                String quoteNo,
        @JsonDeserialize(using = MaterialCatalogFacts.TextDeserializer.class)
                @NotBlank
                @Pattern(regexp = "[0-9a-f]{64}")
                String confirmationDigest,
        @JsonDeserialize(using = MaterialCatalogFacts.TextDeserializer.class)
                @NotBlank
                @Pattern(regexp = "POSTPAY|PREPAY")
                String payMode,
        @JsonDeserialize(using = MaterialCatalogFacts.TextDeserializer.class)
                @JsonInclude(JsonInclude.Include.NON_NULL)
                @Size(max = 32)
                String partyNo,
        /** 员工代客先付堂食选的桌（可不选），冻结在批次上（TDD-餐饮先付堂食 §2.5）；后付不收。 */
        @JsonDeserialize(using = MaterialCatalogFacts.TextDeserializer.class)
                @JsonInclude(JsonInclude.Include.NON_NULL)
                @Size(max = 32)
                String tableNo,
        /** 整单备注（可空）。 */
        @JsonDeserialize(using = MaterialCatalogFacts.TextDeserializer.class)
                @JsonInclude(JsonInclude.Include.NON_NULL)
                @Size(max = 200)
                @Pattern(regexp = "[^\\p{Cntrl}]*")
                String note,
        /** 散客外带的称呼（可空），取餐时喊人用；给了会员或挂在桌上就不收（TDD-餐饮店员代下外带先付后付）。 */
        @JsonDeserialize(using = MaterialCatalogFacts.TextDeserializer.class)
                @JsonInclude(JsonInclude.Include.NON_NULL)
                @Size(max = 64)
                @Pattern(regexp = "[^\\p{Cntrl}]*")
                String partyName) {
    public CreateStaffDiningOrderReq {
        note = note == null || note.isBlank() ? null : note.strip();
        partyName = partyName == null || partyName.isBlank() ? null : partyName.strip();
    }

    public CreateStaffDiningOrderReq(String buyer, String cart, long version, String quote, String digest,
            String mode, String party, String table, String note) {
        this(buyer, cart, version, quote, digest, mode, party, table, note, null);
    }

    public CreateStaffDiningOrderReq(String buyer, String cart, long version, String quote, String digest,
            String mode, String party, String table) {
        this(buyer, cart, version, quote, digest, mode, party, table, null);
    }

    public CreateStaffDiningOrderReq(
            String buyer, String cart, long version, String quote, String digest, String mode) {
        this(buyer, cart, version, quote, digest, mode, null, null);
    }

    public CreateStaffDiningOrderReq(
            String buyer, String cart, long version, String quote, String digest, String mode, String party) {
        this(buyer, cart, version, quote, digest, mode, party, null);
    }

    /**
     * Reuses original cart/quote validation without converting staff identity into consumer
     * consent.
     */
    public CreateDiningOrderReq order() {
        return new CreateDiningOrderReq(cartNo, version, quoteNo, confirmationDigest, payMode, note);
    }

    @JsonAnySetter
    public void unknown(String key, Object value) {
        throw new IllegalArgumentException("Unknown staff dining order field");
    }
}
