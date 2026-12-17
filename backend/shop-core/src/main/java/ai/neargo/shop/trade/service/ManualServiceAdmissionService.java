package ai.neargo.shop.trade.service;

import ai.neargo.shop.spi.trade.ManualServiceAdmissionPort.PrepareCounterReq;
import ai.neargo.shop.spi.trade.ManualServiceAdmissionPort.CounterCheckoutQuote;
import ai.neargo.shop.spi.trade.ManualServiceAdmissionPort.AcceptCounterReq;
import ai.neargo.shop.spi.trade.ManualServiceAdmissionPort.CounterConfirmation;
import ai.neargo.shop.spi.trade.ManualServiceAdmissionPort.PlaceCounterReq;
import ai.neargo.shop.spi.trade.CheckoutPort.CheckoutResult;
import ai.neargo.shop.spi.trade.CheckoutPort.OperationRef;
import ai.neargo.shop.spi.trade.CheckoutPort.CheckoutQuote;
import ai.neargo.shop.spi.trade.CheckoutPort.CheckoutScope;
import ai.neargo.shop.spi.trade.CheckoutPort.PrepareCheckoutReq;
import ai.neargo.shop.spi.trade.CheckoutPort.SourceLookup;
import ai.neargo.shop.spi.trade.ManualServiceAdmissionPort.ConfirmManualReceipt;
import ai.neargo.shop.spi.trade.ManualServiceAdmissionPort.ManualAdmissionView;
import ai.neargo.shop.spi.trade.ManualServiceAdmissionPort.ManualLookup;
import ai.neargo.shop.spi.trade.ManualServiceAdmissionPort.ManualSourceFacts;

/** Local Core owns receipt durability and recovery; remote callers cannot manufacture approval. */
public interface ManualServiceAdmissionService {
    /** Shared counter quote keeps actual party identity separate from purchase acceptance. */
    CounterCheckoutQuote prepareCounter(CheckoutScope scope, PrepareCounterReq request);

    /** Read the immutable original displayed quote under current merchant scope. */
    CounterCheckoutQuote readCounterQuote(CheckoutScope scope, OperationRef operation);
    ai.neargo.shop.spi.trade.ManualServiceAdmissionPort.CounterQuoteState readCounterState(CheckoutScope scope, OperationRef operation);

    /** Explicit current cashier acceptance is required independently from member identity. */
    CounterConfirmation acceptCounter(CheckoutScope scope, AcceptCounterReq request);

    /** Finalize only the accepted original through common stock and persistence owners. */
    CheckoutResult placeCounter(CheckoutScope scope, PlaceCounterReq request);

    CheckoutQuote prepare(CheckoutScope scope, PrepareCheckoutReq request);

    ManualAdmissionView confirm(CheckoutScope scope, ConfirmManualReceipt request);

    ManualAdmissionView query(CheckoutScope scope, ManualLookup request);

    ManualSourceFacts source(CheckoutScope scope, SourceLookup request);

    /** Observe/retry only the same original pending stock operation, bounded to 1..100 rows. */
    int recoverPending(int limit);

    /** The public route's owner number is checked before a receipt can have any effect. */
    ManualAdmissionView confirmForOrder(
            CheckoutScope scope, String orderNo, ConfirmManualReceipt request);

    /** Public recovery cannot cross an operation's original common order. */
    ManualAdmissionView queryForOrder(CheckoutScope scope, String orderNo, ManualLookup request);

    /** Public observation cannot cross an operation's original common order. */
    ManualSourceFacts sourceForOrder(CheckoutScope scope, String orderNo, SourceLookup request);

    /**
     * 订单改造 V4：美业柜台结帐建的门店订单经通用收款（刷卡、扫码、付款链接、现金）收齐 —— 在付清的同一事务里记一笔
     * {@code STORE_ORDER} 收款（声明行 STOCK_PENDING）、合并支付单 WAIT_PAY → PAID、门店订单 WAIT_PAY → FULFILLING。
     * 调用方已锁门店订单、在事务内；不在事务内抛 {@link IllegalStateException}。
     */
    void admitStoreOrderPaid(ai.neargo.shop.trade.entity.OrdSubOrder storeOrder);

    /**
     * 订单改造 V4：门店订单已付（{@code STORE_ORDER_PAID}）事件到达后立刻推进这张单的库存确认 → ADMITTED，
     * 美业工单的帐单随即显示已收；没推进成的由 {@code ManualServiceAdmissionRecoveryJob} 兜底。须在事务外调用。
     */
    boolean progressStoreOrder(String storeOrderNo);

    /**
     * 订单领域 E4：门店订单已退完 → 反转那笔美业收款：归还库存、停掉还没做的服务、收款转 CANCELLED。
     * 没退完、没有这笔收款、已反转过都是空操作。提交后由 {@code STORE_ORDER_REFUNDED} 触发，读来源与补偿任务兜底。须在事务外调用。
     */
    boolean reverseRefundedStoreOrder(String storeOrderNo);
}
