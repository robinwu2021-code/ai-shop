package ai.neargo.shop.food.service;

/**
 * Food-side adapter to the core postpay settlement owner (TDD-餐饮店员整桌当面收款 §2.4).
 * The core re-verifies store, postpay acceptance, open receivable and amount; it owns idempotency by
 * {@code requestKey} and the only authoritative collection fact. No implementation exists until the core lands.
 */
public interface DiningTenderGateway {
    enum Method { CASH, CARD, SCAN }

    record Collect(String entityNo, String storeNo, String actorNo, String orderNo, Method method,
            long amountMinor, String currency, String authCode, String terminalRef, String requestKey) { }

    /** status: SUCCESS / PENDING / FAILED. */
    record Receipt(String orderNo, Method method, String status, long amountMinor, String currency,
            String tradeNo, Long paidAt) { }

    Receipt collect(Collect command);

    Receipt query(String entityNo, String storeNo, String actorNo, String orderNo, String requestKey);
}
