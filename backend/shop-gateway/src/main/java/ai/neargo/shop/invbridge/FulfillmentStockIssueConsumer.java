package ai.neargo.shop.invbridge;

import org.springframework.beans.factory.annotation.Autowired;
import ai.neargo.shop.trade.stock.IndustryStockHolds;
import ai.neargo.shop.trade.stock.IndustryStockOwnerRouter;
import ai.neargo.shop.spi.inventory.InventoryDemandPlanFacts;
import ai.neargo.shop.spi.inventory.InventoryDemandPlanPort;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.event.OutboxConsumer;
import ai.neargo.shop.event.SysOutbox;
import ai.neargo.shop.spi.inventory.InventoryReservationPort;
import ai.neargo.shop.spi.product.StockPort;
import ai.neargo.shop.trade.entity.OrdIndustryOrderSource;
import ai.neargo.shop.trade.entity.OrdOrder;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.mapper.TradeMappers.IndustryOrderSourceMapper;
import ai.neargo.shop.trade.order.mapper.PaymentMapper;
import ai.neargo.shop.trade.order.mapper.StoreOrderMapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/** Original fulfillment is replayable; an unpaid lifecycle-3 completion must never acknowledge a payment. */
@Component
public class FulfillmentStockIssueConsumer implements OutboxConsumer {
    private final StockPort stock;
    private final ObjectMapper json;
    private final StoreOrderMapper children;
    private final PaymentMapper parents;
    private final IndustryOrderSourceMapper sources;
    private final ObjectProvider<InventoryReservationPort> inventory;
    private final IndustryStockHolds holds;
    public FulfillmentStockIssueConsumer(StockPort stock,ObjectMapper json,StoreOrderMapper children,
            PaymentMapper parents,IndustryOrderSourceMapper sources,
            ObjectProvider<InventoryReservationPort> inventory,IndustryStockHolds holds) {
        this.stock=stock; this.json=json; this.children=children; this.parents=parents;
        this.sources=sources; this.inventory=inventory; this.holds=holds;
    }
    private IndustryStockOwnerRouter ownerRouting;
    @Autowired
    public void routeIndustryStock(IndustryStockOwnerRouter router){this.ownerRouting=router;}
    @Override public boolean externalWorkflow(){return true;}
    @Override public String handlerId() { return "fulfillment-stock-issue"; }
    @Override public boolean supports(String eventType) {
        return "SUB_ORDER_SHIPPED".equals(eventType) || "SUB_ORDER_COMPLETED".equals(eventType);
    }
    @Override public void consume(SysOutbox event) {
        var payload=json.readTree(event.getPayload());
        String subNo=payload.path("subOrderNo").asString("");
        String orderNo=payload.path("orderNo").asString("");
        if(subNo.isBlank() || orderNo.isBlank()) invalid();
        var sub=DataScopeContext.executeWithoutScope(() -> children.selectOne(Wrappers.<OrdSubOrder>lambdaQuery()
                .eq(OrdSubOrder::getStoreOrderNo,subNo).eq(OrdSubOrder::getPayGroupNo,orderNo)));
        if(sub==null || sub.getTenantNo()==null) invalid();
        var parent=DataScopeContext.executeWithoutScope(() -> parents.selectOne(Wrappers.<OrdOrder>lambdaQuery()
                .eq(OrdOrder::getTenantNo,sub.getTenantNo()).eq(OrdOrder::getPayGroupNo,orderNo)));
        if(parent==null) invalid();
        var exactSource=sub.getEntityNo()==null||sub.getStoreNo()==null?null:DataScopeContext.executeWithoutScope(()->sources.selectOne(
                Wrappers.<OrdIndustryOrderSource>lambdaQuery().eq(OrdIndustryOrderSource::getTenantNo,sub.getTenantNo())
                        .eq(OrdIndustryOrderSource::getEntityNo,sub.getEntityNo()).eq(OrdIndustryOrderSource::getStoreNo,sub.getStoreNo())
                        .eq(OrdIndustryOrderSource::getOrderNo,orderNo).eq(OrdIndustryOrderSource::getSubOrderNo,subNo)));
        if(exactSource!=null&&exactSource.getDemandPlanSnapshot()!=null) {
            acknowledgeExact(exactSource,sub);return;
        }
        if(exactSource!=null&&holds.nothing(exactSource)) return; // 整单都不记库存，没有要出的
        if(!Integer.valueOf(3).equals(sub.getInventoryLifecycleVersion())) {
            if(!OrdOrder.PAID.equals(parent.getStatus())) invalid();
            stock.allocatePaid(orderNo); stock.issue(subNo,orderNo); return;
        }
        if(sub.getEntityNo()==null || sub.getStoreNo()==null || sub.getStatus()==null
                || !Set.of(OrdSubOrder.FULFILLING,OrdSubOrder.COMPLETED).contains(sub.getStatus())) invalid();
        var source=exactSource;
        if(source==null || !"POSTPAY".equals(source.getOrderMode()) || !"ACCEPTED".equals(source.getStatus())) invalid();
        boolean paid=OrdOrder.PAID.equals(parent.getStatus()) && parent.getPaidAt()!=null;
        if(!paid && (!OrdOrder.WAIT_PAY.equals(parent.getStatus()) || parent.getPaidAt()!=null)) invalid();
        var candidates=inventory.orderedStream().limit(2).toList(); if(candidates.size()!=1) invalid();
        var port=candidates.getFirst();
        var scope=new InventoryReservationPort.Scope(sub.getTenantNo(),sub.getEntityNo(),orderNo);
        var expected=original(source);
        var actual=port.query(scope); verify(scope,expected,actual,paid);
        if(paid) {
            actual=port.allocatePaid(scope); verify(scope,expected,actual,true);
            if(!actual.paymentAcknowledged()) invalid();
        } else if(actual.paymentAcknowledged()) invalid();
        if(actual.state()==InventoryReservationPort.State.ISSUED_UNPAID
                || actual.state()==InventoryReservationPort.State.COMMITTED) return;
        var issued=port.issue(scope,subNo); verify(scope,expected,issued,paid);
        if(issued.paymentAcknowledged()!=paid || (paid?issued.state()!=InventoryReservationPort.State.COMMITTED
                :issued.state()!=InventoryReservationPort.State.ISSUED_UNPAID)) invalid();
    }
    private void acknowledgeExact(OrdIndustryOrderSource source,OrdSubOrder sub) {
        // 先付单付清后来源停在 BOUND（没有「接单」这一步），后付、渠道单是 ACCEPTED
        String accepted="PREPAY".equals(source.getOrderMode())?"BOUND":"ACCEPTED";
        if(ownerRouting==null||source.getDemandPlanSnapshot()==null||!accepted.equals(source.getStatus())
                ||!Set.of(OrdSubOrder.FULFILLING,OrdSubOrder.COMPLETED).contains(sub.getStatus()))invalid();
        var plan=InventoryDemandPlanFacts.validate(json.readValue(source.getDemandPlanSnapshot(),InventoryDemandPlanPort.Plan.class));
        if(!plan.planNo().equals(source.getDemandPlanNo())||!plan.planHash().equals(source.getDemandPlanHash())
                ||!sub.getTenantNo().equals(plan.scope().tenantNo())||!sub.getEntityNo().equals(plan.scope().entityNo())
                ||plan.branches().stream().anyMatch(b->!sub.getStoreNo().equals(b.storeNo())||!sub.getStoreOrderNo().equals(b.fulfillmentRef())))invalid();
        int protocol=Set.of("POSTPAY","CHANNEL").contains(source.getOrderMode())?3:2;
        var proof=ownerRouting.exact(source.getInventoryOwner(),plan,protocol).query(plan.scope());
        if(proof==null||!plan.scope().equals(proof.scope())||!plan.planNo().equals(proof.planNo())
                ||!plan.planHash().equals(proof.planHash())||proof.lifecycleVersion()!=protocol
                ||!Set.of("ACCEPTED_UNPAID","ALLOCATED").contains(proof.status()))invalid();
        var expected=plan.branches().stream().flatMap(b->b.leaves().stream()).toList();
        // 整件商品在计划里写规格号，库存服务回的是物料号，两个号比不上；定义指纹含物料号，由下面比指纹证明是同一件
        var finished=plan.branches().stream().flatMap(b->b.leaves().stream()
                .filter(l->"FINISHED_SKU".equals(InventoryDemandPlanFacts.sourceKind(b,l))))
                .map(InventoryDemandPlanPort.Leaf::leafRef).collect(Collectors.toSet());
        if(proof.lines().size()!=expected.size()||proof.lines().stream().map(InventoryDemandPlanPort.Progress::leafRef).distinct().count()!=expected.size())invalid();
        for(var leaf:expected){var progress=proof.lines().stream().filter(l->leaf.leafRef().equals(l.leafRef())).findFirst().orElseThrow(()->new IllegalStateException("Missing original local leaf"));
            if(!finished.contains(leaf.leafRef())&&!leaf.itemRef().equals(progress.itemRef())
                    ||!leaf.unit().equals(progress.unit())||!leaf.definitionHash().equals(progress.definitionHash())
                    ||progress.issuedQty()==null||progress.releasedQty()==null||progress.issuedQty().signum()<0||progress.releasedQty().signum()<0
                    ||progress.issuedQty().add(progress.releasedQty()).compareTo(leaf.quantity())!=0)invalid();
        }
        // Exact fulfillment already owns these deductions. This callback verifies; it never posts a second issue.
    }
    /** 下单时冻结的占用 */
    private List<InventoryReservationPort.ReservedLine> original(OrdIndustryOrderSource source) {
        return holds.pieces(source).stream().map(p -> new InventoryReservationPort.ReservedLine(p.skuNo(),p.qty(),
                p.fulfillmentRef())).sorted(Comparator.comparing(InventoryReservationPort.ReservedLine::skuNo)).toList();
    }
    private void verify(InventoryReservationPort.Scope scope,List<InventoryReservationPort.ReservedLine> expected,
            InventoryReservationPort.Snapshot actual,boolean paid) {
        if(actual==null || !scope.equals(actual.scope()) || actual.lifecycleVersion()!=3
                || !expected.equals(actual.originalLines().stream().sorted(Comparator.comparing(
                InventoryReservationPort.ReservedLine::skuNo)).toList())) invalid();
        Set<InventoryReservationPort.State> states=paid?Set.of(InventoryReservationPort.State.ACCEPTED_UNPAID,
                InventoryReservationPort.State.PARTIAL_UNPAID,InventoryReservationPort.State.ISSUED_UNPAID,
                InventoryReservationPort.State.ALLOCATED,InventoryReservationPort.State.PARTIALLY_COMMITTED,
                InventoryReservationPort.State.COMMITTED):Set.of(InventoryReservationPort.State.ACCEPTED_UNPAID,
                InventoryReservationPort.State.PARTIAL_UNPAID,InventoryReservationPort.State.ISSUED_UNPAID);
        if(!states.contains(actual.state()) || !paid && actual.paymentAcknowledged()) invalid();
    }
    private static void invalid() { throw new IllegalStateException("STOCK_FULFILLMENT_OWNER_PROOF_INVALID"); }
}
