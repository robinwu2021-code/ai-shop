package ai.neargo.shop.trade.order.printing.service.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.event.OutboxEventBus;
import ai.neargo.shop.print.api.*;
import ai.neargo.shop.store.entity.BizPrintFact;
import ai.neargo.shop.store.mapper.PrintFactMappers.PrintFactMapper;
import ai.neargo.shop.trade.entity.*;
import ai.neargo.shop.trade.order.mapper.*;
import ai.neargo.shop.trade.order.printing.*;
import ai.neargo.shop.trade.order.printing.service.OrderPrintFactService;
import ai.neargo.shop.trade.order.service.lifecycle.PaymentLifecycleService.ConfirmedPayment;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;

import tools.jackson.databind.ObjectMapper;

import java.time.*;
import java.util.*;

@Service
public class OrderPrintFactServiceImpl implements OrderPrintFactService {
    private static final Set<String> EXECUTION_SCENES = Set.of("PICKING", "DELIVERY_HANDOVER");
    /** 交易库 biz_print_fact（TradeTableMapper）：与订单在同一个交易事务里冻结。 */
    private final PrintFactMapper facts;
    private final StoreOrderMapper subs;
    private final PaymentMapper orders;
    private final OrderPrintFactRecorder recorder;
    private final OutboxEventBus events;
    private final ObjectMapper json;

    public OrderPrintFactServiceImpl(
            PrintFactMapper f,
            StoreOrderMapper s,
            PaymentMapper o,
            OrderPrintFactRecorder r,
            OutboxEventBus e,
            ObjectMapper j) {
        facts = f;
        subs = s;
        orders = o;
        recorder = r;
        events = e;
        json = j;
    }

    @Transactional(transactionManager = ModuleDataSources.TRADE_TX_MANAGER, propagation = Propagation.MANDATORY)
    public List<PrintFactRef> recordPaid(String no, ConfirmedPayment confirmed) {
        var result = new ArrayList<PrintFactRef>();
        for (var sub :
                subs.selectList(
                        new QueryWrapper<OrdSubOrder>()
                                .eq("pay_group_no", no)
                                .orderByAsc("store_order_no"))) {
            var existing =
                    facts.selectList(
                            new QueryWrapper<BizPrintFact>().eq("source_type", PrintFactSourceTypes.ORDER)
                                    .eq("pay_group_no", no)
                                    .eq("store_order_no", sub.getStoreOrderNo())
                                    .eq("scene", "ORDER_PAID"));
            if (!existing.isEmpty()) {
                result.add(ref(existing.getFirst()));
                continue;
            }
            var fact = recorder.capturePaidSubOrder(no, sub.getStoreOrderNo(), confirmed);
            facts.insert(fact);
            var ref = ref(fact);
            events.publish(new OrderPrintFactReady(no, sub.getStoreOrderNo(), ref));
            result.add(ref);
        }
        return List.copyOf(result);
    }

    @Transactional(transactionManager = ModuleDataSources.TRADE_TX_MANAGER, propagation = Propagation.MANDATORY)
    public PrintFactRef recordCashierReceipt(String orderNo, String subNo, long receivableMinor,
            List<OrderPrintFactRecorder.CashierTender> tenders, Instant occurredAt) {
        return record(orderNo, subNo, "CASHIER_RECEIPT",
                () -> recorder.captureCashierReceipt(orderNo, subNo, receivableMinor, tenders, occurredAt));
    }

    @Transactional(transactionManager = ModuleDataSources.TRADE_TX_MANAGER, propagation = Propagation.MANDATORY)
    public PrintFactRef recordPicking(String orderNo, String subNo) {
        return record(orderNo, subNo, "PICKING", () -> recorder.capturePicking(orderNo, subNo, Instant.now()));
    }

    @Transactional(transactionManager = ModuleDataSources.TRADE_TX_MANAGER, propagation = Propagation.MANDATORY)
    public PrintFactRef recordDeliveryHandover(String orderNo, String subNo, String deliveryNo) {
        return record(orderNo, subNo, "DELIVERY_HANDOVER",
                () -> recorder.captureDeliveryHandover(orderNo, subNo, deliveryNo, Instant.now()));
    }

    /** 同一子单、同一场景只冻结一份事实（重入返回已有的那份）；与业务同事务写入并发事件。 */
    private PrintFactRef record(String orderNo, String subNo, String scene,
            java.util.function.Supplier<BizPrintFact> capture) {
        // 门店订单号全局唯一；订单改造 K3 起单店零售单的事实没有合并支付单号，按它去重会漏
        var existing =
                facts.selectList(
                        new QueryWrapper<BizPrintFact>().eq("source_type", PrintFactSourceTypes.ORDER)
                                .eq("store_order_no", subNo)
                                .eq("scene", scene));
        if (!existing.isEmpty()) return ref(existing.getFirst());
        // 归属由调用方先验过；商家会话的数据域按本人收窄，不解除就读不到顾客的订单，备货与发货会整个失败
        var fact = DataScopeContext.executeWithoutScope(capture);
        facts.insert(fact);
        var ref = ref(fact);
        events.publish(new OrderPrintFactReady(rootNo(orderNo, subNo), subNo, ref));
        return ref;
    }

    /** 单店零售单没有合并支付单（订单改造 K3），对外单号就是门店订单号；事件的归属单号不能为空。 */
    private static String rootNo(String payGroupNo, String storeOrderNo) {
        return payGroupNo == null || payGroupNo.isBlank() ? storeOrderNo : payGroupNo;
    }

    public List<PrintFactRef> referencesByOrder(PrintScope s, String no) {
        return facts
                .selectList(
                        scoped(s)
                                .and(q -> q.eq("pay_group_no", no).or().eq("store_order_no", no))
                                .orderByAsc("id")
                                .last("LIMIT 101"))
                .stream()
                .map(this::ref)
                .toList();
    }

    private QueryWrapper<BizPrintFact> scoped(PrintScope s) {
        return new QueryWrapper<BizPrintFact>().eq("source_type", PrintFactSourceTypes.ORDER)
                .eq("tenant_no", s.tenantNo())
                .eq("entity_no", s.entityNo())
                .eq("store_no", s.storeNo());
    }

    private PrintFactRef ref(BizPrintFact f) {
        return new PrintFactRef(
                f.getTenantNo(),
                f.getEntityNo(),
                f.getStoreNo(),
                "SUB_ORDER",
                f.getPrintFactNo(),
                f.getBizRevision(),
                f.getScene(),
                f.getSnapshotHash());
    }

    public PrintFactRef resolveReference(PrintSourceReference r, PrintScope s) {
        if (!"SUB_ORDER".equals(r.type()) || !SCENES.contains(r.scene()))
            throw new PrintFailure("print.sourceMismatch");
        var f =
                facts.selectOne(
                        scoped(s)
                                .and(w -> w.eq("store_order_no", r.no()).or().eq("pay_group_no", r.no()))
                                .eq("print_fact_no", r.factNo())
                                .eq("biz_revision", r.revision())
                                .eq("scene", r.scene()));
        if (f == null) throw new PrintFailure("print.factNotFound");
        return ref(f);
    }

    public PrintFact snapshot(PrintFactRef r) {
        var f =
                facts.selectOne(
                        scoped(new PrintScope(r.tenantNo(), r.entityNo(), r.storeNo()))
                                .eq("print_fact_no", r.factNo()));
        if (f == null || !ref(f).equals(r)) throw new PrintFailure("print.factNotFound");
        return new PrintFact(
                r,
                f.getPayGroupNo(),
                f.getStoreOrderNo(),
                f.getTriggerType(),
                f.getSourceFactKey(),
                f.getSourceOccurredAt().toInstant(ZoneOffset.UTC),
                f.getPayloadSchemaVersion(),
                new FrozenJson(PrintSnapshotJson.canonical(json, f.getSnapshot()), f.getSnapshotHash()),
                Printability.valueOf(f.getPrintability()),
                f.getBlockCode(),
                Arrays.asList(json.readValue(f.getDiagnostics(), String[].class)));
    }

    public PrintFactPage scan(PrintFactCursor c, int limit) {
        if (limit < 1
                || limit > 500
                || c.from() == null
                || c.to() == null
                || c.from().isAfter(c.to())) throw new PrintFailure("print.invalidScan");
        var q =
                scoped(c.scope())
                        .ge("created_at", LocalDateTime.ofInstant(c.from(), ZoneOffset.UTC))
                        .le("created_at", LocalDateTime.ofInstant(c.to(), ZoneOffset.UTC));
        if (c.watermarkAt() != null)
            q.and(
                    w ->
                            w.gt(
                                            "created_at",
                                            LocalDateTime.ofInstant(
                                                    c.watermarkAt(), ZoneOffset.UTC))
                                    .or(
                                            w2 ->
                                                    w2.eq(
                                                                    "created_at",
                                                                    LocalDateTime.ofInstant(
                                                                            c.watermarkAt(),
                                                                            ZoneOffset.UTC))
                                                            .gt("print_fact_no", c.watermarkNo())));
        var rows =
                facts.selectList(
                        q.orderByAsc("created_at", "print_fact_no").last("LIMIT " + limit));
        var last = rows.isEmpty() ? null : rows.getLast();
        var next =
                last == null
                        ? c
                        : new PrintFactCursor(
                                c.scope(),
                                c.sourceKind(),
                                c.from(),
                                c.to(),
                                last.getCreatedAt().toInstant(ZoneOffset.UTC),
                                last.getPrintFactNo());
        return new PrintFactPage(rows.stream().map(this::ref).toList(), next, rows.size() == limit);
    }

    public PrintExecutionGuard executionGuard(PrintFactRef ref) {
        var fact = snapshot(ref);
        var sub =
                subs.selectOne(
                        new QueryWrapper<OrdSubOrder>()
                                .eq("tenant_no", ref.tenantNo())
                                .eq("entity_no", ref.entityNo())
                                .eq("store_no", ref.storeNo())
                                .eq("store_order_no", fact.subOrderNo()));
        if (sub == null)
            return new PrintExecutionGuard(
                    false, GuardDecision.HOLD_UNKNOWN, ref.bizRevision(), false, "SOURCE_MISSING");
        boolean voided = OrdSubOrder.CANCELLED.equals(sub.getStatus()) || OrdSubOrder.REFUNDED.equals(sub.getStatus());
        // 拣货、配送是叫人去干活的单：子单已取消或已退款就不再出（还没送出的直接取消）
        if (EXECUTION_SCENES.contains(ref.scene()) && voided)
            return new PrintExecutionGuard(
                    false, GuardDecision.CANCEL_UNSUBMITTED_EXECUTION, String.valueOf(sub.getVersion()), true,
                    "SOURCE_VOIDED");
        return new PrintExecutionGuard(
                true,
                GuardDecision.ALLOW_HISTORICAL_RECEIPT,
                String.valueOf(sub.getVersion()),
                OrdSubOrder.CANCELLED.equals(sub.getStatus()),
                "HISTORICAL_PAID_RECEIPT");
    }

    @Transactional(transactionManager = ModuleDataSources.TRADE_TX_MANAGER, propagation = Propagation.MANDATORY)
    public void recordControl(
            String orderNo, String subNo, String type, String controlNo, Instant occurredAt) {
        var rows =
                facts.selectList(
                        new QueryWrapper<BizPrintFact>().eq("source_type", PrintFactSourceTypes.ORDER)
                                // 订单改造 K3：单店零售单没有合并支付单，有门店订单号就只按它找
                                .eq(subNo == null, "pay_group_no", orderNo)
                                .eq(subNo != null, "store_order_no", subNo));
        for (var row : rows) {
            var ref = ref(row);
            events.publish(
                    "PC" + PrintHashes.sha256(controlNo + ":" + ref.factNo()).substring(0, 28),
                    new OrderPrintControlChanged(
                            new PrintControlFact(
                                    new PrintScope(ref.tenantNo(), ref.entityNo(), ref.storeNo()),
                                    rootNo(orderNo, row.getStoreOrderNo()),
                                    row.getStoreOrderNo(),
                                    controlNo,
                                    type,
                                    row.getBizRevision(),
                                    occurredAt,
                                    List.of(ref))));
        }
    }
}
