package ai.neargo.shop.trade.service.impl;

import ai.neargo.shop.numbering.BizNumber;
import ai.neargo.shop.numbering.SequenceNumbers;
import ai.neargo.shop.spi.product.StockDispositionPort;
import ai.neargo.shop.spi.product.StockPort;
import ai.neargo.shop.common.PayChannels;
import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.Fulfillments;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.event.AfterCommit;
import ai.neargo.shop.event.EventPublisher;
import ai.neargo.shop.spi.invoice.InvoicePort;
import ai.neargo.shop.spi.member.PosSaleMemberPort;
import ai.neargo.shop.spi.pay.PaidCollectionPort;
import ai.neargo.shop.spi.pay.PaidCollectionPort.PaidCollection;
import ai.neargo.shop.spi.pay.PaymentMethods;
import ai.neargo.shop.spi.trade.OrderEvents;
import ai.neargo.shop.spi.trade.OrderLogAction;
import ai.neargo.shop.spi.trade.StatusNote;
import ai.neargo.shop.trade.delivery.OrderLineDelivery;
import ai.neargo.shop.trade.entity.OrdItem;
import ai.neargo.shop.trade.entity.OrdOrder;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.mapper.OfflinePaymentMapper;
import ai.neargo.shop.trade.mapper.PosActivitySaleMapper;
import ai.neargo.shop.trade.mapper.TradeMappers.OrderMapper;
import ai.neargo.shop.trade.mapper.TradeMappers.SubOrderMapper;
import ai.neargo.shop.trade.payment.OfflineReceipt;
import ai.neargo.shop.trade.payment.StoreCollection;
import ai.neargo.shop.trade.policy.PriceQuoteAllocationCodes;
import ai.neargo.shop.trade.service.StoreOrderService;
import ai.neargo.shop.trade.service.StoreOrderSettlementService;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Currency;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import ai.neargo.shop.trade.order.aftersale.AfterSaleRefundSettlement;
import ai.neargo.shop.trade.order.StoreOrderIndustryPolicy;
import ai.neargo.shop.trade.order.projection.StoreOrderProjection;
import ai.neargo.shop.trade.order.machine.order.OrderContext;
import ai.neargo.shop.trade.order.machine.order.OrderEvent;
import ai.neargo.shop.trade.order.statemachine.Actor;
import ai.neargo.shop.trade.order.transition.TradeStatusWriter;
import org.springframework.dao.DuplicateKeyException;
import ai.neargo.shop.trade.service.StoreOrderSplitService;
import ai.neargo.shop.trade.payment.OnlinePaymentService;
import ai.neargo.shop.trade.order.machine.payment.PaymentContext;
import ai.neargo.shop.trade.order.machine.payment.PaymentEvent;
import ai.neargo.shop.trade.payment.OrderPaymentCodes.AbnormalReason;
import ai.neargo.shop.trade.payment.OrderPaymentCodes.RefundKind;
import ai.neargo.shop.trade.payment.OrderPaymentCodes.Source;
import ai.neargo.shop.trade.payment.OrderPaymentTimes;

/**
 * {@link StoreOrderSettlementService} 的实现。
 *
 * <p><b>并发</b>：每条路径先锁子单行（{@code FOR UPDATE}）再加总，读已提交隔离 —— 现金与收款码同时到时，
 * 后拿到锁的一方一定看得见先提交的那笔；已不是 WAIT_PAY 的单不再转第二次，事件也就只发一次。
 *
 * <p><b>付清后落 COMPLETED</b>（不是 WAIT_FULFILL）：柜台零售当面交货，没有备货 / 发货这一步；
 * 发票来源与准备度把 WAIT_FULFILL / FULFILLING / COMPLETED 都当已付。不调结算单生成（{@code generateForOrder}）：
 * 现金与门店收款码的钱不经平台分账，资金巡检 I1 也只扫 LEGACY_FUNDED。
 *
 * <p><b>事件</b>：{@code ORDER_PAID}（userNo 为空 —— 散客）与每张子单的 {@code SUB_ORDER_PAID}，载荷与
 * {@code OrderServiceImpl#markPaidSource} 同形，自动开票（{@code InvoiceAutoIssueConsumer}）、通知、报表照常消费。
 */
@Service
public class StoreOrderSettlementServiceImpl implements StoreOrderSettlementService {

    /** 订单改造 K2：付清（P1）、退完（O10）经状态机，不再直接写状态 */
    private TradeStatusWriter statusWriter;

    @org.springframework.beans.factory.annotation.Autowired
    public void setStatusWriter(TradeStatusWriter statusWriter) {
        this.statusWriter = statusWriter;
    }

    /** 订单改造 D2：付清后刷新门店订单的投影列（测试里手工构造时可以没有） */
    private StoreOrderProjection projection;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setProjection(StoreOrderProjection projection) {
        this.projection = projection;
    }

    /** 付清时登记每一份待交付 */
    private OrderLineDelivery deliveries;

    @Autowired
    public void setDeliveries(OrderLineDelivery deliveries) {
        this.deliveries = deliveries;
    }

    /** 售后交给统一退款单退的，钱到账后由它给售后收尾（测试里手工构造时可以没有） */
    private AfterSaleRefundSettlement afterSales;

    @Autowired(required = false)
    public void setAfterSales(AfterSaleRefundSettlement afterSales) {
        this.afterSales = afterSales;
    }

    /** 餐饮点餐 M9 步骤 6：收款挂单后记到分帐份额（分帐服务反过来读本服务的已收合计，所以按需取） */
    private ObjectProvider<StoreOrderSplitService> splits;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setSplits(ObjectProvider<StoreOrderSplitService> splits) {
        this.splits = splits;
    }

    /** 在线支付单（步骤 7c 当面收齐后关掉）；测试里手工构造时可以没有 */
    private OnlinePaymentService onlinePayments;

    @Autowired(required = false)
    public void setOnlinePayments(OnlinePaymentService onlinePayments) {
        this.onlinePayments = onlinePayments;
    }

    /** 收部分款时核对线上付款已关；测试里手工构造时可以没有 */
    private OnlineCheckoutGate onlineCheckout;

    @Autowired(required = false)
    public void setOnlineCheckout(OnlineCheckoutGate onlineCheckout) {
        this.onlineCheckout = onlineCheckout;
    }

    private static final Logger log = LoggerFactory.getLogger(StoreOrderSettlementServiceImpl.class);
    static final String CHANNEL_MIXED = "MIXED";
    static final String CHANNEL_COLLECT = "COLLECT";

    @Autowired private PosSaleMemberPort posMembers;
    @Autowired private PosActivitySaleMapper posFacts;
    /** 付清即实扣建单时锁的库存（lockNo = 子单号）；现金、收款码、付款链接都经 {@link #settle} */
    @Autowired private StockPort stock;
    /**
     * 终端收款（订单改造 C5：记现金前看有没有终端收款在进行中）。终端收款也依赖本服务，取用时才解析；单测里没有时为空
     */
    @Autowired(required = false)
    private ObjectProvider<ai.neargo.shop.trade.service.StoreTerminalPaymentService> terminalPayments;
    /** 付清时冻结柜台收银小票（打印 G1）；没装打印时为空 */
    @Autowired(required = false)
    private ai.neargo.shop.trade.order.printing.service.OrderPrintFactService orderPrintFacts;
    private final OrderMapper orders;
    private final SubOrderMapper subOrders;
    private final OfflinePaymentMapper offlinePayments;
    private final EventPublisher events;
    /** 内嵌形态由支付域装配；独立形态没有（收款事实走已验签推送） */
    private final ObjectProvider<PaidCollectionPort> paidCollections;
    private final ObjectProvider<InvoicePort> invoices;
    private final TransactionTemplate writes;

    private SequenceNumbers numbers;

    @Autowired
    public void setSequenceNumbers(SequenceNumbers numbers) {
        this.numbers = numbers;
    }

    public StoreOrderSettlementServiceImpl(OrderMapper orders, SubOrderMapper subOrders, OfflinePaymentMapper offlinePayments,
            EventPublisher events, ObjectProvider<PaidCollectionPort> paidCollections,
            ObjectProvider<InvoicePort> invoices, @Qualifier(ModuleDataSources.TRADE_TX_MANAGER) PlatformTransactionManager manager) {
        this.orders = orders;
        this.subOrders = subOrders;
        this.offlinePayments = offlinePayments;
        this.events = events;
        this.paidCollections = paidCollections;
        this.invoices = invoices;
        this.writes = new TransactionTemplate(manager);
        this.writes.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    // ------------------------------------------------------------------ 现金记录

    @Override
    public void afterOfflineRecorded(OfflineReceipt record, String shareNo, java.time.Instant receivedAt) {
        var sub = lockStoreSale(record.getEntityNo(), record.getStoreNo(), record.getOrderNo());
        var split = splits == null ? null : splits.getIfAvailable();
        if (shareNo != null && (sub == null || split == null)) throw BizException.of(ErrorCode.BAD_REQUEST);
        if (sub == null) {
            refuseEarlierManual(record);
            return;
        }
        if (!OrdSubOrder.WAIT_PAY.equals(sub.getStatus())) throw BizException.of(ErrorCode.STORE_ORDER_STATE_INVALID);
        if (!sub.getCurrency().equals(record.getCurrency()))
            throw BizException.of(ErrorCode.STORE_ORDER_CURRENCY_MISMATCH);
        requireNoTerminalCharge(sub);
        requireWithinDue(sub, record.getAmountMinor());
        if (onlineCheckout != null) onlineCheckout.requireClosed(sub, paidMinor(sub.getEntityNo(), sub.getStoreNo(),
                sub.getStoreOrderNo(), sub.getCurrency()));
        if (split != null)
            split.applyPayment(sub.getStoreOrderNo(), record.getRecordNo(), record.getAmountMinor(), shareNo, null);
        settle(sub, offline(sub) ? receivedAt.toEpochMilli() : System.currentTimeMillis());
    }

    /** 更早的旧柜台单不能收款：拒绝时现金记录随事务回滚，不留下记了钱却转不成已付的单 */
    private void refuseEarlierManual(OfflineReceipt record) {
        if (record.getOrderNo() == null) return;
        Long earlier = unscoped(() -> subOrders.selectCount(new QueryWrapper<OrdSubOrder>().eq("tenant_no", "MAIN")
                .eq("entity_no", record.getEntityNo()).eq("store_no", record.getStoreNo())
                .eq("store_order_no", record.getOrderNo())
                .eq("admission_kind", ai.neargo.shop.trade.order.StoreOrderValues.Admission.MANUAL_OFFLINE)));
        if (earlier > 0) throw BizException.of(ErrorCode.STORE_ORDER_STATE_INVALID);
    }

    /**
     * 店员记的收款不能让已收超过应收。订单行已锁、这一笔已写进流水：两台机器同时收，后拿到锁的一定看得见先提交的那笔。
     * 找零不受影响：收银端报的是实际收下的金额，不是顾客给的。顾客自己付的已经到帐、拒不了，多收另记异常（{@link #attachCollection}）。
     */
    private void requireWithinDue(OrdSubOrder sub, long amountMinor) {
        long over = paidMinor(sub.getEntityNo(), sub.getStoreNo(), sub.getStoreOrderNo(), sub.getCurrency())
                - sub.getPayAmount();
        if (over > 0) {
            throw BizException.of(ErrorCode.STORE_ORDER_PAYMENT_OVER_DUE, money(amountMinor - over, sub.getCurrency()));
        }
    }

    /** 给店员看的金额，如 {@code TWD 400}、{@code CNY 12.5} */
    private static String money(long minor, String currency) {
        var amount = BigDecimal.valueOf(minor, Currency.getInstance(currency).getDefaultFractionDigits());
        return currency + " " + amount.stripTrailingZeros().toPlainString();
    }

    /**
     * 订单改造 C5：终端收款进行中不收现金 —— 终端按记现金之前的应付收款，再收现金就多收。在订单已锁的事务里判断（与终端建单互斥），
     * 拒绝时整笔现金记录随事务回滚。
     */
    private void requireNoTerminalCharge(OrdSubOrder sub) {
        var terminal = terminalPayments == null ? null : terminalPayments.getIfAvailable();
        if (terminal != null && terminal.hasActive(sub.getStoreOrderNo())) {
            throw BizException.of(ErrorCode.STORE_ORDER_TERMINAL_PAYMENT_IN_PROGRESS);
        }
    }

    @Override
    public void requireMutable(String entityNo, String storeNo, String orderNo) {
        var sub = lockStoreSale(entityNo, storeNo, orderNo);
        if (sub != null && OrdSubOrder.PAID.contains(sub.getStatus()))
            throw BizException.of(ErrorCode.STORE_ORDER_PAYMENT_LOCKED);
    }

    @Override
    public void afterOfflineChanged(OfflineReceipt changed) {
        var sub = lockStoreSale(changed.getEntityNo(), changed.getStoreNo(), changed.getOrderNo());
        if (sub == null) return;
        if (OrdSubOrder.WAIT_PAY.equals(sub.getStatus())) {
            requireWithinDue(sub, changed.getAmountMinor());
            var split = splits == null ? null : splits.getIfAvailable();
            if (split != null) split.ledgerChanged(sub.getStoreOrderNo());
        }
        settle(sub);
    }

    @Override
    public void refundCash(OfflineReceipt record, String actorNo) {
        var sub = lockStoreSale(record.getEntityNo(), record.getStoreNo(), record.getOrderNo());
        if (sub == null || !OrdSubOrder.COMPLETED.equals(sub.getStatus()) || sub.getRefundedMinor() != 0) {
            throw BizException.of(ErrorCode.STORE_ORDER_STATE_INVALID);
        }
        long amount = record.getAmountMinor();
        if (!record.getCurrency().equals(sub.getCurrency()) || amount != sub.getPayAmount()
                || paidMinor(record.getEntityNo(), record.getStoreNo(), sub.getStoreOrderNo(), record.getCurrency()) != amount
                || !unscoped(() -> collectionsOf(sub.getStoreOrderNo())).isEmpty()) {
            throw BizException.of(ErrorCode.STORE_ORDER_STATE_INVALID);
        }
        var invoice = invoices.getIfAvailable();
        var scope = new InvoicePort.Scope("MAIN", record.getEntityNo(), record.getStoreNo(), actorNo);
        if (invoice == null || invoice.activeOf(scope, "SUB_ORDER", sub.getStoreOrderNo()).isPresent()
                || invoice.activeOf(scope, "OFFLINE_RECORD", record.getRecordNo()).isPresent()) {
            throw BizException.of(ErrorCode.INVOICE_DATA_LOCKED);
        }
        int changed = unscoped(() -> subOrders.update(null, new UpdateWrapper<OrdSubOrder>().eq("id", sub.getId())
                .eq("status", OrdSubOrder.COMPLETED).eq("refunded_minor", 0L)
                .set("refunded_minor", amount).set("refund_progress", "FULL")
                .setSql("version=version+1")));
        if (changed != 1) throw BizException.of(ErrorCode.CONFLICT);
        sub.setRefundedMinor(amount);
        // O10 全部退完（订单状态机 D6：原来直接写 REFUNDED）
        var fired = unscoped(() -> statusWriter.order(sub, OrderEvent.FULLY_REFUNDED, Actor.SYSTEM, actorNo,
                OrderLogAction.STORE_CASH_REFUNDED.note(), OrderContext.authorizedOnly().withFullyRefunded(true)));
        if (!fired.changed()) throw BizException.of(ErrorCode.CONFLICT);
        restoreStock(sub);
        if (projection != null) projection.storeOrder(sub.getStoreOrderNo());
        events.publish(new OrderEvents.StoreOrderRefunded(sub.getStoreOrderNo(), sub.getPayGroupNo(), sub.getCaller(),
                sub.getEntityNo(), sub.getStoreNo(), record.getRecordNo(), amount, amount, true,
                sub.getUserNo(), sub.getCurrency(), sub.getPayAmount(), sub.getPaidAt(), null, linesLeft(sub),
                memberWithoutAccount(sub)));
    }

    /** 他在订单上没有顾客号，付清、退款事件要带会员号，会员那边才计得到他名下 */
    private String memberWithoutAccount(OrdSubOrder sub) {
        return sub.getUserNo() != null ? null
                : unscoped(() -> posFacts.memberWithoutAccount(sub.getTenantNo(), sub.getStoreOrderNo()));
    }

    // ------------------------------------------------------------------ 收款码 / 付款链接

    @Override
    public boolean attachCollection(PaidCollection c) {
        if (c.bizNo() == null || c.storeNo() == null) return false;
        var target = unscoped(() -> subOrders.selectOne(new QueryWrapper<OrdSubOrder>().eq("tenant_no", "MAIN")
                .eq("store_order_no", c.bizNo()).eq("store_no", c.storeNo())
                .apply(StoreOrderGate.ATTACHABLE)));
        if (target == null) return false;
        Boolean attached = unscoped(() -> writes.execute(tx -> {
            var sub = lockStoreSale(target.getEntityNo(), target.getStoreNo(), target.getStoreOrderNo());
            if (!sub.getCurrency().equals(c.currency())) {
                log.warn("[store-order] 收款 {} 币别 {} 与订单 {} 的 {} 不同，不挂单", c.payOrderNo(), c.currency(),
                        sub.getStoreOrderNo(), sub.getCurrency());
                return false;
            }
            long existing = offlinePayments.countCollection(c.payOrderNo());
            if (existing > 0) return false;
            var row = new StoreCollection();
            row.setPayOrderNo(c.payOrderNo());
            row.setOrderNo(sub.getPayGroupNo());
            row.setSubOrderNo(sub.getStoreOrderNo());
            row.setEntityNo(sub.getEntityNo());
            row.setStoreNo(sub.getStoreNo());
            row.setCurrency(c.currency());
            row.setPaidMinor(c.paidMinor());
            row.setPayChannel(c.payChannel());
            row.setMethod(PaymentMethods.known(c.paymentMethod()) ? c.paymentMethod() : null);
            row.setPayEntry(c.payEntry());
            String recordNo = numbers.next(BizNumber.OFFLINE_RECORD);
            try {
                offlinePayments.insertCollection(row, recordNo, OrderPaymentTimes.utc(c.paidAt(), java.time.Clock.systemUTC()));
            } catch (DuplicateKeyException concurrent) {
                // 同一笔收款两路同时到（回调与对帐）：唯一键 uk_ord_payment_pay_order_no 兜底，后到的不重复入帐
                return false;
            }
            if (OrdSubOrder.WAIT_PAY.equals(sub.getStatus())) {
                var split = splits == null ? null : splits.getIfAvailable();
                if (split != null) split.applyPayment(sub.getStoreOrderNo(), recordNo, c.paidMinor(), null, c);
                settle(sub);
                // 付清之后还超出应付：这一笔记为多收（订单改造 K2；退还走 K6 / 人工）
                if (paidMinor(sub.getEntityNo(), sub.getStoreNo(), sub.getStoreOrderNo(), sub.getCurrency())
                        > sub.getPayAmount()) {
                    offlinePayments.markCollectionException(c.payOrderNo(), AbnormalReason.AMOUNT_MISMATCH);
                }
            } else {
                // 已付清 / 已取消后才到的钱照记，并标成异常：取消后到的 LATE（K6 自动原路退），付清后又到的 DUPLICATE
                String reason = OrdSubOrder.CANCELLED.equals(sub.getStatus()) ? AbnormalReason.LATE
                        : AbnormalReason.DUPLICATE;
                offlinePayments.markCollectionException(c.payOrderNo(), reason);
                log.warn("[store-order] 收款 {} 到达时订单 {} 已是 {}，只记不转状态，记为异常 {}", c.payOrderNo(),
                        sub.getStoreOrderNo(), sub.getStatus(), reason);
            }
            if (projection != null) projection.storeOrder(sub.getStoreOrderNo());
            return true;
        }));
        return Boolean.TRUE.equals(attached);
    }

    @Override
    public void recordTerminalRefund(TerminalRefund r) {
        var sub = insertRefundRow(r, r.kind());
        applyRefund(sub, r.payOrderNo(), r.refundNo(), r.refundMinor(), r.kind(),
                OrderLogAction.STORE_TERMINAL_REFUNDED.note(r.kind()),
                RefundKind.VOID.equals(r.kind()) ? "终端撤销" : "终端退款");
    }

    @Override
    public boolean recordOrderRefund(OrderRefund r) {
        return Boolean.TRUE.equals(writes.execute(tx -> {
            var sub = unscoped(() -> subOrders.selectOne(new QueryWrapper<OrdSubOrder>().eq("tenant_no", "MAIN")
                    .eq("store_order_no", r.subOrderNo()).apply(StoreOrderGate.REFUND_RECORDABLE)
                    .last("LIMIT 1 FOR UPDATE")));
            if (sub == null || sub.getEntityNo() == null) throw BizException.of(ErrorCode.NOT_FOUND);
            if (unscoped(() -> offlinePayments.countRefundKey(sub.getEntityNo(), r.source(), r.requestKey())) > 0) {
                closePlans(sub, !OrdSubOrder.REFUNDED.equals(sub.getStatus()));
                return false;
            }
            long refunded = refundedOf(sub)[0];
            long paid = fundedMinor(sub);
            if (r.refundMinor() <= 0 || refunded + r.refundMinor() > paid) {
                throw BizException.of(ErrorCode.PAY_REFUND_EXCEEDS, Math.max(0, paid - refunded));
            }
            String operator = r.operator() == null || r.operator().length() > 32 ? null : r.operator();
            unscoped(() -> offlinePayments.insertOrderRefund(sub.getEntityNo(), sub.getStoreNo(),
                    numbers.next(BizNumber.OFFLINE_RECORD), -r.refundMinor(), sub.getCurrency(), r.method(),
                    // 支付单号不落在退款行上（uk_ord_payment_pay_order_no 只给收款行），靠 corrects_record_no 指回原收款
                    sub.getStoreOrderNo(), r.source(), null, r.payChannel(), r.requestKey(),
                    r.correctsRecordNo(), r.kind(), r.refundedAt(), operator));
            applyRefund(sub, r.payOrderNo(), r.requestKey(), r.refundMinor(), r.kind(),
                    OrderLogAction.STORE_PAYMENT_REFUNDED.note(r.source(), r.kind()),
                    RefundKind.CASH.equals(r.kind()) ? "现金退款"
                            : RefundKind.EXTERNAL.equals(r.kind()) ? "线下退款" : "原路退款");
            return true;
        }));
    }

    @Override
    public void closeRefund(String storeOrderNo) {
        writes.executeWithoutResult(tx -> {
            var sub = unscoped(() -> subOrders.selectOne(new QueryWrapper<OrdSubOrder>().eq("tenant_no", "MAIN")
                    .eq("store_order_no", storeOrderNo).apply(StoreOrderGate.REFUND_RECORDABLE)
                    .last("LIMIT 1 FOR UPDATE")));
            if (sub == null) return;
            closePlans(sub, !OrdSubOrder.REFUNDED.equals(sub.getStatus()));
            if (projection != null) projection.storeOrder(storeOrderNo);
        });
    }

    /**
     * 收掉流水已记的计划；按行退的一并把份数记上，记上的那几件归还库存（TDD-柜台按商品退）。同一事务，不会出现钱退成了、份数没记。
     *
     * @param restoreLines 这张单还没整单归还过库存。已退款之后才记上的份数不再还：整单归还时已经全还了
     */
    private void closePlans(OrdSubOrder sub, boolean restoreLines) {
        unscoped(() -> refundPlans.closeRecorded(sub.getStoreOrderNo(), System.currentTimeMillis()));
        if (afterSales != null) afterSales.settle(sub);
        if (!StoreOrderGate.lineRefundable(sub)) {
            // 餐饮按菜退：份数定计划时就记了，这里只看是不是没有要上的了
            if (StoreOrderGate.industryPrepay(sub)) unscoped(() -> serviceRefunds.completeIfNothingLeft(sub));
            return;
        }
        var applied = unscoped(() -> serviceRefunds.settle(sub));
        if (restoreLines) applied.forEach(a -> restoreLines(sub, a));
    }

    @Override
    public boolean recordCollectionRefund(String payOrderNo, String refundNo, long refundMinor,
                                          java.time.LocalDateTime refundedAt, String operator) {
        var row = unscoped(() -> offlinePayments.collectionRow(payOrderNo));
        if (row == null) return false;
        if (isReturn(row, payOrderNo, refundNo, refundMinor)) {
            recordReturn(row, payOrderNo, refundNo, refundMinor, refundedAt, operator);
            return true;
        }
        recordOrderRefund(new OrderRefund((String) col(row, "store_order_no"), Source.STORE_COLLECT,
                (String) col(row, "method"), payOrderNo, (String) col(row, "pay_channel"), refundNo,
                (String) col(row, "record_no"), refundMinor, RefundKind.REFUND, refundedAt, operator));
        return true;
    }

    @Override
    public String orderOfPayment(String payOrderNo) {
        var row = unscoped(() -> offlinePayments.collectionRow(payOrderNo));
        return row == null ? null : (String) col(row, "store_order_no");
    }

    @Override
    public boolean recordCollectionReturn(String payOrderNo, String refundNo, long refundMinor,
                                          java.time.LocalDateTime refundedAt, String operator) {
        var row = unscoped(() -> offlinePayments.collectionRow(payOrderNo));
        if (row == null) return false;
        recordReturn(row, payOrderNo, refundNo, refundMinor, refundedAt, operator);
        return true;
    }

    /**
     * near-pay 只告诉我们退了多少，是退订单还是退回异常款要自己分：晚到、重复的整笔都不属于订单，一定是退回；
     * 多收的那笔有一部分属于订单，正好等于超出额、且没有订单退款正在退它，才是退回。
     */
    private boolean isReturn(java.util.Map<String, Object> row, String payOrderNo, String refundNo, long refundMinor) {
        String recordNo = (String) col(row, "record_no");
        // 退回判过失败、后来又成功的那一笔（near-pay 改判）：一定是退回，即使已由新的退款号退回过
        if (unscoped(() -> offlinePayments.countFailedReturn(recordNo, refundNo)) > 0) return true;
        // 订单退款判过失败、后来又成功的同理一定是订单退款，即使金额正好等于多收的部分
        if (unscoped(() -> refundPlans.countRefund(recordNo, refundNo)) > 0) return false;
        String reason = (String) col(row, "exception_reason");
        if (AbnormalReason.LATE.equals(reason) || AbnormalReason.DUPLICATE.equals(reason)) return true;
        if (!AbnormalReason.AMOUNT_MISMATCH.equals(reason)) return false;
        return Objects.equals(unscoped(() -> offlinePayments.pendingReturn(recordNo)), refundMinor)
                && unscoped(() -> refundPlans.inFlight(recordNo)) == 0;
    }

    @Autowired
    private ai.neargo.shop.trade.mapper.StoreOrderRefundMapper refundPlans;
    @Autowired
    private ServiceLineRefunds serviceRefunds;

    /**
     * 订单改造 K6：取消后才到账的、重复的、多收的那笔原路退回了。记一行退回（note RETURN）抵掉，不算订单的退款：不改已退、不转状态、不发退款事件。
     */
    private void recordReturn(java.util.Map<String, Object> row, String payOrderNo, String refundNo, long refundMinor,
                              java.time.LocalDateTime refundedAt, String operator) {
        writes.execute(tx -> {
            var sub = unscoped(() -> subOrders.selectOne(new QueryWrapper<OrdSubOrder>().eq("tenant_no", "MAIN")
                    .eq("store_order_no", col(row, "store_order_no")).last("LIMIT 1 FOR UPDATE")));
            if (sub == null || sub.getEntityNo() == null) throw BizException.of(ErrorCode.NOT_FOUND);
            if (unscoped(() -> offlinePayments.countRefundKey(sub.getEntityNo(), Source.STORE_COLLECT, refundNo)) > 0) {
                return null;
            }
            if (returnedByAnother(row, payOrderNo, refundNo, refundMinor, refundedAt)) return null;
            unscoped(() -> offlinePayments.insertOrderRefund(sub.getEntityNo(), sub.getStoreNo(),
                    numbers.next(BizNumber.OFFLINE_RECORD), -refundMinor, sub.getCurrency(), (String) col(row, "method"),
                    sub.getStoreOrderNo(), Source.STORE_COLLECT, null, (String) col(row, "pay_channel"), refundNo,
                    (String) col(row, "record_no"), RefundKind.RETURN, refundedAt,
                    operator == null || operator.length() > 32 ? null : operator));
            log.info("[store-order] {} 异常收款 {}（{}） 已原路退回 {}：{}", sub.getStoreOrderNo(), payOrderNo,
                    col(row, "exception_reason"), refundNo, refundMinor);
            return null;
        });
    }

    /** 已由另一个退款号退回过：钱又退了一次（判失败的旧号后来成功）。不记第二行、不自动冲正，在原付款行留一条待人工 */
    private boolean returnedByAnother(java.util.Map<String, Object> row, String payOrderNo, String refundNo,
                                      long refundMinor, java.time.LocalDateTime refundedAt) {
        String recordNo = (String) col(row, "record_no");
        if (unscoped(() -> offlinePayments.countReturn(recordNo)) == 0) return false;
        if (unscoped(() -> offlinePayments.recordLateReturn(recordNo, refundNo, refundMinor, String.valueOf(refundedAt))) > 0) {
            log.error("[store-order] 需人工核对：{} 异常收款 {} 已退回过，又收到退款 {} 成功 {}，可能退了两次",
                    col(row, "store_order_no"), payOrderNo, refundNo, refundMinor);
        }
        return true;
    }

    @Override
    public boolean recordOnlineRefund(String payOrderNo, String refundNo, long refundMinor,
                                      java.time.LocalDateTime refundedAt, String operator) {
        var exceptional = unscoped(() -> offlinePayments.lateOnlineRow(payOrderNo));
        if (exceptional != null && isReturn(exceptional, payOrderNo, refundNo, refundMinor)
                && recordLateOnlineReturn(payOrderNo, refundNo, refundMinor, refundedAt, operator)) return true;
        var leg = unscoped(() -> refundPlans.onlineLeg(payOrderNo, refundNo));
        if (leg == null) return false;
        recordOrderRefund(new OrderRefund(leg.storeOrderNo(), Source.ONLINE, leg.method(), payOrderNo, leg.payChannel(),
                refundNo, leg.sourceNo(), refundMinor, RefundKind.REFUND, refundedAt, operator));
        return true;
    }

    @Override
    public boolean recordLateOnline(String payGroupNo, String payOrderNo, String bizType, long paidMinor,
                                    String currency, String payChannel) {
        var byGroup = unscoped(() -> subOrders.selectOne(new QueryWrapper<OrdSubOrder>().eq("tenant_no", "MAIN")
                .eq("pay_group_no", payGroupNo).orderByAsc("store_order_no").last("LIMIT 1")));
        // 单店线上单没有合并支付单：调用方单号就是门店订单号
        var first = byGroup != null ? byGroup : unscoped(() -> subOrders.selectOne(new QueryWrapper<OrdSubOrder>()
                .eq("tenant_no", "MAIN").eq("store_order_no", payGroupNo).last("LIMIT 1")));
        if (first == null || first.getEntityNo() == null) return false;
        try {
            int n = unscoped(() -> offlinePayments.insertLateOnline(first.getEntityNo(), first.getStoreNo(),
                    numbers.next(BizNumber.OFFLINE_RECORD), paidMinor, currency, payGroupNo, first.getStoreOrderNo(),
                    payOrderNo, payChannel, bizType, OrderPaymentTimes.utc(java.time.Instant.now())));
            log.warn("[store-order] 线上单 {} 已关，付款 {}（{}）晚到，记异常 LATE 待自动退回", payGroupNo, payOrderNo,
                    paidMinor);
            return n > 0;
        } catch (DuplicateKeyException again) {
            return false;
        }
    }

    @Override
    public boolean recordLateOnlineReturn(String payOrderNo, String refundNo, long refundMinor,
                                          java.time.LocalDateTime refundedAt, String operator) {
        var row = unscoped(() -> offlinePayments.lateOnlineRow(payOrderNo));
        if (row == null) return false;
        return Boolean.TRUE.equals(writes.execute(tx -> {
            var sub = unscoped(() -> subOrders.selectOne(new QueryWrapper<OrdSubOrder>().eq("tenant_no", "MAIN")
                    .eq("store_order_no", col(row, "store_order_no")).last("LIMIT 1 FOR UPDATE")));
            if (sub == null || sub.getEntityNo() == null) return false;
            if (unscoped(() -> offlinePayments.countRefundKey(sub.getEntityNo(), Source.ONLINE, refundNo)) > 0) {
                return true;
            }
            if (returnedByAnother(row, payOrderNo, refundNo, refundMinor, refundedAt)) return true;
            unscoped(() -> offlinePayments.insertOrderRefund(sub.getEntityNo(), sub.getStoreNo(),
                    numbers.next(BizNumber.OFFLINE_RECORD), -refundMinor, sub.getCurrency(), (String) col(row, "method"),
                    sub.getStoreOrderNo(), Source.ONLINE, null, (String) col(row, "pay_channel"), refundNo,
                    (String) col(row, "record_no"), RefundKind.RETURN, refundedAt,
                    operator == null || operator.length() > 32 ? null : operator));
            log.info("[store-order] 线上异常付款 {}（{}）已原路退回 {}：{}", payOrderNo, col(row, "exception_reason"), refundNo,
                    refundMinor);
            return true;
        }));
    }

    /** 这张订单收到的全部钱：当面收的加线上付的（餐饮先付单两种都可能有），以及线上单确认收款时收的现金里属于它的那份 */
    private long fundedMinor(OrdSubOrder sub) {
        long groupCash = unscoped(() -> offlinePayments.groupCashSource(sub.getStoreOrderNo())).stream()
                .mapToLong(row -> ((Number) col(row, "amount_minor")).longValue()).sum();
        return paidMinor(sub.getEntityNo(), sub.getStoreNo(), sub.getStoreOrderNo(), sub.getCurrency()) + groupCash
                + unscoped(() -> offlinePayments.onlinePaid(sub.getStoreOrderNo()));
    }

    /** {已退（不含退回异常收款，含走售后原路退的线上款）, 退回异常收款} */
    private long[] refundedOf(OrdSubOrder sub) {
        long online = unscoped(() -> offlinePayments.onlinePaid(sub.getStoreOrderNo())), returned = 0;
        long refunded = online == 0 ? 0
                : Math.min(online, unscoped(() -> refundPlans.afterSaleRefunds(sub.getStoreOrderNo(), true)));
        for (var x : unscoped(() -> offlinePayments.orderRefunds(sub.getEntityNo(), sub.getStoreOrderNo()))) {
            long amount = ((Number) col(x, "amount_minor")).longValue();
            if (RefundKind.RETURN.equals(col(x, "kind"))) returned += amount;
            else refunded += amount;
        }
        return new long[] {refunded, returned};
    }

    /**
     * 退款行已记之后：按这张门店订单下全部退款行重算已退（现金 + 收款单 + 多笔刷卡），改投影；退完经 O10 转已退款、归还库存；发事件。
     * 同一事务、门店订单已锁，乱序事件不影响。
     */
    private void applyRefund(OrdSubOrder sub, String payOrderNo, String refundNo, long refundMinor, String kind,
                             StatusNote note, String label) {
        boolean wasRefunded = OrdSubOrder.REFUNDED.equals(sub.getStatus()), becameRefunded = false;
        // 售后替它退的：库存还不还由售后定过，到账事件也由售后发一条，这里不再各做一遍
        boolean byAfterSale = afterSales != null && afterSales.owns(sub, refundNo);
        long[] sums = refundedOf(sub);
        // 还没退回的异常款也不算这张订单的钱，否则正常那笔退完了订单仍显示部分退款
        long refunded = sums[0], returned = Math.max(sums[1], unscoped(() -> offlinePayments.abnormalDue(sub.getStoreOrderNo())));
        long paid = fundedMinor(sub) - returned;
        boolean full = paid > 0 && (refunded >= paid || StoreOrderGate.industryPrepay(sub)
                && !StoreOrderGate.lineRefundable(sub)
                && unscoped(() -> serviceRefunds.onlyCentsLeft(sub, paid - refunded)));
        var projection = new UpdateWrapper<OrdSubOrder>().eq("id", sub.getId())
                .in("status", OrdSubOrder.WAIT_FULFILL, OrdSubOrder.FULFILLING, OrdSubOrder.COMPLETED)
                .le("refunded_minor", refunded)
                .set("refunded_minor", refunded)
                .set("refund_progress", full ? "FULL" : "PARTIAL")
                .setSql("version=version+1");
        // 已付后的各状态都可退完；退完经 O10 转 REFUNDED（订单状态机 D6：原来直接写）。主单状态不动
        if (unscoped(() -> subOrders.update(null, projection)) != 1) {
            // 流水已记（退款事实不丢）；投影更新不到只告警，不抛：抛了这一事务回滚、回 503，near-pay 会无限重推
            log.warn("[store-order] {} 退款 {} 子单投影未更新（状态 {} / 已退 {} → {}）", sub.getStoreOrderNo(),
                    refundNo, sub.getStatus(), sub.getRefundedMinor(), refunded);
        } else if (full) {
            try {
                var fired = unscoped(() -> statusWriter.order(sub, OrderEvent.FULLY_REFUNDED, Actor.SYSTEM, null,
                        note, OrderContext.authorizedOnly().withFullyRefunded(true)));
                becameRefunded = fired.changed();
            } catch (BizException illegal) {
                // 同上：不抛，免得 near-pay 无限重推；状态留给人工 / 兜底核对
                log.warn("[store-order] {} 退款 {} 已退完但状态 {} 转不到 REFUNDED：{}", sub.getStoreOrderNo(),
                        refundNo, sub.getStatus(), illegal.getMessage());
            }
        }
        // 先记份数、按行归还，再整单归还：最后一次是按行退完的，那几件已由按行归还还掉，整单归还只还剩下的
        closePlans(sub, !wasRefunded);
        if (becameRefunded && !byAfterSale) restoreStock(sub);
        if (this.projection != null) this.projection.storeOrder(sub.getStoreOrderNo());
        // 旧人工收款单付清时没发 SUB_ORDER_PAID（不开票、不积分），退款也不发对应的这条
        if (!StoreOrderGate.historicalManual(sub)) events.publish(new OrderEvents.SubOrderRefunded(sub.getStoreOrderNo(), sub.getStoreOrderNo(), sub.getEntityNo(),
                sub.getStoreNo(), payOrderNo, refundNo, refundMinor, refunded, full,
                kind));
        if (!byAfterSale) {
            events.publish(new OrderEvents.StoreOrderRefunded(sub.getStoreOrderNo(), sub.getPayGroupNo(),
                    sub.getCaller(), sub.getEntityNo(), sub.getStoreNo(), refundNo, refundMinor, refunded, full,
                    sub.getUserNo(), sub.getCurrency(), sub.getPayAmount(), sub.getPaidAt(),
                    unscoped(() -> refundPlans.executionOf(sub.getStoreOrderNo(), refundNo)),
                    full && !wasRefunded ? linesLeft(sub) : null, memberWithoutAccount(sub)));
        }
        log.info("[store-order] {} {} {}：退 {} / 累计 {}{}", sub.getStoreOrderNo(),
                label, refundNo, refundMinor, refunded,
                full ? "（已退完，子单 REFUNDED；发票作废 / 折让待处理）" : "（发票折让待处理）");
    }

    /** 整单退完时，之前没按行退过的那些份 */
    private List<OrderEvents.RefundedLine> linesLeft(OrdSubOrder sub) {
        // 来源批次不随实体读出（见 OrdItem#sourceBatchNo），要点名读
        return unscoped(() -> itemLines.selectList(Wrappers.<OrdItem>lambdaQuery()
                .select(OrdItem::getId, OrdItem::getSourceBatchNo, OrdItem::getSourceComponentRef, OrdItem::getSkuNo,
                        OrdItem::getQty, OrdItem::getRefundedQty, OrdItem::getPaidShareMinor, OrdItem::getRefundedMinor)
                .eq(OrdItem::getTenantNo, "MAIN").eq(OrdItem::getStoreOrderNo, sub.getStoreOrderNo())
                .orderByAsc(OrdItem::getId))).stream()
                .map(i -> new OrderEvents.RefundedLine(i.getId(), i.getSourceBatchNo(), i.getSourceComponentRef(),
                        i.getSkuNo(), i.getQty() - orZero(i.getRefundedQty()),
                        orZero(i.getPaidShareMinor()) - orZero(i.getRefundedMinor())))
                .filter(line -> line.quantity() > 0).toList();
    }

    private static int orZero(Integer value) {
        return value == null ? 0 : value;
    }

    private static long orZero(Long value) {
        return value == null ? 0 : value;
    }

    /** 谁扣的谁还：建单时没扣核心库存的（库存全归行业的单、离线补传的单），退款不替它们还（TDD-退款后归还补全 §2.4） */
    private boolean restoresStock(OrdSubOrder sub) {
        return itemLines != null && StoreOrderGate.restoresCoreStock(sub) && !offline(sub);
    }

    /** 按行退成的那几件归还库存（TDD-柜台按商品退）：一次退款一个来源号；自订行、只补零头的行不碰库存。失败只告警，同整单归还 */
    private void restoreLines(OrdSubOrder sub, ServiceLineRefunds.Applied applied) {
        if (!restoresStock(sub)) return;
        try {
            var skus = new java.util.HashMap<Long, String>();
            for (var line : stockLines(sub)) skus.put(line.getId(), line.getSkuNo());
            var qty = new java.util.LinkedHashMap<String, Integer>();
            for (var line : applied.lines()) {
                String skuNo = skus.get(line.orderItemId());
                if (skuNo != null && line.qty() > 0) qty.merge(skuNo, line.qty(), Integer::sum);
            }
            restoreSale(sub, "SRF" + applied.executionNo(), qty);
        } catch (RuntimeException e) {
            log.warn("[store-order] {} 退款 {} 按行归还库存失败，待人工：{}", sub.getStoreOrderNo(), applied.executionNo(),
                    e.toString());
        }
    }

    /** 库存归核心的行，与建单时锁的是同一批 */
    private List<OrdItem> stockLines(OrdSubOrder sub) {
        return unscoped(() -> itemLines.selectList(new QueryWrapper<OrdItem>()
                .eq("tenant_no", "MAIN").eq("store_order_no", sub.getStoreOrderNo()))).stream()
                .filter(line -> StoreOrderIndustryPolicy.coreStock(sub.getCaller(), line)).toList();
    }

    private void restoreSale(OrdSubOrder sub, String restoreNo, java.util.Map<String, Integer> qty) {
        if (qty.isEmpty()) return;
        stock.restoreSale(restoreNo, StoreOrderGate.stockRef(sub), qty.entrySet().stream()
                .map(e -> new StockPort.SkuQty(e.getKey(), e.getValue(), sub.getStoreNo())).toList());
    }

    /**
     * 退完归还库存（订单改造 C8）：只在本次转成已退款时调一次，按本单 SKU 行，减掉按行退已经还过的件数；
     * 库存那边失败只告警，不回滚退款
     */
    private void restoreStock(OrdSubOrder sub) {
        var receipt = StoreOrderGate.historicalManual(sub) ? historicalReceipt(sub) : null;
        if (receipt != null) {
            AfterCommit.runOutsideTransaction("旧人工收款单归还库存 " + sub.getStoreOrderNo(), writes.getTransactionManager(),
                    () -> restoreHistoricalManual(sub, receipt));
            return;
        }
        if (!restoresStock(sub)) return;
        try {
            var returned = StoreOrderGate.lineRefundable(sub) ? unscoped(() -> serviceRefunds.appliedQty(sub))
                    : java.util.Map.<Long, Integer>of();
            var qty = new java.util.LinkedHashMap<String, Integer>();
            for (var line : stockLines(sub)) {
                int left = line.getQty() - returned.getOrDefault(line.getId(), 0);
                if (left > 0) qty.merge(line.getSkuNo(), left, Integer::sum);
            }
            restoreSale(sub, "SRF" + sub.getStoreOrderNo(), qty);
        } catch (RuntimeException e) {
            log.warn("[store-order] {} 已退完，归还库存失败，待人工：{}", sub.getStoreOrderNo(), e.toString());
        }
    }

    @Autowired(required = false)
    private ai.neargo.shop.trade.mapper.TradeMappers.OrderItemMapper itemLines;

    /** 旧人工收款单在旧结帐里留下的收款记录；退役之后才收款的没有 */
    private ai.neargo.shop.trade.entity.OrdManualServiceAdmission historicalReceipt(OrdSubOrder sub) {
        return manualReceipts == null ? null : unscoped(() -> manualReceipts.selectOne(
                new QueryWrapper<ai.neargo.shop.trade.entity.OrdManualServiceAdmission>()
                        .eq("tenant_no", "MAIN").eq("sub_order_no", sub.getStoreOrderNo())));
    }

    /** 旧人工收款单（ADR-072）按收款时冻结的原单占用归还，同一退款号重复调用只还一次；库存没确认过的单还不了，只告警 */
    private void restoreHistoricalManual(OrdSubOrder sub, ai.neargo.shop.trade.entity.OrdManualServiceAdmission receipt) {
        if (receipt.getStockManifestJson() == null) return;
        try {
            var original = json.readValue(receipt.getStockManifestJson(), StockDispositionPort.Original.class);
            stock.restore("SRF" + sub.getStoreOrderNo(), receipt.getOrderNo(), original.needs().stream()
                    .map(n -> new StockPort.SkuQty(n.skuNo(), n.quantity(), n.sourceStoreNo())).toList());
        } catch (RuntimeException e) {
            log.warn("[store-order] {} 已退完，按原单归还库存失败，待人工：{}", sub.getStoreOrderNo(), e.toString());
        }
    }

    @Autowired(required = false)
    private ai.neargo.shop.trade.mapper.HistoricalManualReceiptMapper manualReceipts;
    @Autowired(required = false)
    private tools.jackson.databind.ObjectMapper json;

    @Override
    public void recordTerminalReturn(TerminalRefund r) {
        var sub = insertRefundRow(r, RefundKind.RETURN);
        log.info("[store-order] {} 异常收款 {} 整笔退回 {}：{}，抵掉原收款流水", sub.getStoreOrderNo(), r.payOrderNo(),
                r.refundNo(), r.refundMinor());
    }

    private OrdSubOrder insertRefundRow(TerminalRefund r, String note) {
        var sub = unscoped(() -> subOrders.selectOne(new QueryWrapper<OrdSubOrder>().eq("tenant_no", "MAIN")
                .eq("store_order_no", r.subOrderNo()).apply(StoreOrderGate.REFUNDABLE)));
        // entity_no 取子单（非空），uk_ord_payment_entity_no_source_request_key 才对退款单号生效
        if (sub == null || sub.getEntityNo() == null) throw BizException.of(ErrorCode.NOT_FOUND);
        String operator = r.operator() == null || r.operator().length() > 32 ? null : r.operator();
        unscoped(() -> offlinePayments.insertTerminalRefund(sub.getEntityNo(), sub.getStoreNo(),
                numbers.next(BizNumber.OFFLINE_RECORD), -r.refundMinor(), sub.getCurrency(), sub.getStoreOrderNo(), r.payChannel(), r.refundNo(), offlinePayments.collectionRecordNo(r.payOrderNo()),
                note, r.refundedAt(), operator));
        return sub;
    }

    @Override
    public void onPayOrderSucceeded(String payOrderNo) {
        var port = paidCollections.getIfAvailable();
        if (port == null) return;
        port.paidCollection(payOrderNo).ifPresent(this::attachCollection);
    }

    // ------------------------------------------------------------------ 读

    @Override
    public long paidMinor(String entityNo, String storeNo, String subOrderNo, String currency) {
        return unscoped(() -> Math.addExact(sumOffline(entityNo, storeNo, subOrderNo, currency),
                collectionsOf(subOrderNo).stream().filter(r -> currency.equals(r.getCurrency()))
                        .mapToLong(StoreCollection::getPaidMinor).sum()));
    }

    @Override
    public Map<String, Long> paidMinor(Collection<OrdSubOrder> orders) {
        var currencies = orders.stream().collect(Collectors.toMap(OrdSubOrder::getStoreOrderNo, OrdSubOrder::getCurrency));
        return unscoped(() -> offlinePayments.collected(currencies.keySet())).stream()
                .filter(sum -> sum.currency().equals(currencies.get(sum.storeOrderNo())))
                .collect(Collectors.toMap(OfflinePaymentMapper.Collected::storeOrderNo,
                        OfflinePaymentMapper.Collected::paidMinor));
    }

    @Override
    public List<TerminalRefundLine> terminalRefunds(String entityNo, String subOrderNo) {
        var out = new ArrayList<TerminalRefundLine>();
        long through = 0, online = unscoped(() -> offlinePayments.onlinePaid(subOrderNo));
        for (var r : unscoped(() -> offlinePayments.orderRefunds(entityNo, subOrderNo))) {
            long amount = ((Number) col(r, "amount_minor")).longValue();
            String kind = (String) col(r, "kind");
            if (!RefundKind.RETURN.equals(kind)) through += amount;
            if (!Source.STORE_COLLECT.equals(col(r, "source"))) continue;
            Object at = col(r, "refunded_at");
            var utc = at instanceof java.sql.Timestamp t ? t.toLocalDateTime() : (java.time.LocalDateTime) at;
            var instant = utc == null ? null : OrderPaymentTimes.instant(utc);
            // 走售后退的线上付款没有退款行，按退成的时间排进来；口径同 refundedOf
            long afterSale = online == 0 || instant == null ? 0 : Math.min(online,
                    unscoped(() -> refundPlans.afterSaleRefundsBy(subOrderNo, instant.toEpochMilli())));
            // 详情里的时间不带时区，与同一响应的其他时间一样给服务端本地时间
            out.add(new TerminalRefundLine((String) col(r, "refund_no"), amount, kind, instant == null ? null
                    : java.time.LocalDateTime.ofInstant(instant, java.time.ZoneId.systemDefault()),
                    through + afterSale));
        }
        return out;
    }

    /** 列名大小写随库（H2 转小写、MySQL 保留别名） */
    private static Object col(java.util.Map<String, Object> row, String name) {
        Object v = row.get(name);
        return v != null || row.containsKey(name) ? v : row.get(name.toUpperCase(java.util.Locale.ROOT));
    }

    // ------------------------------------------------------------------ 付清

    /** 子单已锁。还在等付款且同币别加总 ≥ 总额 → 转已付并发事件；否则什么都不做。 */
    private void settle(OrdSubOrder sub) {
        settle(sub, System.currentTimeMillis());
    }

    /** 收银机离线时卖的单：当时已给过小票、货已拿走 */
    private static boolean offline(OrdSubOrder sub) {
        return StoreOrderService.SCENE_OFFLINE.equals(sub.getPayScene());
    }

    private void settle(OrdSubOrder sub, long now) {
        if (!OrdSubOrder.WAIT_PAY.equals(sub.getStatus())) return;
        String currency = sub.getCurrency();
        long cash = unscoped(() -> sumOffline(sub.getEntityNo(), sub.getStoreNo(),
                sub.getStoreOrderNo(), currency));
        var collected = unscoped(() -> collectionsOf(sub.getStoreOrderNo())).stream()
                .filter(r -> currency.equals(r.getCurrency())).toList();
        long paid = Math.addExact(cash, collected.stream().mapToLong(StoreCollection::getPaidMinor).sum());
        if (paid < sub.getPayAmount()) return;
        String channel = channel(cash > 0, collected);
        String tenant = sub.getTenantNo();
        String orderNo = sub.getStoreOrderNo();
        String subNo = sub.getStoreOrderNo();
        // 餐饮点餐 M9 步骤 7c：行业先付单当面收齐 —— 合并支付单经 P7 置已付（与线上付款同一结果），门店订单进待履约（厨房照做），
        // 到店服务直接进履约中（同线上付款）；不走零售的活动事实与 P1 结帐即完成
        boolean prepay = StoreOrderGate.industryPrepay(sub);
        if (prepay) {
            payGroupCollected(sub, channel, now);
            unscoped(() -> posFacts.decideOnlineAllocations(tenant, subNo, PriceQuoteAllocationCodes.Status.COMMITTED));
        }
        // 旧人工收款单（ADR-072）没有零售的活动事实；付清进履约中，与其他已付旧单同一状态（它记着由服务执行决定完成，转不成已完成）
        boolean manual = StoreOrderGate.historicalManual(sub);
        var facts = prepay || manual ? null : unscoped(() -> posFacts.canonicalFacts(tenant, subNo, orderNo));
        boolean active = facts != null && facts.memberNo() != null
                && unscoped(() -> posMembers.active(tenant, sub.getEntityNo(), sub.getStoreNo(), facts.memberNo()));
        if (!prepay && sub.getPayGroupNo() != null) {
            // K3 之前建的单还有 1:1 的合并支付单，照旧一起转已付
            int changed = unscoped(() -> orders.update(null, new UpdateWrapper<OrdOrder>().eq("tenant_no", "MAIN")
                    .eq("pay_group_no", sub.getPayGroupNo()).eq("status", OrdOrder.WAIT_PAY)
                    .set("status", OrdOrder.PAID).set("paid_at", now).set("pay_channel", channel)
                    .setSql("version=version+1")));
            if (changed != 1) throw BizException.of(ErrorCode.STORE_ORDER_STATE_INVALID);
        }
        if (facts != null) {
            unscoped(() -> {
                PosSaleQuote.requireLinked(posFacts.recordCanonicalMembership(tenant, subNo, orderNo, active));
                return posFacts.decideAllocations(tenant, subNo, orderNo, "COMMITTED");
            });
        }
        deliveries.sync(sub);
        // P1 付清（订单状态机 D2：原来直接写 WAIT_PAY → COMPLETED、不看行数）。门店销售单结帐即交付 → 已完成；行业单按行业策略表
        if (prepay || manual) {
            boolean service = manual || StoreOrderGate.servicePrepay(sub);
            var fired = unscoped(() -> statusWriter.order(sub, OrderEvent.PAY_CONFIRMED, Actor.SYSTEM, null,
                    (service ? OrderLogAction.COUNTER_PAID_AWAITING_SERVICE
                            : OrderLogAction.COUNTER_PAID_AWAITING_MEAL).note(),
                    OrderContext.authorizedOnly().withServiceClass(service)));
            if (!fired.changed()) throw BizException.of(ErrorCode.STORE_ORDER_STATE_INVALID);
            // 自取要凭码取：线上付清会发码，当面收清的也要发。堂食、外送不看码，不占号段
            if (prepay && Fulfillments.STORE_PICKUP.equals(sub.getFulfillment()) && sub.getVerifyCode() == null) {
                unscoped(() -> subOrders.update(null, new UpdateWrapper<OrdSubOrder>().eq("id", sub.getId())
                        .set("verify_code", OrderServiceImpl.originalOwnerUnusedVerifyCode(subOrders))));
            }
        } else {
            var fired = unscoped(() -> statusWriter.order(sub, OrderEvent.PAID, Actor.SYSTEM, null,
                    OrderLogAction.COUNTER_PAID_IN_FULL.note(),
                    OrderContext.authorizedOnly().withPayment(true,
                            StoreOrderIndustryPolicy.deliveredAtCheckout(sub.getCaller(), sub.getFulfillment()))));
            if (!fired.changed()) throw BizException.of(ErrorCode.STORE_ORDER_STATE_INVALID);
        }
        // 状态门只改状态；完成时间照旧在付清时写（只在转成 COMPLETED 时）
        unscoped(() -> subOrders.update(null, new UpdateWrapper<OrdSubOrder>().eq("id", sub.getId())
                .eq("status", OrdSubOrder.COMPLETED).isNull("completed_at").set("completed_at", now)));
        // 付款时间记在门店订单上（订单改造 K3：单店没有合并支付单可抄）
        unscoped(() -> subOrders.update(null, new UpdateWrapper<OrdSubOrder>().eq("id", sub.getId())
                .isNull("paid_at").set("paid_at", now)));
        // 锁定转实扣。只动 LOCKED 的锁：重入、或本增量前建的没锁过的单，都是空操作（不补扣）
        if (!prepay) stock.confirm(StoreOrderGate.stockRef(sub));
        // 行业先付单下单时按合并支付单号锁库存；不确认的话锁定到期会被回收，已付的又能再卖（与线上付清同一步）
        if (prepay) {
            boolean unified = Integer.valueOf(2).equals(sub.getInventoryLifecycleVersion());
            stock.confirm(sub.getPayGroupNo(), unified ? 2 : 1);
        }
        if (projection != null) {
            if (sub.getPayGroupNo() != null) projection.payGroup(sub.getPayGroupNo());
            else projection.storeOrder(sub.getStoreOrderNo());
        }
        if (orderPrintFacts != null && !offline(sub)) {
            var tenders = new java.util.ArrayList<ai.neargo.shop.trade.order.printing.OrderPrintFactRecorder.CashierTender>();
            if (cash > 0)
                tenders.add(new ai.neargo.shop.trade.order.printing.OrderPrintFactRecorder.CashierTender(
                        "CASH", "现金", cash, null));
            for (var r : collected)
                tenders.add(new ai.neargo.shop.trade.order.printing.OrderPrintFactRecorder.CashierTender(
                        r.getPayChannel() == null ? CHANNEL_COLLECT : r.getPayChannel(),
                        tenderLabel(r), r.getPaidMinor(), r.getPayOrderNo()));
            unscoped(() -> orderPrintFacts.recordCashierReceipt(orderNo, subNo, sub.getPayAmount(), tenders,
                    java.time.Instant.ofEpochMilli(now)));
        }
        // 旧人工收款单从来不经这两条开票、积分，退款也不发对应的，见 applyRefund
        if (!manual) {
            events.publish(new OrderEvents.OrderPaid(orderNo, null, sub.getPayAmount(), channel));
            events.publish(new OrderEvents.SubOrderPaid(sub.getStoreOrderNo(), orderNo, sub.getEntityNo(),
                    sub.getStoreNo(), null, sub.getPayAmount() == null ? 0L : sub.getPayAmount(), offline(sub)));
        }
        events.publish(new OrderEvents.StoreOrderPaid(sub.getStoreOrderNo(), sub.getPayGroupNo(), sub.getCaller(),
                sub.getEntityNo(), sub.getStoreNo(), sub.getPayAmount() == null ? 0L : sub.getPayAmount(), channel,
                sub.getUserNo(), currency, now, memberWithoutAccount(sub)));
        // 在线支付单提交后关掉（支付侧关前查单，已付不关；已付的由线上结果记晚到、自动原路退）
        if (prepay && onlinePayments != null) onlinePayments.closeAfterCommit(sub.getPayGroupNo(), true, "门店当面收款");
        log.info("[store-order] {} 付清：收 {} / 应收 {} {}（{}）", sub.getStoreOrderNo(), paid, sub.getPayAmount(),
                currency, channel);
    }

    /** 小票上这笔收款的名称：刷卡的写卡组织与末四位（如 {@code VISA **** 3294}），其余同原来（通道名或「收款码」） */
    public static String tenderLabel(StoreCollection r) {
        if (r.getCardBrand() != null || r.getCardMasked() != null) {
            return ((r.getCardBrand() == null ? "CARD" : r.getCardBrand()) + " "
                    + (r.getCardMasked() == null ? "" : r.getCardMasked())).trim();
        }
        if (PaymentMethods.STORED_VALUE.equals(r.getPayChannel())) return "储值余额";
        return r.getPayChannel() == null ? "收款码" : r.getPayChannel();
    }

    /** 只有现金 → OFFLINE；只有一种收款通道 → 该通道；混合 → MIXED。列宽 16。 */
    private static String channel(boolean cash, List<StoreCollection> collected) {
        var channels = collected.stream().map(r -> r.getPayChannel() == null ? CHANNEL_COLLECT : r.getPayChannel())
                .distinct().toList();
        if (channels.isEmpty()) return PayChannels.OFFLINE;
        if (cash || channels.size() > 1) return CHANNEL_MIXED;
        String only = channels.getFirst();
        return only.length() > 16 ? CHANNEL_COLLECT : only;
    }

    // ------------------------------------------------------------------ helpers

    /**
     * 锁本店能走通用收款的门店订单行（含行业先付单与旧人工收款单），不是返回 null；须在事务内调用。行业先付单（步骤 7c）先锁合并支付单再锁门店订单，与超时关单（先改合并支付单、再改门店订单）同序，不互等。
     */
    private OrdSubOrder lockStoreSale(String entityNo, String storeNo, String subOrderNo) {
        if (subOrderNo == null) return null;
        var target = unscoped(() -> subOrders.selectOne(storeSale(entityNo, storeNo, subOrderNo)));
        if (target == null) return null;
        lockPayGroup(target);
        return unscoped(() -> subOrders.selectOne(storeSale(entityNo, storeNo, subOrderNo).last("LIMIT 1 FOR UPDATE")));
    }

    @Override
    public void lockPayGroup(String storeOrderNo) {
        var target = unscoped(() -> subOrders.selectOne(new QueryWrapper<OrdSubOrder>().eq("tenant_no", "MAIN")
                .eq("store_order_no", storeOrderNo).last("LIMIT 1")));
        if (target != null) lockPayGroup(target);
    }

    private void lockPayGroup(OrdSubOrder sub) {
        if (!StoreOrderGate.industryPrepay(sub) || sub.getPayGroupNo() == null) return;
        unscoped(() -> orders.selectOne(new QueryWrapper<OrdOrder>().eq("tenant_no", "MAIN")
                .eq("pay_group_no", sub.getPayGroupNo()).last("LIMIT 1 FOR UPDATE")));
    }

    private static QueryWrapper<OrdSubOrder> storeSale(String entityNo, String storeNo, String subOrderNo) {
        return new QueryWrapper<OrdSubOrder>().eq("tenant_no", "MAIN").eq("store_order_no", subOrderNo)
                .eq("entity_no", entityNo).eq("store_no", storeNo).apply(StoreOrderGate.ATTACHABLE);
    }

    /**
     * 行业先付单当面收齐（步骤 7c）：合并支付单经 P7 置已付，记当面收款标记 {@code COUNTER:<门店订单号>}（线上付款结果据此把随后到的
     * 线上付款记晚到）。合并支付单已在 {@link #lockStoreSale} 锁住；已不是待付（关单先赢）就拒，整笔随事务回滚。
     */
    private void payGroupCollected(OrdSubOrder sub, String channel, long now) {
        var group = unscoped(() -> orders.selectOne(new QueryWrapper<OrdOrder>().eq("tenant_no", "MAIN")
                .eq("pay_group_no", sub.getPayGroupNo()).last("LIMIT 1")));
        if (group == null || !OrdOrder.WAIT_PAY.equals(group.getStatus()))
            throw BizException.of(ErrorCode.STORE_ORDER_STATE_INVALID);
        unscoped(() -> statusWriter.payment(group, PaymentEvent.COUNTER_COLLECTED, Actor.MERCHANT, null,
                OrderLogAction.COUNTER_PAID.note(),
                new PaymentContext(false, true, true, false)));
        int changed = unscoped(() -> orders.update(null, new UpdateWrapper<OrdOrder>().eq("id", group.getId())
                .eq("status", OrdOrder.PAID).set("paid_at", now).set("pay_channel", channel)
                .set("pay_trade_no", COUNTER_TRADE_PREFIX + sub.getStoreOrderNo())));
        if (changed != 1) throw BizException.of(ErrorCode.STORE_ORDER_STATE_INVALID);
    }

    private List<StoreCollection> collectionsOf(String subOrderNo) {
        return offlinePayments.collections(subOrderNo);
    }

    private long sumOffline(String entity, String store, String sub, String currency) {
        return offlinePayments.sumRecordedOfOrder("MAIN", entity, store, sub, currency);
    }

    private static <T> T unscoped(Supplier<T> action) {
        return DataScopeContext.executeWithoutScope(action::get);
    }
}
