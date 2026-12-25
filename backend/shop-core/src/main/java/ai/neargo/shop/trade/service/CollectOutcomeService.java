package ai.neargo.shop.trade.service;

/**
 * 按收款键查「这笔有没有记上」（TDD-收银读端补字段与小修 §2.15）：收银机送出收款后没收到回应时用。只读。
 *
 * <p>键是记账时的 {@code Idempotency-Key}。门店参与散列，别的门店用过同一把键在这里等于没有。
 */
public interface CollectOutcomeService {

    /**
     * @param storeOrderNo 这笔要记到哪张单，可空；只在没记上时用，不是本店的单回 {@code NOT_FOUND}
     */
    Outcome outcome(OfflineRecordService.Scope scope, String idempotencyKey, String storeOrderNo);

    /** 记上了；记上过、后来作废了；此刻没记上（迟到的请求仍可能到）。退了款的仍是记上了，看 {@link Recorded#status} */
    enum State { RECORDED, VOIDED, NOT_RECORDED }

    /**
     * @param record 没记上为空
     * @param order  记上了取那笔记到的单，否则取入参的单；都没有为空
     */
    record Outcome(State state, Recorded record, OrderNow order) {}

    /** @param splitShareNo 收的是分帐的哪一份；不是分帐为空 */
    record Recorded(String recordNo, String storeOrderNo, String splitShareNo, long amountMinor, String currency,
            String method, String receivedAt, String recordedAt, String status) {}

    /** 单现在的样子，状态的取值与门店订单详情相同 */
    record OrderNow(String storeOrderNo, String status, String currency, long totalMinor, long paidMinor,
            long refundedMinor) {
        public static OrderNow of(StoreOrderService.SaleAmounts o) {
            return new OrderNow(o.storeOrderNo(), o.status(), o.currency(), o.totalMinor(), o.paidMinor(),
                    o.refundedMinor());
        }
    }
}
