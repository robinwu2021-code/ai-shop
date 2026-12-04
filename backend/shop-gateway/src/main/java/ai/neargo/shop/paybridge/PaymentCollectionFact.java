package ai.neargo.shop.paybridge;

import com.fasterxml.jackson.annotation.JsonIgnore;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

/**
 * near-pay 签名的支付成功快照。v1/v2 来自原库链路（带数字 id）；v3 来自收单库链路：不带数字 id，
 * 以 {@code tenantNo + storeNo} 定门店（TDD-沙箱收款消息与SSE 2026-12-04 增量）。
 */
public record PaymentCollectionFact(
        @Min(1) @Max(3) int schemaVersion,
        @Min(2) @Max(2) int stateVersion,
        @NotBlank @Size(max = 64)
                @Pattern(regexp = "PAYMENT_SUCCEEDED\\|(O[0-9]{1,19}|PO[A-Za-z0-9]{1,44})\\|2")
                String eventId,
        @NotBlank @Size(max = 64) @Pattern(regexp = "PAYMENT_SUCCEEDED") String eventType,
        @Positive Long payAppId,
        @NotBlank @Pattern(regexp = "CHECKOUT|INTERNAL|BIZ|PARTNER") String sourceType,
        @Positive Long sourceId,
        @NotBlank @Size(max = 64) String payOrderNo,
        @NotBlank @Size(max = 64) String outOrderNo,
        @NotBlank @Pattern(regexp = "CHECKOUT_QR|BIZ_COLLECT|SANDBOX_H5|MALL_ORDER") String bizType,
        @NotBlank @Size(max = 128) String bizNo,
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
        /** v3：门店所属平台商户号，只留档，不参与归属。 */
        @Pattern(regexp = "[A-Za-z0-9_-]{1,64}") String merchantNo) {

    public PaymentCollectionFact(int schemaVersion, int stateVersion, String eventId, String eventType,
            Long payAppId, String sourceType, Long sourceId, String payOrderNo, String outOrderNo,
            String bizType, String bizNo, Long storeId, String market, String currency, long amountMinor,
            long paidMinor, String paymentNo, String outTradeNo, String payChannel, String channelTradeNo,
            long succeededAt, String storeNo, String tenantNo, String entityNo) {
        this(schemaVersion, stateVersion, eventId, eventType, payAppId, sourceType, sourceId, payOrderNo,
                outOrderNo, bizType, bizNo, storeId, market, currency, amountMinor, paidMinor, paymentNo,
                outTradeNo, payChannel, channelTradeNo, succeededAt, storeNo, tenantNo, entityNo, null);
    }

    /** 收单库链路的快照 */
    @JsonIgnore
    public boolean acquiring() {
        return schemaVersion == 3;
    }

    /**
     * 原库快照必带数字 id；收单库快照不带，改带租户、门店号、商户号，且只用于商城下单（{@code INTERNAL/MALL_ORDER}）。
     * H5 扫码收款沿用 v2（near-pay {@code MERCHANT_COLLECTION}，9bca9ae2），一类收款只走一种快照，免得两个 eventId 各入一次账。
     */
    @JsonIgnore
    @AssertTrue(message = "fields do not match the schema version")
    public boolean isShapedForVersion() {
        if (!acquiring()) return payAppId != null && sourceId != null && storeId != null;
        return payAppId == null && sourceId == null && storeId == null
                && tenantNo != null && storeNo != null && merchantNo != null
                && eventId != null && eventId.equals("PAYMENT_SUCCEEDED|" + payOrderNo + "|2")
                && "INTERNAL".equals(sourceType) && "MALL_ORDER".equals(bizType);
    }

    /** 商城下单的支付成功：回执后还要把订单推到已支付 */
    @JsonIgnore
    public boolean mallOrder() {
        return acquiring() && "MALL_ORDER".equals(bizType);
    }
}
