package ai.neargo.shop.paybridge;

import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

public record PaymentCollectionFact(
        @Min(1) @Max(2) int schemaVersion,
        @Min(2) @Max(2) int stateVersion,
        @NotBlank @Size(max = 64) @Pattern(regexp = "PAYMENT_SUCCEEDED\\|O[0-9]{1,19}\\|2")
                String eventId,
        @NotBlank @Size(max = 64) @Pattern(regexp = "PAYMENT_SUCCEEDED") String eventType,
        @NotNull @Positive Long payAppId,
        @NotBlank @Pattern(regexp = "CHECKOUT|INTERNAL|BIZ|PARTNER") String sourceType,
        @NotNull @Positive Long sourceId,
        @NotBlank @Size(max = 64) String payOrderNo,
        @NotBlank @Size(max = 64) String outOrderNo,
        @NotBlank @Pattern(regexp = "CHECKOUT_QR|BIZ_COLLECT|SANDBOX_H5") String bizType,
        @NotBlank @Size(max = 128) String bizNo,
        /** 门店的数字外部 id；near-pay 没有时为空（28 号 X1），门店以 {@code storeNo} 定位 */
        @Positive Long storeId,
        @NotBlank @Size(max = 8) String market,
        @NotBlank @Pattern(regexp = "[A-Z]{3}") String currency,
        @Positive long amountMinor,
        @Positive long paidMinor,
        @NotBlank @Size(max = 64) String paymentNo,
        @NotBlank @Size(max = 128) String outTradeNo,
        @NotBlank @Size(max = 32) String payChannel,
        @NotBlank @Size(max = 128) String channelTradeNo,
        @Positive long succeededAt,
        /** The store near-pay resolved from the paid order; absent in senders before 2026-11-16. */
        @Size(max = 64) @Pattern(regexp = "[A-Za-z0-9_-]{1,64}") String storeNo,
        @Pattern(regexp = "[A-Za-z0-9_-]{1,64}") String tenantNo,
        @Pattern(regexp = "[A-Za-z0-9_-]{1,64}") String entityNo,
        /** 以下四项 near-pay 扫码篇 NP-4 起才带：平台产品、付款方式、收款入口、终端号 */
        @Size(max = 32) String platformProduct,
        @Size(max = 32) String paymentMethod,
        @Size(max = 32) String payEntry,
        @Size(max = 64) String terminalNo) {

    /** 门店号与数字 id 至少给一个，否则无从定位门店 */
    @JsonIgnore
    @AssertTrue
    public boolean isStoreGiven() {
        return storeNo != null || storeId != null;
    }
}
