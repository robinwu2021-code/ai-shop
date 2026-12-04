package ai.neargo.inventory.domain.service;

/** Read-only trace from a paid order reservation through physical issue and accepted returns. */
public interface InventoryOrderTraceService {
    /** 不限账本（内嵌：商城先判过这张单是谁的） */
    default InventoryOrderTrace trace(String orderNo) {
        return trace(orderNo, null, null);
    }

    /**
     * 限定范围的轨迹（独立服务用，TDD-进销存独立服务与多业态 §2.31）：{@code ownerId} 非空只看这本账，
     * {@code systemCode} 非空只看这个调用系统的账；两者都空同 {@link #trace(String)}。
     */
    InventoryOrderTrace trace(String orderNo, String ownerId, String systemCode);

    record InventoryOrderTrace(String orderNo, java.util.List<Reservation> reservations,
                               java.util.List<SyncEvent> syncEvents) {
        public InventoryOrderTrace(String orderNo, java.util.List<Reservation> reservations) {
            this(orderNo, reservations, java.util.List.of());
        }
    }
    record SyncEvent(String aggregateId, String eventType, String source, String status, String outboxMode) { }
    record Reservation(String reservationId, String ownerId, String status, Integer lifecycleVersion,
                       String outboundNo, java.time.LocalDateTime createdAt,
                       java.util.List<Line> lines) { }
    record Line(Integer lineNo, String fulfillmentRef, String itemId, String locationId,
                Integer reservedQty, Integer issuedQty, Integer releasedQty, String outboundNo,
                java.time.LocalDateTime issuedAt, String updatedBy,
                java.util.List<Ledger> issueLedger, java.util.List<ReturnReceipt> returns) { }
    record Ledger(Long id, String docNo, String reasonCode, Integer qtyDelta, Integer balanceBefore,
                  Integer balanceAfter, String operator, String createdBy, java.time.LocalDateTime occurredAt) { }
    record ReturnReceipt(String receiptNo, String afterSaleNo, Integer qty, String quality,
                         String locationId, String inboundNo, String createdBy,
                         java.time.LocalDateTime createdAt) { }
}
