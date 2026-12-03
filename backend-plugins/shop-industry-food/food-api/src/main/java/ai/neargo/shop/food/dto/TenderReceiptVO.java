package ai.neargo.shop.food.dto;

/** status: SUCCESS / PENDING (resend the same Idempotency-Key to query) / FAILED. */
public record TenderReceiptVO(String orderNo, String method, String status, long amountMinor, String currency,
        String tradeNo, Long paidAt) { }
