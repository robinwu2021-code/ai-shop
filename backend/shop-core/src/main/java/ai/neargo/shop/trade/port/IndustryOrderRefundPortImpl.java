package ai.neargo.shop.trade.port;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.inventory.InventoryDemandPlanPort;
import ai.neargo.shop.spi.inventory.InventoryDemandPlanPort.Plan;
import ai.neargo.shop.spi.inventory.InventoryDemandPlanPort.Target;
import ai.neargo.shop.spi.product.StockPort;
import ai.neargo.shop.spi.trade.IndustryOrderRefundPort;
import ai.neargo.shop.trade.entity.OrdIndustryOrderSource;
import ai.neargo.shop.trade.entity.OrdItem;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.mapper.TradeMappers.IndustryOrderSourceMapper;
import ai.neargo.shop.trade.mapper.TradeMappers.OrderItemMapper;
import ai.neargo.shop.trade.mapper.TradeMappers.SubOrderMapper;
import ai.neargo.shop.trade.service.IndustryOrderAmendmentService;
import ai.neargo.shop.trade.service.StoreOrderRefundService;
import ai.neargo.shop.trade.service.StoreOrderRefundService.RefundCmd;
import ai.neargo.shop.trade.service.StoreOrderRefundService.LineQty;
import ai.neargo.shop.trade.service.StoreOrderRefundService.RefundResult;
import ai.neargo.shop.trade.service.StoreOrderRefundService.Scope;
import ai.neargo.shop.trade.stock.IndustryStockHolds;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/**
 * 行业单付款后退款：金额与执行全部交给 {@link StoreOrderRefundService}（统一退款），不另算一套。
 * 能不能退由行业侧把关（餐饮：{@code biz:aftersale}），到这里现金与原路都放行。
 */
@Component
public class IndustryOrderRefundPortImpl implements IndustryOrderRefundPort {
    private static final Logger log = LoggerFactory.getLogger(IndustryOrderRefundPortImpl.class);
    /** 业务上退不了，作为结果回给行业侧；别的错照抛 */
    private static final Set<ErrorCode> REFUSALS =
            Set.of(ErrorCode.PAY_REFUND_EXCEEDS, ErrorCode.STORE_ORDER_STATE_INVALID);

    private final StoreOrderRefundService refunds;
    private final SubOrderMapper orders;
    private final OrderItemMapper items;
    private final IndustryOrderSourceMapper sources;
    private final ObjectProvider<InventoryDemandPlanPort> demandPlans;
    private final StockPort stock;
    private final IndustryStockHolds holds;
    private final ObjectMapper json;
    private final IndustryOrderAmendmentService amendments;

    public IndustryOrderRefundPortImpl(StoreOrderRefundService refunds, SubOrderMapper orders, OrderItemMapper items,
            IndustryOrderSourceMapper sources, ObjectProvider<InventoryDemandPlanPort> demandPlans, StockPort stock,
            IndustryStockHolds holds, ObjectMapper json, IndustryOrderAmendmentService amendments) {
        this.refunds = refunds;
        this.orders = orders;
        this.items = items;
        this.sources = sources;
        this.demandPlans = demandPlans;
        this.stock = stock;
        this.holds = holds;
        this.json = json;
        this.amendments = amendments;
    }

    @Override
    public List<Item> items(String entityNo, String storeNo, String storeOrderNo) {
        order(entityNo, storeNo, storeOrderNo);
        // 来源批次不随实体读出（见 OrdItem#sourceBatchNo），要点名读；少了它，行业侧认不出这行是哪一批的
        var batches = new HashMap<Long, String>();
        unscoped(() -> items.selectList(Wrappers.<OrdItem>lambdaQuery()
                .select(OrdItem::getId, OrdItem::getSourceBatchNo).eq(OrdItem::getTenantNo, "MAIN")
                .eq(OrdItem::getStoreOrderNo, storeOrderNo)))
                .forEach(i -> batches.put(i.getId(), i.getSourceBatchNo()));
        return rows(storeOrderNo).stream().map(i -> new Item(i.getId(), batches.get(i.getId()),
                i.getSourceComponentRef(), i.getSkuNo(), i.getQty(),
                i.getRefundedQty() == null ? 0 : i.getRefundedQty(),
                i.getPaidShareMinor() == null ? 0 : i.getPaidShareMinor(),
                i.getRefundedMinor() == null ? 0 : i.getRefundedMinor())).toList();
    }

    @Override
    public View preview(Command c) {
        try {
            var plan = refunds.previewLines(scope(c), c.storeOrderNo(), lines(c));
            return new View(null, c.storeOrderNo(), PROCESSING, plan.refundableMinor(), 0, plan.currency(), List.of(),
                    null, null);
        } catch (BizException refused) {
            return refused(c, refused);
        }
    }

    @Override
    public View refund(Command c) {
        try {
            var cmd = new RefundCmd(c.storeOrderNo(), c.amountMinor(), c.reason(), c.requestKey(), lines(c));
            return view(c.lines() == null ? refunds.refund(scope(c), cmd) : refunds.refundLines(scope(c), cmd));
        } catch (BizException refused) {
            return refused(c, refused);
        }
    }

    @Override
    public View get(String entityNo, String storeNo, String storeOrderNo, String refundNo) {
        return view(refunds.get(new Scope(entityNo, storeNo, "SYSTEM", true, true, true, true), storeOrderNo, refundNo));
    }

    @Override
    public void releaseStock(String entityNo, String storeNo, String orderNo, String operationNo,
            List<Release> releases) {
        var source = unscoped(() -> sources.selectOne(Wrappers.<OrdIndustryOrderSource>lambdaQuery()
                .eq(OrdIndustryOrderSource::getTenantNo, "MAIN").eq(OrdIndustryOrderSource::getEntityNo, entityNo)
                .eq(OrdIndustryOrderSource::getStoreNo, storeNo).eq(OrdIndustryOrderSource::getOrderNo, orderNo)));
        if (source == null) throw BizException.of(ErrorCode.NOT_FOUND);
        if (source.getDemandPlanSnapshot() != null) {
            releasePlan(json.readValue(source.getDemandPlanSnapshot(), Plan.class), operationNo, releases);
            return;
        }
        var held = holds.pieces(source).stream().map(StockPort.SkuQty::skuNo).collect(Collectors.toSet());
        if (held.isEmpty()) return;
        var sub = order(entityNo, storeNo, source.getSubOrderNo());
        if (!Integer.valueOf(2).equals(sub.getInventoryLifecycleVersion())) {
            log.warn("[industry-refund] {} 没有需求计划，也不是付款时分配库存的单，停做的数量没有放回，待人工", orderNo);
            return;
        }
        var targets = new LinkedHashMap<String, Integer>();
        for (var item : rows(sub.getStoreOrderNo())) {
            if (!held.contains(item.getSkuNo())) continue;
            cancelled(releases, item.getSourceComponentRef())
                    .map(q -> q.setScale(0, RoundingMode.DOWN).intValueExact()).filter(q -> q > 0)
                    .ifPresent(q -> targets.merge(item.getSkuNo(), q, Integer::sum));
        }
        if (targets.isEmpty()) return;
        // 已分配的库存只有进销存能部分放回；库存还在本地的门店没有这个能力，记下来等人工调整
        try {
            stock.releaseAllocatedTo(sub.getStoreOrderNo(), orderNo, targets.entrySet().stream().map(t ->
                    new StockPort.SkuQty(t.getKey(), t.getValue(), storeNo, sub.getStoreOrderNo(), 2)).toList());
        } catch (UnsupportedOperationException unsupported) {
            log.warn("[industry-refund] {} 的库存不支持部分放回，停做的数量待人工调整", orderNo);
        }
    }

    @Override
    public void waive(String entityNo, String storeNo, String orderNo, String operatorNo, List<Release> waived) {
        amendments.waive(entityNo, storeNo, orderNo, operatorNo, waived);
    }

    private void releasePlan(Plan plan, String operationNo, List<Release> releases) {
        var targets = new ArrayList<Target>();
        for (var branch : plan.branches()) {
            cancelled(releases, branch.sourceComponentRef()).filter(q -> q.signum() > 0).ifPresent(q ->
                    branch.leaves().forEach(leaf -> targets.add(new Target(leaf.leafRef(),
                            leaf.quantity().multiply(q).divide(branch.quantity(), 6, RoundingMode.DOWN)))));
        }
        if (!targets.isEmpty()) {
            demandPlans.getObject().releaseTo(plan.scope(), operationNo, plan.planHash(), targets);
        }
    }

    private static Optional<BigDecimal> cancelled(List<Release> releases, String componentRef) {
        return releases.stream().filter(r -> r.sourceComponentRef().equals(componentRef)).map(Release::cancelled)
                .findFirst();
    }

    private OrdSubOrder order(String entityNo, String storeNo, String storeOrderNo) {
        var sub = unscoped(() -> orders.selectOne(Wrappers.<OrdSubOrder>lambdaQuery()
                .eq(OrdSubOrder::getTenantNo, "MAIN").eq(OrdSubOrder::getEntityNo, entityNo)
                .eq(OrdSubOrder::getStoreNo, storeNo).eq(OrdSubOrder::getStoreOrderNo, storeOrderNo)));
        if (sub == null) throw BizException.of(ErrorCode.NOT_FOUND);
        return sub;
    }

    private List<OrdItem> rows(String storeOrderNo) {
        return unscoped(() -> items.selectList(Wrappers.<OrdItem>lambdaQuery().eq(OrdItem::getTenantNo, "MAIN")
                .eq(OrdItem::getStoreOrderNo, storeOrderNo).orderByAsc(OrdItem::getId)));
    }

    /** 店里自己收的转账、外接刷卡机不给：行业侧没有判过那个权限（TDD-线下非现金收款的退款 §2.2） */
    private static Scope scope(Command c) {
        return new Scope(c.entityNo(), c.storeNo(), c.operatorNo(), true, true, true);
    }

    private static List<LineQty> lines(Command c) {
        return c.lines() == null ? null
                : c.lines().stream().map(l -> new LineQty(l.orderItemId(), l.quantity())).toList();
    }

    private static View refused(Command c, BizException refused) {
        // 其余种类都给了，没有权限只可能是上面不给的那种：对行业侧就是这张单退不了
        var code = refused.errorCode() == ErrorCode.BIZ_ROLE_FORBIDDEN ? ErrorCode.STORE_ORDER_STATE_INVALID
                : refused.errorCode();
        if (!REFUSALS.contains(code)) throw refused;
        Object left = refused.args() == null || refused.args().length == 0 ? null : refused.args()[0];
        return new View(null, c.storeOrderNo(), REFUSED, 0, 0, null, List.of(), code.name(),
                left instanceof Number n ? n.longValue() : null);
    }

    private static View view(RefundResult r) {
        long failed = r.legs().stream().filter(l -> FAILED.equals(l.outcome()))
                .mapToLong(StoreOrderRefundService.Leg::amountMinor).sum();
        boolean open = r.legs().stream().anyMatch(l -> Set.of(PROCESSING, "TERMINAL_REQUIRED").contains(l.outcome()));
        return new View(r.refundNo(), r.storeOrderNo(), open ? PROCESSING : failed > 0 ? FAILED : SUCCEEDED,
                r.amountMinor(), failed, r.currency(), r.legs().stream().map(l -> new Leg(l.kind(), l.paymentMethod(),
                        l.payOrderNo(), l.amountMinor(), l.outcome(), l.failCode())).toList(), null, null);
    }

    private static <T> T unscoped(Supplier<T> body) {
        return DataScopeContext.executeWithoutScope(body);
    }
}
