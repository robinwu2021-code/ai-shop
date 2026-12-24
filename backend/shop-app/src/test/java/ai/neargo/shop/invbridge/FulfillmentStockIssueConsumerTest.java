package ai.neargo.shop.invbridge;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import ai.neargo.shop.event.SysOutbox;
import ai.neargo.shop.spi.inventory.InventoryDemandPlanFacts;
import ai.neargo.shop.spi.inventory.InventoryDemandPlanPort;
import ai.neargo.shop.spi.inventory.InventoryDemandPlanPort.Branch;
import ai.neargo.shop.spi.inventory.InventoryDemandPlanPort.Leaf;
import ai.neargo.shop.spi.inventory.InventoryDemandPlanPort.Plan;
import ai.neargo.shop.spi.inventory.InventoryDemandPlanPort.Progress;
import ai.neargo.shop.spi.inventory.InventoryDemandPlanPort.Receipt;
import ai.neargo.shop.spi.inventory.InventoryReservationPort;
import ai.neargo.shop.spi.product.StockPort;
import ai.neargo.shop.trade.entity.OrdIndustryOrderSource;
import ai.neargo.shop.trade.entity.OrdOrder;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.mapper.TradeMappers.IndustryOrderSourceMapper;
import ai.neargo.shop.trade.order.mapper.PaymentMapper;
import ai.neargo.shop.trade.order.mapper.StoreOrderMapper;
import ai.neargo.shop.trade.stock.IndustryStockHolds;
import ai.neargo.shop.trade.stock.IndustryStockOwnerRouter;
import java.math.BigDecimal;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import tools.jackson.databind.ObjectMapper;

/** A completion outbox event is physical evidence, never evidence that the customer paid. */
class FulfillmentStockIssueConsumerTest {
    private final StockPort stock=mock(StockPort.class);
    private final StoreOrderMapper children=mock(StoreOrderMapper.class);
    private final PaymentMapper parents=mock(PaymentMapper.class);
    private final IndustryOrderSourceMapper sources=mock(IndustryOrderSourceMapper.class);
    @SuppressWarnings("unchecked")
    private final ObjectProvider<InventoryReservationPort> providers=mock(ObjectProvider.class);
    private final InventoryReservationPort inventory=mock(InventoryReservationPort.class);
    private final IndustryStockHolds holds=mock(IndustryStockHolds.class);
    private final FulfillmentStockIssueConsumer consumer=new FulfillmentStockIssueConsumer(stock,new ObjectMapper(),
            children,parents,sources,providers,holds);
    private final InventoryReservationPort.Scope scope=new InventoryReservationPort.Scope("MAIN","E","PAY-1");
    private final SysOutbox event=event();
    private final OrdOrder parent=new OrdOrder();
    private OrdSubOrder child;
    private void setup(int lifecycle,boolean paid) {
        var sub=new OrdSubOrder(); sub.setStoreOrderNo("SUB-1"); sub.setPayGroupNo("PAY-1");
        sub.setTenantNo("MAIN"); sub.setEntityNo("E"); sub.setStoreNo("S"); sub.setStatus("COMPLETED");
        child=sub;
        sub.setInventoryLifecycleVersion(lifecycle); when(children.selectOne(any())).thenReturn(sub);
        parent.setTenantNo("MAIN"); parent.setPayGroupNo("PAY-1");
        parent.setStatus(paid?"PAID":"WAIT_PAY"); parent.setPaidAt(paid?1L:null);
        when(parents.selectOne(any())).thenReturn(parent);
        if(lifecycle==3) {
            var source=new OrdIndustryOrderSource(); source.setOrderMode("POSTPAY"); source.setStatus("ACCEPTED");
            when(sources.selectOne(any())).thenReturn(source);
            when(holds.pieces(any(OrdIndustryOrderSource.class))).thenReturn(List.of(new StockPort.SkuQty("SKU",2,"S","SUB-1",3)));
            when(providers.orderedStream()).thenAnswer(call -> Stream.of(inventory));
        }
    }
    private InventoryReservationPort.Snapshot snapshot(InventoryReservationPort.State state,boolean paid,int quantity) {
        return new InventoryReservationPort.Snapshot(scope,"RES",state,3,paid,
                List.of(new InventoryReservationPort.ReservedLine("SKU",quantity,"SUB-1")));
    }
    @Test void completedExactPlanOrderIsVerifiedWithoutLegacyStockCallsOrAnotherIssue() {
        setup(3,false);var json=new ObjectMapper();String hash="0".repeat(64);
        var leaf=new ai.neargo.shop.spi.inventory.InventoryDemandPlanPort.Leaf("L","MATERIAL",new java.math.BigDecimal("2"),"EA",hash,null,"SKU");
        var branch=new ai.neargo.shop.spi.inventory.InventoryDemandPlanPort.Branch("C","SUB-1","S","FINISHED_SKU",new java.math.BigDecimal("2"),"EA",List.of(leaf));
        var draft=new ai.neargo.shop.spi.inventory.InventoryDemandPlanPort.Plan(scope,"PLAN","",List.of(branch));
        var plan=new ai.neargo.shop.spi.inventory.InventoryDemandPlanPort.Plan(scope,"PLAN",ai.neargo.shop.spi.inventory.InventoryDemandPlanFacts.hash(draft),draft.branches());
        var source=new OrdIndustryOrderSource();source.setInventoryOwner("LEGACY_INVENTORY");source.setOrderMode("POSTPAY");source.setStatus("ACCEPTED");
        source.setDemandPlanNo(plan.planNo());source.setDemandPlanHash(plan.planHash());source.setDemandPlanSnapshot(json.writeValueAsString(plan));
        when(sources.selectOne(any())).thenReturn(source);
        var router=mock(ai.neargo.shop.trade.stock.IndustryStockOwnerRouter.class);
        var local=mock(ai.neargo.shop.spi.inventory.InventoryDemandPlanPort.class);
        when(router.exact("LEGACY_INVENTORY",plan,3)).thenReturn(local);
        var progress=new ai.neargo.shop.spi.inventory.InventoryDemandPlanPort.Progress("L","C","SUB-1","FINISHED_SKU","MATERIAL",
                new java.math.BigDecimal("2"),new java.math.BigDecimal("2"),java.math.BigDecimal.ZERO,"EA",hash,"DOC","MOV",null,null,"UNKNOWN");
        when(local.query(scope)).thenReturn(new ai.neargo.shop.spi.inventory.InventoryDemandPlanPort.Receipt(scope,"PLAN",plan.planHash(),"ACCEPTED_UNPAID",3,null,List.of(progress)));
        consumer.routeIndustryStock(router);consumer.consume(event);consumer.consume(event);
        verifyNoInteractions(stock,inventory,providers);verify(local,never()).issueTo(any(),any(),any(),any(),any());
        org.assertj.core.api.Assertions.assertThat(consumer.externalWorkflow()).isTrue();
    }
    @Test void completedPrepaidPlanOrderIsVerifiedWhileItsSourceIsStillBound() {
        setup(2,true);var json=new ObjectMapper();String hash="0".repeat(64);var two=new BigDecimal("2");
        var branch=new Branch("C","SUB-1","S","RECIPE_MATERIAL",two,"EA",List.of(new Leaf("L","MATERIAL",two,"EA",hash)),"REV");
        var draft=new Plan(scope,"PLAN","",List.of(branch));
        var plan=new Plan(scope,"PLAN",InventoryDemandPlanFacts.hash(draft),draft.branches());
        var source=new OrdIndustryOrderSource();source.setInventoryOwner("LEGACY_INVENTORY");source.setOrderMode("PREPAY");
        source.setStatus("BOUND");source.setDemandPlanNo("PLAN");source.setDemandPlanHash(plan.planHash());
        source.setDemandPlanSnapshot(json.writeValueAsString(plan));when(sources.selectOne(any())).thenReturn(source);
        var router=mock(IndustryStockOwnerRouter.class);var owner=mock(InventoryDemandPlanPort.class);
        when(router.exact("LEGACY_INVENTORY",plan,2)).thenReturn(owner);
        when(owner.query(scope)).thenReturn(new Receipt(scope,"PLAN",plan.planHash(),"ALLOCATED",2,null,List.of(
                new Progress("L","C","SUB-1","RECIPE_MATERIAL","MATERIAL",two,two,BigDecimal.ZERO,"EA",hash,
                        "DOC","MOV",null,null,"UNKNOWN"))));
        consumer.routeIndustryStock(router);consumer.consume(event);
        verifyNoInteractions(stock,inventory,providers);
    }
    /** 整件商品：计划写规格号，库存服务回物料号；定义指纹含物料号，指纹一致就是同一件 */
    @Test void finishedDishIsProvedByItsDefinitionBecauseTheServiceAnswersWithItsOwnItemNumber() {
        servedLine("SKU", "ITM-1", DEFINITION, "FINISHED_SKU");
        consumer.consume(event);
        verifyNoInteractions(stock, inventory, providers);
    }
    @Test void finishedDishWithAnotherDefinitionIsStillRejected() {
        servedLine("SKU", "ITM-2", "1".repeat(64), "FINISHED_SKU");
        assertThatThrownBy(() -> consumer.consume(event)).hasMessage("STOCK_FULFILLMENT_OWNER_PROOF_INVALID");
    }
    @Test void recipeMaterialMustStillBeTheVeryItemThatWasPlanned() {
        servedLine("ITM-1", "ITM-2", DEFINITION, "RECIPE_MATERIAL");
        assertThatThrownBy(() -> consumer.consume(event)).hasMessage("STOCK_FULFILLMENT_OWNER_PROOF_INVALID");
    }
    private static final String DEFINITION = "0".repeat(64);
    /** 后付单上完菜：计划里一行，库存服务按给定的物料号与指纹回执 */
    private void servedLine(String planned, String answered, String answeredDefinition, String kind) {
        setup(3, false);
        var two = new BigDecimal("2");
        var branch = new Branch("C", "SUB-1", "S", kind, two, "EA",
                List.of(new Leaf("L", planned, two, "EA", DEFINITION)));
        var draft = new Plan(scope, "PLAN", "", List.of(branch));
        var plan = new Plan(scope, "PLAN", InventoryDemandPlanFacts.hash(draft), draft.branches());
        var source = new OrdIndustryOrderSource();
        source.setInventoryOwner("INDUSTRY_INVENTORY_V2");
        source.setOrderMode("POSTPAY");
        source.setStatus("ACCEPTED");
        source.setDemandPlanNo("PLAN");
        source.setDemandPlanHash(plan.planHash());
        source.setDemandPlanSnapshot(new ObjectMapper().writeValueAsString(plan));
        when(sources.selectOne(any())).thenReturn(source);
        var router = mock(IndustryStockOwnerRouter.class);
        var owner = mock(InventoryDemandPlanPort.class);
        when(router.exact("INDUSTRY_INVENTORY_V2", plan, 3)).thenReturn(owner);
        when(owner.query(scope)).thenReturn(new Receipt(scope, "PLAN", plan.planHash(), "ACCEPTED_UNPAID", 3, null,
                List.of(new Progress("L", "C", "SUB-1", kind, answered, two, two, BigDecimal.ZERO, "EA",
                        answeredDefinition, "DOC", "MOV", null, null, "UNKNOWN"))));
        consumer.routeIndustryStock(router);
    }
    @Test void handoffFirstVerifiesOriginalPaymentThenAllocatesAndIssues() {
        setup(2,true); consumer.consume(event);
        var ordered=inOrder(stock); ordered.verify(stock).allocatePaid("PAY-1");
        ordered.verify(stock).issue("SUB-1","PAY-1"); verifyNoMoreInteractions(stock);
    }
    @Test void legacyPaidWithoutTimestampPreservesAllocationAndIssueContract() {
        setup(2,true); parent.setPaidAt(null);
        consumer.consume(event);
        verify(stock).allocatePaid("PAY-1"); verify(stock).issue("SUB-1","PAY-1");
    }
    @Test void legacyRefundedChildReplaysAgainstOriginalInventoryOwnerWithoutAnotherDeduction() {
        setup(2,true); child.setStatus(OrdSubOrder.REFUNDED); parent.setPaidAt(null);
        var sku=mock(ai.neargo.shop.product.mapper.SkuSqlMapper.class);
        var locks=mock(ai.neargo.shop.product.mapper.StockLockSqlMapper.class);
        var stores=mock(ai.neargo.shop.product.mapper.StoreSkuSqlMapper.class);
        // The original owner reads only ALLOCATED locks: an already issued/released original has none.
        when(locks.lockFulfillmentCurrent("SUB-1")).thenReturn(List.of());
        var original=new ai.neargo.shop.product.port.StockPortImpl(sku,locks,stores,
                mock(ai.neargo.shop.product.service.StoreStockReader.class));
        var bridge=new FulfillmentStockIssueConsumer(original,new ObjectMapper(),children,parents,sources,providers,holds);
        bridge.consume(event); bridge.consume(event);
        verify(locks,org.mockito.Mockito.times(2)).lockFulfillmentCurrent("SUB-1");
        verifyNoInteractions(sku,stores,inventory); verify(locks,never()).updateById(any(ai.neargo.shop.store.entity.PrdStockLock.class));
    }
    @Test void lifecycleThreeRefundedChildStillRequiresReconciliation() {
        setup(3,false); child.setStatus(OrdSubOrder.REFUNDED);
        assertThatThrownBy(() -> consumer.consume(event)).isInstanceOf(IllegalStateException.class);
        verifyNoInteractions(stock,inventory);
    }
    @Test void unpaidLifecycleThreeNeverAcknowledgesPaymentAndIssuesFromExactOriginalFacts() {
        setup(3,false);
        when(inventory.query(scope)).thenReturn(snapshot(InventoryReservationPort.State.ACCEPTED_UNPAID,false,2));
        when(inventory.issue(scope,"SUB-1")).thenReturn(snapshot(InventoryReservationPort.State.ISSUED_UNPAID,false,2));
        consumer.consume(event);
        verify(inventory).issue(scope,"SUB-1"); verify(inventory,never()).allocatePaid(any()); verifyNoInteractions(stock);
    }
    /** 整单都不记库存：上完菜没有东西要出库，也没有回执可查；先付、后付一样 */
    @Test void completionOfAnUntrackedOrderNeverReachesTheInventory() {
        setup(3,false); when(holds.nothing(any())).thenReturn(true);
        consumer.consume(event);
        setup(2,true); consumer.consume(event);
        verifyNoInteractions(stock,inventory);
    }
    @Test void replayAfterDirectOwnerIssueDoesNotIssueOrAllocateAgain() {
        setup(3,false);
        when(inventory.query(scope)).thenReturn(snapshot(InventoryReservationPort.State.ISSUED_UNPAID,false,2));
        consumer.consume(event); consumer.consume(event);
        verify(inventory,never()).issue(any(),any()); verify(inventory,never()).allocatePaid(any()); verifyNoInteractions(stock);
    }
    @Test void forgedCompletionOrPaidFlagCannotReplaceOriginalMoneyAndQuantityProof() {
        setup(3,false);
        when(inventory.query(scope)).thenReturn(snapshot(InventoryReservationPort.State.ACCEPTED_UNPAID,false,1));
        assertThatThrownBy(() -> consumer.consume(event)).isInstanceOf(IllegalStateException.class);
        when(inventory.query(scope)).thenReturn(snapshot(InventoryReservationPort.State.ALLOCATED,true,2));
        assertThatThrownBy(() -> consumer.consume(event)).isInstanceOf(IllegalStateException.class);
        verify(inventory,never()).issue(any(),any()); verify(inventory,never()).allocatePaid(any()); verifyNoInteractions(stock);
    }
    @Test void unpaidLegacyCompletionCannotCreatePaidAllocation() {
        setup(2,false);
        assertThatThrownBy(() -> consumer.consume(event)).isInstanceOf(IllegalStateException.class);
        verifyNoInteractions(stock,inventory);
    }
    private static SysOutbox event() {
        var event=new SysOutbox(); event.setEventType("SUB_ORDER_COMPLETED");
        event.setPayload("{\"subOrderNo\":\"SUB-1\",\"orderNo\":\"PAY-1\"}"); return event;
    }
}
