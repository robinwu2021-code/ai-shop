package ai.neargo.shop.trade.service.impl;

import ai.neargo.shop.spi.product.StockPort;
import ai.neargo.shop.common.PayChannels;
import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.event.EventPublisher;
import ai.neargo.shop.spi.invoice.InvoicePort;
import ai.neargo.shop.spi.member.PosSaleMemberPort;
import ai.neargo.shop.spi.pay.PaidCollectionPort;
import ai.neargo.shop.spi.pay.PaidCollectionPort.PaidCollection;
import ai.neargo.shop.spi.trade.OrderEvents;
import ai.neargo.shop.trade.entity.OrdOfflineRecord;
import ai.neargo.shop.trade.entity.OrdOrder;
import ai.neargo.shop.trade.entity.OrdStoreCollection;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.mapper.OfflinePaymentMapper;
import ai.neargo.shop.trade.mapper.PosActivitySaleMapper;
import ai.neargo.shop.trade.mapper.TradeMappers.OrderMapper;
import ai.neargo.shop.trade.mapper.TradeMappers.SubOrderMapper;
import ai.neargo.shop.trade.service.StoreOrderSettlementService;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import java.util.List;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import ai.neargo.shop.trade.order.projection.StoreOrderProjection;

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

    /** 订单改造 D2：付清后刷新门店订单的投影列（测试里手工构造时可以没有） */
    private StoreOrderProjection projection;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setProjection(StoreOrderProjection projection) {
        this.projection = projection;
    }

    private static final Logger log = LoggerFactory.getLogger(StoreOrderSettlementServiceImpl.class);
    static final String CHANNEL_MIXED = "MIXED";
    static final String CHANNEL_COLLECT = "COLLECT";

    @Autowired private PosSaleMemberPort posMembers;
    @Autowired private PosActivitySaleMapper posFacts;
    /** 付清即实扣建单时锁的库存（lockNo = 子单号）；现金、收款码、付款链接都经 {@link #settle} */
    @Autowired private StockPort stock;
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
    public void afterOfflineRecorded(String entityNo, String storeNo, String orderNo, String currency) {
        var sub = lockStoreSale(entityNo, storeNo, orderNo);
        if (sub == null) return;
        var order = orderOf(sub);
        if (!OrdSubOrder.WAIT_PAY.equals(sub.getStatus())) throw BizException.of(ErrorCode.STORE_ORDER_STATE_INVALID);
        if (!order.getCurrency().equals(currency)) throw BizException.of(ErrorCode.STORE_ORDER_CURRENCY_MISMATCH);
        settle(sub, order);
    }

    @Override
    public void requireMutable(String entityNo, String storeNo, String orderNo) {
        var sub = lockStoreSale(entityNo, storeNo, orderNo);
        if (sub != null && OrdSubOrder.PAID.contains(sub.getStatus()))
            throw BizException.of(ErrorCode.STORE_ORDER_PAYMENT_LOCKED);
    }

    @Override
    public void afterOfflineChanged(String entityNo, String storeNo, String orderNo) {
        var sub = lockStoreSale(entityNo, storeNo, orderNo);
        if (sub != null) settle(sub, orderOf(sub));
    }

    @Override
    public void refundCash(OrdOfflineRecord record, String actorNo) {
        var sub = lockStoreSale(record.getEntityNo(), record.getStoreNo(), record.getOrderNo());
        if (sub == null || !OrdSubOrder.COMPLETED.equals(sub.getStatus()) || sub.getRefundedMinor() != 0) {
            throw BizException.of(ErrorCode.STORE_ORDER_STATE_INVALID);
        }
        var order = orderOf(sub);
        long amount = record.getAmountMinor();
        if (order == null || !OrdOrder.PAID.equals(order.getStatus())
                || !record.getCurrency().equals(order.getCurrency()) || amount != order.getPayAmount()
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
                .set("status", OrdSubOrder.REFUNDED).set("refunded_minor", amount).set("refund_progress", "FULL")
                .setSql("version=version+1")));
        if (changed != 1) throw BizException.of(ErrorCode.CONFLICT);
    }

    // ------------------------------------------------------------------ 收款码 / 付款链接

    @Override
    public boolean attachCollection(PaidCollection c) {
        if (c.bizNo() == null || c.storeNo() == null) return false;
        var target = unscoped(() -> subOrders.selectOne(new QueryWrapper<OrdSubOrder>().eq("tenant_no", "MAIN")
                .eq("store_order_no", c.bizNo()).eq("store_no", c.storeNo())
                .eq("admission_kind", StoreOrderServiceImpl.STORE_SALE)));
        if (target == null) return false;
        Boolean attached = unscoped(() -> writes.execute(tx -> {
            var sub = lockStoreSale(target.getEntityNo(), target.getStoreNo(), target.getStoreOrderNo());
            var order = orderOf(sub);
            if (!order.getCurrency().equals(c.currency())) {
                log.warn("[store-order] 收款 {} 币别 {} 与订单 {} 的 {} 不同，不挂单", c.payOrderNo(), c.currency(),
                        sub.getStoreOrderNo(), order.getCurrency());
                return false;
            }
            long existing = offlinePayments.countCollection(c.payOrderNo());
            if (existing > 0) return false;
            var row = new OrdStoreCollection();
            row.setTenantNo("MAIN");
            row.setPayOrderNo(c.payOrderNo());
            row.setOrderNo(sub.getPayGroupNo());
            row.setSubOrderNo(sub.getStoreOrderNo());
            row.setEntityNo(sub.getEntityNo());
            row.setStoreNo(sub.getStoreNo());
            row.setCurrency(c.currency());
            row.setPaidMinor(c.paidMinor());
            row.setPayChannel(c.payChannel());
            offlinePayments.insertCollection(row, BizKey.next(BizKey.OFFLINE_RECORD));
            if (OrdSubOrder.WAIT_PAY.equals(sub.getStatus())) settle(sub, order);
            // 已付清 / 已取消后才到的钱照记（多收、或取消后顾客仍付了）：退还走退款，P3
            else log.warn("[store-order] 收款 {} 到达时订单 {} 已是 {}，只记不转状态", c.payOrderNo(),
                    sub.getStoreOrderNo(), sub.getStatus());
            return true;
        }));
        return Boolean.TRUE.equals(attached);
    }

    @Override
    public void recordTerminalRefund(TerminalRefund r) {
        var sub = insertRefundRow(r, r.kind());
        // 子单投影按这张子单下全部收款累计（门店销售允许现金 + 多笔刷卡拆单付款，推送里的累计只是单笔收款的）。
        // 同一事务、子单已由调用方锁住，乱序事件不影响：每次都按已去重入账的流水重算。
        var order = orderOf(sub);
        long refunded = 0, returned = 0;
        for (var x : unscoped(() -> offlinePayments.terminalRefunds(sub.getEntityNo(), sub.getStoreOrderNo()))) {
            long amount = ((Number) col(x, "amount_minor")).longValue();
            if (RETURN_NOTE.equals(col(x, "kind"))) returned += amount;
            else refunded += amount;
        }
        long paid = paidMinor(sub.getEntityNo(), sub.getStoreNo(), sub.getStoreOrderNo(), order.getCurrency()) - returned;
        boolean full = paid > 0 && refunded >= paid;
        var projection = new UpdateWrapper<OrdSubOrder>().eq("id", sub.getId())
                .in("status", OrdSubOrder.WAIT_FULFILL, OrdSubOrder.FULFILLING, OrdSubOrder.COMPLETED)
                .le("refunded_minor", refunded)
                .set("refunded_minor", refunded)
                .set("refund_progress", full ? "FULL" : "PARTIAL")
                .setSql("version=version+1");
        // 已付后的各状态都可退完；沿用子单既有终态 REFUNDED。主单状态不动（门店单没有主单级退款状态，同商城售后口径）
        if (full) projection.set("status", OrdSubOrder.REFUNDED);
        if (unscoped(() -> subOrders.update(null, projection)) != 1) {
            // 流水已记（退款事实不丢）；投影更新不到只告警，不抛：抛了这一事务回滚、回 503，near-pay 会无限重推
            log.warn("[store-order] {} 退款 {} 子单投影未更新（状态 {} / 已退 {} → {}）", sub.getStoreOrderNo(),
                    r.refundNo(), sub.getStatus(), sub.getRefundedMinor(), refunded);
        }
        events.publish(new OrderEvents.SubOrderRefunded(sub.getStoreOrderNo(), sub.getPayGroupNo(), sub.getEntityNo(),
                sub.getStoreNo(), r.payOrderNo(), r.refundNo(), r.refundMinor(), refunded, full,
                r.kind()));
        log.info("[store-order] {} 终端{} {}：退 {} / 累计 {}{}", sub.getStoreOrderNo(),
                "VOID".equals(r.kind()) ? "撤销" : "退款", r.refundNo(), r.refundMinor(), refunded,
                full ? "（已退完，子单 REFUNDED；发票作废 / 折让待处理）" : "（发票折让待处理）");
    }

    @Override
    public void recordTerminalReturn(TerminalRefund r) {
        var sub = insertRefundRow(r, RETURN_NOTE);
        log.info("[store-order] {} 异常收款 {} 整笔退回 {}：{}，抵掉原收款流水", sub.getStoreOrderNo(), r.payOrderNo(),
                r.refundNo(), r.refundMinor());
    }

    /** 退款流水的 note：退回异常收款（订单详情显示为 kind RETURN、发票处理 NONE） */
    static final String RETURN_NOTE = "RETURN";

    private OrdSubOrder insertRefundRow(TerminalRefund r, String note) {
        var sub = unscoped(() -> subOrders.selectOne(new QueryWrapper<OrdSubOrder>().eq("tenant_no", "MAIN")
                .eq("store_order_no", r.subOrderNo()).eq("admission_kind", StoreOrderServiceImpl.STORE_SALE)));
        // entity_no 取子单（非空），uk_ord_payment_entity_no_source_request_key 才对退款单号生效
        if (sub == null || sub.getEntityNo() == null) throw BizException.of(ErrorCode.NOT_FOUND);
        var order = orderOf(sub);
        String operator = r.operator() == null || r.operator().length() > 32 ? null : r.operator();
        unscoped(() -> offlinePayments.insertTerminalRefund(sub.getEntityNo(), sub.getStoreNo(),
                BizKey.next(BizKey.OFFLINE_RECORD), -r.refundMinor(), order.getCurrency(), sub.getStoreOrderNo(), r.payChannel(), r.refundNo(), offlinePayments.collectionRecordNo(r.payOrderNo()),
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
                        .mapToLong(OrdStoreCollection::getPaidMinor).sum()));
    }

    @Override
    public List<TerminalRefundLine> terminalRefunds(String entityNo, String subOrderNo) {
        return unscoped(() -> offlinePayments.terminalRefunds(entityNo, subOrderNo)).stream().map(r -> {
            Object at = col(r, "refunded_at");
            return new TerminalRefundLine((String) col(r, "refund_no"), ((Number) col(r, "amount_minor")).longValue(),
                    (String) col(r, "kind"), at instanceof java.sql.Timestamp t ? t.toLocalDateTime()
                            : (java.time.LocalDateTime) at);
        }).toList();
    }

    /** 列名大小写随库（H2 转小写、MySQL 保留别名） */
    private static Object col(java.util.Map<String, Object> row, String name) {
        Object v = row.get(name);
        return v != null || row.containsKey(name) ? v : row.get(name.toUpperCase(java.util.Locale.ROOT));
    }

    // ------------------------------------------------------------------ 付清

    /** 子单已锁。还在等付款且同币别加总 ≥ 总额 → 转已付并发事件；否则什么都不做。 */
    private void settle(OrdSubOrder sub, OrdOrder order) {
        if (!OrdSubOrder.WAIT_PAY.equals(sub.getStatus())) return;
        String currency = order.getCurrency();
        long cash = unscoped(() -> sumOffline(sub.getEntityNo(), sub.getStoreNo(),
                sub.getStoreOrderNo(), currency));
        var collected = unscoped(() -> collectionsOf(sub.getStoreOrderNo())).stream()
                .filter(r -> currency.equals(r.getCurrency())).toList();
        long paid = Math.addExact(cash, collected.stream().mapToLong(OrdStoreCollection::getPaidMinor).sum());
        if (paid < order.getPayAmount()) return;
        String channel = channel(cash > 0, collected);
        long now = System.currentTimeMillis();
        String tenant = order.getTenantNo();
        String orderNo = order.getPayGroupNo();
        String subNo = sub.getStoreOrderNo();
        var facts = unscoped(() -> posFacts.canonicalFacts(tenant, subNo, orderNo));
        boolean active = facts != null && facts.memberNo() != null
                && unscoped(() -> posMembers.active(tenant, sub.getEntityNo(), sub.getStoreNo(), facts.memberNo()));
        int changed = unscoped(() -> orders.update(null, new UpdateWrapper<OrdOrder>().eq("tenant_no", "MAIN")
                .eq("pay_group_no", order.getPayGroupNo()).eq("status", OrdOrder.WAIT_PAY)
                .set("status", OrdOrder.PAID).set("paid_at", now).set("pay_channel", channel)
                .setSql("version=version+1")));
        if (changed != 1) throw BizException.of(ErrorCode.STORE_ORDER_STATE_INVALID);
        if (facts != null) {
            unscoped(() -> {
                PosSaleQuote.requireLinked(posFacts.recordCanonicalMembership(tenant, subNo, orderNo, active));
                return posFacts.decideAllocations(tenant, subNo, orderNo, "COMMITTED");
            });
        }
        unscoped(() -> subOrders.update(null, new UpdateWrapper<OrdSubOrder>().eq("id", sub.getId())
                .eq("status", OrdSubOrder.WAIT_PAY).set("status", OrdSubOrder.COMPLETED).set("completed_at", now)
                .setSql("version=version+1")));
        // 锁定转实扣。只动 LOCKED 的锁：重入、或本增量前建的没锁过的单，都是空操作（不补扣）
        stock.confirm(sub.getStoreOrderNo());
        if (projection != null) projection.payGroup(order.getPayGroupNo());
        if (orderPrintFacts != null) {
            var tenders = new java.util.ArrayList<ai.neargo.shop.trade.order.printing.OrderPrintFactRecorder.CashierTender>();
            if (cash > 0)
                tenders.add(new ai.neargo.shop.trade.order.printing.OrderPrintFactRecorder.CashierTender(
                        "CASH", "现金", cash, null));
            for (var r : collected)
                tenders.add(new ai.neargo.shop.trade.order.printing.OrderPrintFactRecorder.CashierTender(
                        r.getPayChannel() == null ? CHANNEL_COLLECT : r.getPayChannel(),
                        tenderLabel(r), r.getPaidMinor(), r.getPayOrderNo()));
            unscoped(() -> orderPrintFacts.recordCashierReceipt(orderNo, subNo, order.getPayAmount(), tenders,
                    java.time.Instant.ofEpochMilli(now)));
        }
        events.publish(new OrderEvents.OrderPaid(order.getPayGroupNo(), null, order.getPayAmount(), channel));
        events.publish(new OrderEvents.SubOrderPaid(sub.getStoreOrderNo(), order.getPayGroupNo(), sub.getEntityNo(),
                sub.getStoreNo(), null, sub.getPayAmount() == null ? 0L : sub.getPayAmount()));
        log.info("[store-order] {} 付清：收 {} / 应收 {} {}（{}）", sub.getStoreOrderNo(), paid, order.getPayAmount(),
                currency, channel);
    }

    /** 小票上这笔收款的名称：刷卡的写卡组织与末四位（如 {@code VISA **** 3294}），其余同原来（通道名或「收款码」） */
    public static String tenderLabel(OrdStoreCollection r) {
        if (r.getCardBrand() != null || r.getCardMasked() != null) {
            return ((r.getCardBrand() == null ? "CARD" : r.getCardBrand()) + " "
                    + (r.getCardMasked() == null ? "" : r.getCardMasked())).trim();
        }
        return r.getPayChannel() == null ? "收款码" : r.getPayChannel();
    }

    /** 只有现金 → OFFLINE；只有一种收款通道 → 该通道；混合 → MIXED。列宽 16。 */
    private static String channel(boolean cash, List<OrdStoreCollection> collected) {
        var channels = collected.stream().map(r -> r.getPayChannel() == null ? CHANNEL_COLLECT : r.getPayChannel())
                .distinct().toList();
        if (channels.isEmpty()) return PayChannels.OFFLINE;
        if (cash || channels.size() > 1) return CHANNEL_MIXED;
        String only = channels.getFirst();
        return only.length() > 16 ? CHANNEL_COLLECT : only;
    }

    // ------------------------------------------------------------------ helpers

    /** 本店的门店零售单子单（锁行）；不是门店零售单返回 null。须在事务内调用。 */
    private OrdSubOrder lockStoreSale(String entityNo, String storeNo, String subOrderNo) {
        if (subOrderNo == null) return null;
        return unscoped(() -> subOrders.selectOne(new QueryWrapper<OrdSubOrder>().eq("tenant_no", "MAIN")
                .eq("store_order_no", subOrderNo).eq("entity_no", entityNo).eq("store_no", storeNo)
                .eq("admission_kind", StoreOrderServiceImpl.STORE_SALE).last("LIMIT 1 FOR UPDATE")));
    }

    private OrdOrder orderOf(OrdSubOrder sub) {
        return unscoped(() -> orders.selectOne(new QueryWrapper<OrdOrder>().eq("tenant_no", "MAIN")
                .eq("pay_group_no", sub.getPayGroupNo())));
    }

    private List<OrdStoreCollection> collectionsOf(String subOrderNo) {
        return offlinePayments.collections(subOrderNo);
    }

    private long sumOffline(String entity, String store, String sub, String currency) {
        return offlinePayments.sumRecordedOfOrder("MAIN", entity, store, sub, currency);
    }

    private static <T> T unscoped(Supplier<T> action) {
        return DataScopeContext.executeWithoutScope(action::get);
    }
}
