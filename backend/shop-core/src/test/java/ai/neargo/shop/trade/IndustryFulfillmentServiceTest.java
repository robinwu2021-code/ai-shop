package ai.neargo.shop.trade;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.event.OutboxEventBus;
import ai.neargo.shop.spi.inventory.InventoryDemandPlanFacts;
import ai.neargo.shop.spi.inventory.InventoryDemandPlanPort;
import ai.neargo.shop.spi.inventory.InventoryDemandPlanPort.Branch;
import ai.neargo.shop.spi.inventory.InventoryDemandPlanPort.Leaf;
import ai.neargo.shop.spi.inventory.InventoryDemandPlanPort.Plan;
import ai.neargo.shop.spi.inventory.InventoryReservationPort;
import ai.neargo.shop.spi.trade.IndustryFulfillmentPort.Fulfill;
import ai.neargo.shop.spi.trade.IndustryFulfillmentPort.ItemTarget;
import ai.neargo.shop.spi.trade.IndustryFulfillmentPort.Reference;
import ai.neargo.shop.spi.trade.IndustryFulfillmentPort.VerifyPickup;
import ai.neargo.shop.spi.trade.IndustryOrderPort.Allocation;
import ai.neargo.shop.spi.trade.PricingSourceFactsPort.Scope;
import ai.neargo.shop.spi.trade.PricingSourceRef;
import ai.neargo.shop.spi.trade.StatusNote;
import ai.neargo.shop.spi.user.MerchantScopeFactsPort;
import ai.neargo.shop.store.entity.OrdFulfillment;
import ai.neargo.shop.store.mapper.FulfillmentMappers.FulfillmentMapper;
import ai.neargo.shop.trade.delivery.IndustryLineProgress;
import ai.neargo.shop.trade.entity.OrdIndustryOrderSource;
import ai.neargo.shop.trade.entity.OrdItem;
import ai.neargo.shop.trade.entity.OrdOrder;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.mapper.IndustryOrderAmendmentMapper;
import ai.neargo.shop.trade.mapper.TradeMappers.IndustryOrderSourceMapper;
import ai.neargo.shop.trade.order.entity.OrdCreateIntent;
import ai.neargo.shop.trade.order.machine.order.OrderContext;
import ai.neargo.shop.trade.order.machine.order.OrderEvent;
import ai.neargo.shop.trade.order.mapper.CreateIntentMapper;
import ai.neargo.shop.trade.order.mapper.OrderItemMapper;
import ai.neargo.shop.trade.order.mapper.PaymentMapper;
import ai.neargo.shop.trade.order.mapper.StatusCasMapper;
import ai.neargo.shop.trade.order.mapper.StoreOrderMapper;
import ai.neargo.shop.trade.order.transition.TradeStatusWriter;
import ai.neargo.shop.trade.service.impl.IndustryFulfillmentServiceImpl;
import ai.neargo.shop.trade.stock.IndustryStockOwnerRouter;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.SimpleTransactionStatus;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import tools.jackson.databind.ObjectMapper;

/** Isolated owner-boundary tests; actual JDBC crash/race acceptance remains integration validation. */
class IndustryFulfillmentServiceTest {
    @BeforeAll
    static void metadata() {
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), "industry-test"),
                OrdSubOrder.class);
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), "industry-journal"),
                OrdFulfillment.class);
    }

    private OrdSubOrder fixtureSub;
    private OrdOrder fixtureOrder;
    private OrdItem fixtureItem;
    private OrdCreateIntent fixtureIntent;
    private final FulfillmentMapper journal=mock(FulfillmentMapper.class);
    private final IndustryOrderSourceMapper sources=mock(IndustryOrderSourceMapper.class);
    private final PaymentMapper orders=mock(PaymentMapper.class);
    private final StoreOrderMapper subs=mock(StoreOrderMapper.class);
    private final OrderItemMapper items=mock(OrderItemMapper.class);
    private final CreateIntentMapper intents=mock(CreateIntentMapper.class);
    private final MerchantScopeFactsPort owners=mock(MerchantScopeFactsPort.class);
    private final InventoryReservationPort inventory=mock(InventoryReservationPort.class);
    private final TradeStatusWriter writer=mock(TradeStatusWriter.class);
    private final StatusCasMapper locks=mock(StatusCasMapper.class);
    private final PlatformTransactionManager manager=mock(PlatformTransactionManager.class);
    private final Reference reference=new Reference(new Scope("MAIN","E","S"),
            new PricingSourceRef("FOOD","CART","C",1,null,null),"O","SUB");
    @SuppressWarnings("unchecked") private IndustryFulfillmentServiceImpl service() {
        var providers=(ObjectProvider<InventoryReservationPort>)mock(ObjectProvider.class);
        when(providers.orderedStream()).thenAnswer(i -> Stream.of(inventory));
        when(manager.getTransaction(any(TransactionDefinition.class))).thenReturn(new SimpleTransactionStatus());
        when(owners.entityActive("MAIN","E")).thenReturn(true);
        when(owners.storesOwned("MAIN","E",Set.of("S"))).thenReturn(true);
        return new IndustryFulfillmentServiceImpl(journal,sources,orders,subs,items,intents,owners,providers,
                writer,mock(OutboxEventBus.class),new ObjectMapper(),manager,locks,
                IndustrySourceFixture.registry(IndustrySourceFixture.DEMO));
    }
    @Test void wrongStoreCannotReachOriginalStockOwner() {
        var service=service(); when(owners.storesOwned("MAIN","E",Set.of("S"))).thenReturn(false);
        assertThatThrownBy(() -> service.verifyPickup(new VerifyPickup(reference,"actor",0,"123456"),"key"))
                .isInstanceOf(BizException.class);
        verify(inventory,never()).issue(any(),anyString()); verify(sources,never()).selectOne(any());
    }
    @Test void sourceVersionMismatchCannotReachInventory() {
        var service=service(); fixture(false); var source=source(); source.setSourceVersion(2L);
        when(sources.selectOne(any())).thenReturn(source);
        assertThatThrownBy(() -> service.verifyPickup(new VerifyPickup(reference,"actor",0,"123456"),"key"))
                .isInstanceOf(BizException.class);
        verify(inventory,never()).issue(any(),anyString());
    }
    @Test void wrongOriginalCodeDoesNotPrepareOrIssue() {
        var service=service(); fixture(false);
        assertThatThrownBy(() -> service.verifyPickup(new VerifyPickup(reference,"actor",0,"999999"),"key"))
                .isInstanceOf(BizException.class);
        verify(journal,never()).insert(any(OrdFulfillment.class));
        verify(inventory,never()).issue(any(),anyString());
    }
    @Test void originalAfterSaleSlotBlocksIssue() {
        var service=service(); fixture(false); when(locks.openAfterSaleNo("SUB")).thenReturn("AS");
        assertThatThrownBy(() -> service.verifyPickup(new VerifyPickup(reference,"actor",0,"123456"),"key"))
                .isInstanceOf(BizException.class);
        verify(inventory,never()).issue(any(),anyString());
    }
    @Test void legacyPickupRejectsAnotherOperationWhileBuyerConfirmationPending() {
        var service=service(); fixture(false);
        when(journal.selectCount(any())).thenReturn(1L);
        assertThatThrownBy(() -> service.verifyPickup(new VerifyPickup(reference,"actor",0,"123456"),"new-key"))
                .isInstanceOf(BizException.class);
        verify(journal,never()).insert(any(OrdFulfillment.class));
        verify(inventory,never()).issue(any(),anyString());
    }
    @Test void originalAbsentCodeIsExplicitReadinessInsteadOfFabrication() {
        var service=service(); fixture(true);
        var receipt=service.query(reference,"actor","key");
        assertThat(receipt.status()).isEqualTo("NOT_READY_CODE"); assertThat(receipt.pending()).isTrue();
        verify(subs,never()).updateById(any(OrdSubOrder.class)); verify(inventory,never()).issue(any(),anyString());
    }
    @Test void acceptedUnpaidPickupIssuesExactOriginalReferenceWithoutClaimingPayment() {
        var service=service(); fixture(false); wireSuccessfulIssue(false);
        var receipt=service.verifyPickup(new VerifyPickup(reference,"actor",0,"123456"),"key");
        assertThat(receipt.status()).isEqualTo("VERIFIED");
        assertThat(receipt.inventoryState()).isEqualTo("ISSUED_UNPAID");
        assertThat(receipt.pending()).isFalse();
        verify(inventory).issue(new InventoryReservationPort.Scope("MAIN","E","O"),"SUB");
        verify(inventory,never()).allocatePaid(any()); verify(orders,never()).updateById(any(OrdOrder.class));
    }
    @Test void degradedPickupPreservesBuyerConfirmationInsteadOfClaimingCompleted() {
        var service=service(); fixture(false); wireSuccessfulIssue(true);
        var receipt=service.verifyPickup(new VerifyPickup(reference,"actor",0,"123456"),"key");
        assertThat(receipt.status()).isEqualTo("BUYER_CONFIRM_PENDING");
        assertThat(receipt.subOrderStatus()).isEqualTo("FULFILLING");
        assertThat(receipt.requireBuyerConfirm()).isTrue();
        verify(inventory,never()).allocatePaid(any());
    }
    private void wireSuccessfulIssue(boolean buyerConfirm) {
        fixtureSub.setRequireBuyerConfirm(buyerConfirm?1:0);
        var holder=new AtomicReference<OrdFulfillment>();
        when(journal.selectOne(any())).thenAnswer(i -> holder.get());
        when(journal.insert(any(OrdFulfillment.class))).thenAnswer(i -> {
            OrdFulfillment row=i.getArgument(0); row.setId(1L); holder.set(row); return 1;
        });
        when(journal.updateById(any(OrdFulfillment.class))).thenReturn(1);
        var scope=new InventoryReservationPort.Scope("MAIN","E","O");
        var lines=List.of(new InventoryReservationPort.ReservedLine("SKU",1,"SUB"));
        when(inventory.query(scope)).thenReturn(new InventoryReservationPort.Snapshot(scope,"RES",
                InventoryReservationPort.State.ACCEPTED_UNPAID,3,false,lines));
        when(inventory.issue(scope,"SUB")).thenReturn(new InventoryReservationPort.Snapshot(scope,"RES",
                InventoryReservationPort.State.ISSUED_UNPAID,3,false,lines));
        doAnswer(i -> {
            OrdSubOrder sub=i.getArgument(0);
            OrderContext context=i.getArgument(5);
            sub.setStatus(context.requireBuyerConfirm()?"FULFILLING":"COMPLETED"); sub.setVersion(1L); return null;
        }).when(writer).order(any(),any(),any(),anyString(),any(StatusNote.class),any());
    }
    private void fixture(boolean absentCode) {
        when(sources.selectOne(any())).thenReturn(source());
        var root=new OrdOrder(); root.setPayGroupNo("O"); root.setUserNo("buyer"); root.setStatus("WAIT_PAY");
        when(orders.selectOne(any())).thenReturn(root);
        var sub=new OrdSubOrder(); fixtureSub=sub; sub.setStoreOrderNo("SUB"); sub.setPayGroupNo("O"); sub.setEntityNo("E");
        sub.setStoreNo("S"); sub.setUserNo("buyer"); sub.setFulfillment("STORE_PICKUP");
        sub.setInventoryLifecycleVersion(3); sub.setStatus("WAIT_FULFILL"); sub.setVersion(0L);
        sub.setVerifyCode(absentCode?null:"123456"); when(subs.selectOne(any())).thenReturn(sub);
        var line=new OrdItem(); line.setSkuNo("SKU"); line.setQty(1); when(items.selectList(any())).thenReturn(List.of(line));
        var intent=new OrdCreateIntent(); fixtureIntent=intent; intent.setPayNo("O"); intent.setUserNo("buyer"); intent.setStatus("COMMITTED"); intent.setStockAuthority("INDUSTRY_INVENTORY_V2");
        intent.setStockNeedsJson("[{\"skuNo\":\"SKU\",\"qty\":1,\"storeNo\":\"S\","
                + "\"fulfillmentRef\":\"SUB\",\"lifecycleVersion\":3}]");
        when(intents.selectOne(any())).thenReturn(intent);
    }
    private static OrdIndustryOrderSource source() {
        var source=new OrdIndustryOrderSource(); source.setTenantNo("MAIN"); source.setEntityNo("E");
        source.setStoreNo("S"); source.setOrderNo("O"); source.setSubOrderNo("SUB"); source.setSourceSystem("FOOD"); source.setSourceType("CART");
        source.setSourceNo("C"); source.setSourceVersion(1L); source.setSourceHash("a".repeat(64));
        source.setBuyerNo("buyer"); source.setOrderMode("POSTPAY"); source.setStatus("ACCEPTED"); return source;
    }

    /** 非餐饮来源的到店服务单：分两次完成，最后一次触发核销完成；全程不碰库存 */
    @Test void registeredIndustryRecordsStoreServiceInStagesWithoutStock() {
        var service=service(); var ref=demo(); var progress=progress(service); wireJournal(false);
        var first=service.fulfill(serviceDone(0,"1"),"k1");
        assertThat(first.status()).isEqualTo("PARTIAL");
        assertThat(first.subOrderStatus()).isEqualTo("FULFILLING");
        assertThat(first.lines()).singleElement().satisfies(l ->
                assertThat(l.fulfilledQty()).isEqualByComparingTo("1"));
        verify(writer,never()).order(any(),any(),any(),anyString(),any(StatusNote.class),any());
        var second=service.fulfill(serviceDone(1,"2"),"k2");
        assertThat(second.status()).isEqualTo("VERIFIED");
        assertThat(second.subOrderStatus()).isEqualTo("COMPLETED");
        assertThat(second.pending()).isFalse();
        assertThat(progress.get()).isEqualByComparingTo("2");
        org.mockito.Mockito.verifyNoInteractions(inventory);
        assertThat(ref.source().sourceSystem()).isEqualTo("BEAUTY");
    }
    /** 不记库存的堂食单没有计划也能分次上菜，上完就完成；先付、后付一样，都不问库存 */
    @ParameterizedTest @ValueSource(strings={"PREPAY","POSTPAY"})
    void untrackedDineInOrderIsServedInRoundsWithoutStock(String mode) {
        var service=service(); untracked(mode); progress(service); wireJournal(false);
        assertThat(service.query(reference,"actor","k0").lines()).hasSize(1);
        assertThat(service.fulfill(served(0,"1"),"k1").status()).isEqualTo("PARTIAL");
        var last=service.fulfill(served(1,"2"),"k2");
        assertThat(last.status()).isEqualTo("VERIFIED");
        assertThat(last.subOrderStatus()).isEqualTo("COMPLETED");
        verifyNoInteractions(inventory);
    }
    /** 外送交给骑手只算送出，不算完成 */
    @Test void untrackedDeliveryIsShippedNotCompleted() {
        var service=service(); untracked("POSTPAY"); progress(service); wireJournal(false);
        fixtureSub.setFulfillment("MERCHANT_DELIVERY"); fixtureSub.setStatus("WAIT_FULFILL");
        var receipt=service.fulfill(new Fulfill(reference,"actor",0,"DELIVERY_HANDOVER","OP",null,null,"RIDER","REF",
                served(0,"2").lines()),"k");
        assertThat(receipt.status()).isEqualTo("HANDOVER_COMPLETE");
        verify(writer).order(any(),eq(OrderEvent.SHIP_BY_MERCHANT),any(),anyString(),any(StatusNote.class),any());
        verify(writer,never()).order(any(),eq(OrderEvent.VERIFIED),any(),anyString(),any(StatusNote.class),any());
    }
    @Test void untrackedPickupIsVerifiedByItsCodeAlone() {
        var service=service(); fixture(false); wireSuccessfulIssue(false); fixtureIntent.setStockNeedsJson("[]");
        assertCode(() -> service.verifyPickup(new VerifyPickup(reference,"actor",0,"999999"),"bad"),ErrorCode.CONFLICT);
        var receipt=service.verifyPickup(new VerifyPickup(reference,"actor",0,"123456"),"key");
        assertThat(receipt.status()).isEqualTo("VERIFIED");
        assertThat(receipt.inventoryState()).isNull();
        verifyNoInteractions(inventory);
    }
    /** 一单里一道记一道不记：取餐只出记库存的那道 */
    @Test void mixedPickupIssuesOnlyWhatWasReserved() {
        var service=service(); fixture(false); wireSuccessfulIssue(false);
        var beer=new OrdItem(); beer.setSkuNo("SKU"); beer.setQty(1);
        var noodle=new OrdItem(); noodle.setSkuNo("NOODLE"); noodle.setQty(1);
        when(items.selectList(any())).thenReturn(List.of(beer,noodle));
        assertThat(service.verifyPickup(new VerifyPickup(reference,"actor",0,"123456"),"key").status())
                .isEqualTo("VERIFIED");
        verify(inventory).issue(new InventoryReservationPort.Scope("MAIN","E","O"),"SUB");
    }
    /** 有清单的单，清单里没有的那道菜不记库存：照样记它上了几份，出库只出清单里的 */
    @Test void aDishLeftOutOfThePlanIsServedWithTheRest() {
        var service=service(); var source=untracked("POSTPAY"); var done=progress(service); wireJournal(false);
        var plans=mock(InventoryDemandPlanPort.class); var one=BigDecimal.ONE; var hash="e".repeat(64);
        var stock=new InventoryReservationPort.Scope("MAIN","E","O"); String beer="b".repeat(64);
        var branches=List.of(new Branch(beer,"SUB","S","FINISHED_SKU",one,"EA",List.of(new Leaf("L","BEER",one,"EA",hash))));
        var plan=new Plan(stock,"PLAN",InventoryDemandPlanFacts.hash(new Plan(stock,"PLAN",null,branches)),branches);
        var json=new ObjectMapper(); source.setDemandPlanNo("PLAN"); source.setDemandPlanHash(plan.planHash());
        source.setDemandPlanSnapshot(json.writeValueAsString(plan));
        source.setAllocationsJson(json.writeValueAsString(List.of(
                new Allocation("L1","f".repeat(64),10L,2,200,"CNY","h",new BigDecimal("2"),"EA"))));
        when(plans.query(stock)).thenReturn(new InventoryDemandPlanPort.Receipt(stock,"PLAN",plan.planHash(),
                "ACCEPTED_UNPAID",3,null,List.of()));
        service.stockOwnerRouter(router(plans));
        var receipt=service.fulfill(new Fulfill(reference,"actor",0,"DINE_IN","OP",plan.planHash(),null,null,null,
                served(0,"2").lines()),"k");
        assertThat(receipt.status()).isEqualTo("VERIFIED");
        assertThat(done.get()).isEqualByComparingTo("2");
        verify(plans,never()).issueTo(any(),anyString(),anyString(),anyString(),any());
    }
    private static IndustryStockOwnerRouter router(InventoryDemandPlanPort plans) {
        var router=mock(IndustryStockOwnerRouter.class); when(router.exact(any(),any(),anyInt())).thenReturn(plans);
        return router;
    }
    private static Fulfill served(long version,String cumulative) {
        return new Fulfill(new Reference(new Scope("MAIN","E","S"),new PricingSourceRef("FOOD","CART","C",1,null,null),
                "O","SUB"),"actor",version,"DINE_IN","OP",null,null,null,null,
                List.of(new ItemTarget(10L,"f".repeat(64),new BigDecimal(cumulative),"EA")));
    }
    /** 一张堂食单，2 份不记库存的菜；先付的已经付清 */
    private OrdIndustryOrderSource untracked(String mode) {
        demo(); boolean prepay="PREPAY".equals(mode); fixtureIntent.setStockNeedsJson("[]");
        var source=source(); source.setOrderMode(mode); source.setStatus(prepay?"BOUND":"ACCEPTED");
        when(sources.selectOne(any())).thenReturn(source);
        fixtureOrder.setStatus(prepay?"PAID":"WAIT_PAY"); fixtureOrder.setPaidAt(prepay?1L:null);
        fixtureSub.setFulfillment("DINE_IN"); fixtureSub.setInventoryLifecycleVersion(prepay?2:3);
        return source;
    }
    /** 退掉的份数不再要求做完：买 2 退 1，做完 1 份即完成 */
    @Test void refundedServiceQuantityIsNoLongerOwed() {
        var service=service(); demo(); progress(service); wireJournal(false); fixtureItem.setRefundedQty(1);
        var receipt=service.fulfill(serviceDone(0,"1"),"k");
        assertThat(receipt.status()).isEqualTo("VERIFIED");
        assertThat(receipt.subOrderStatus()).isEqualTo("COMPLETED");
    }
    /** 先做完、后退掉剩余份数：用同样的累计数再报一次就能收尾 */
    @Test void repeatingTheSameCumulativeAfterARefundCompletesTheOrder() {
        var service=service(); demo(); progress(service); wireJournal(false);
        assertThat(service.fulfill(serviceDone(0,"1"),"k1").status()).isEqualTo("PARTIAL");
        fixtureItem.setRefundedQty(1);
        assertThat(service.fulfill(serviceDone(1,"1"),"k2").status()).isEqualTo("VERIFIED");
    }
    /** 先付的菜退掉就不用再上：剩下的上完即完成；没付款的后付单退份数不影响该上几份 */
    @ParameterizedTest @CsvSource({"PREPAY,VERIFIED","POSTPAY,PARTIAL"})
    void refundedDishIsNoLongerOwedOncePaid(String mode,String status) {
        var service=service(); untracked(mode); progress(service); wireJournal(false); fixtureItem.setRefundedQty(1);
        assertThat(service.fulfill(served(0,"1"),"k").status()).isEqualTo(status);
    }
    /** 按重量卖的一份退掉，整份的重量都不用再上 */
    @Test void refundingAWeighedPortionDropsItsWholeWeight() {
        var service=service(); untracked("PREPAY"); wireJournal(false);
        fixtureItem.setQty(1); fixtureItem.setSaleQuantity(new BigDecimal("2.5")); fixtureItem.setRefundedQty(1);
        var fish=new OrdItem(); fish.setId(11L); fish.setQty(1); fish.setRefundedQty(0); fish.setQuantityUnit("EA");
        fish.setSaleQuantity(BigDecimal.ONE); fish.setSourceComponentRef("e".repeat(64));
        when(items.selectList(any())).thenReturn(List.of(fixtureItem,fish));
        var lines=mock(IndustryLineProgress.class);
        when(lines.of(any())).thenAnswer(i -> done(Long.valueOf(11).equals(((OrdItem)i.getArgument(0)).getId())
                ? BigDecimal.ONE : BigDecimal.ZERO));
        service.configurePartial(lines,mock(IndustryOrderAmendmentMapper.class),mock(ObjectProvider.class));
        var receipt=service.fulfill(new Fulfill(reference,"actor",0,"DINE_IN","OP",null,null,null,null,
                List.of(new ItemTarget(11L,"e".repeat(64),BigDecimal.ONE,"EA"))),"k");
        assertThat(receipt.status()).isEqualTo("VERIFIED");
    }
    /** 退的是已经上过的那份：分不出来，订单会提前完成，但后面几份照样能上，也不会再完成一次 */
    @Test void portionsLeftAfterReturningAServedOneCanStillBeServed() {
        var service=service(); untracked("PREPAY"); var done=progress(service); wireJournal(false);
        fixtureItem.setQty(3); fixtureItem.setSaleQuantity(new BigDecimal("3"));
        assertThat(service.fulfill(served(0,"1"),"k1").status()).isEqualTo("PARTIAL");
        fixtureItem.setRefundedQty(1);
        assertThat(service.fulfill(served(1,"2"),"k2").subOrderStatus()).isEqualTo("COMPLETED");
        assertThat(service.fulfill(served(1,"3"),"k3").status()).isEqualTo("VERIFIED");
        assertThat(done.get()).isEqualByComparingTo("3");
        verify(writer).order(any(),eq(OrderEvent.VERIFIED),any(),anyString(),any(StatusNote.class),any());
    }
    /** 服务单没有外部调用：做不成就整笔不留痕，不能留下未决记录把这一单以后的履约都挡住 */
    @Test void aFailedServiceRecordLeavesNothingPendingBehind() {
        var service=service(); demo(); var lines=mock(IndustryLineProgress.class);
        when(lines.of(any())).thenReturn(done(BigDecimal.ZERO));
        doThrow(new IllegalStateException("database")).when(lines).deliver(any(),any(),any(),any());
        service.configurePartial(lines,mock(IndustryOrderAmendmentMapper.class),mock(ObjectProvider.class));
        assertThatThrownBy(() -> service.fulfill(serviceDone(0,"1"),"k")).isInstanceOf(IllegalStateException.class);
        verify(journal,never()).insert(any(OrdFulfillment.class));
        verify(journal,never()).updateById(any(OrdFulfillment.class));
    }
    @Test void storeServiceQueryReportsProgressBeforeAnythingIsRecorded() {
        var service=service(); demo(); progress(service);
        var receipt=service.query(demoReference(),"actor","k");
        assertThat(receipt.status()).isEqualTo("NOT_STARTED");
        assertThat(receipt.lines()).singleElement().satisfies(l ->
                assertThat(l.fulfilledQty()).isEqualByComparingTo("0"));
    }
    @Test void storeServiceNeedsPaymentAndNeverAcceptsAStockPlanOrAnotherKind() {
        var service=service(); demo(); progress(service);
        fixtureOrder.setStatus("WAIT_PAY"); fixtureOrder.setPaidAt(null);
        assertCode(() -> service.fulfill(serviceDone(0,"1"),"k"),ErrorCode.CONFLICT);
        demo();
        var planned=serviceDone(0,"1");
        assertCode(() -> service.fulfill(new Fulfill(planned.reference(),"actor",0,"STORE_VERIFY","op",
                "a".repeat(64),null,null,null,planned.lines()),"k"),ErrorCode.BAD_REQUEST);
        fixtureSub.setFulfillment("DINE_IN");
        assertCode(() -> service.fulfill(serviceDone(0,"1"),"k"),ErrorCode.CONFLICT);
        verify(journal,never()).insert(any(OrdFulfillment.class));
    }
    @Test void undeclaredSourceCannotRecordFulfillment() {
        var service=service();
        for (var source : List.of(new PricingSourceRef("OTHER","WORK_ORDER","W1",1,null,null),
                new PricingSourceRef("BEAUTY","CART","W1",1,null,null),
                new PricingSourceRef("FOOD","CHECK","W1",1,null,null))) {
            var ref=new Reference(new Scope("MAIN","E","S"),source,"O","SUB");
            assertCode(() -> service.query(ref,"actor","k"),ErrorCode.BAD_REQUEST);
        }
        verify(sources,never()).selectOne(any());
    }
    private static void assertCode(ThrowingCallable call,ErrorCode code) {
        assertThatThrownBy(call).isInstanceOfSatisfying(BizException.class,
                e -> assertThat(e.errorCode()).isEqualTo(code));
    }
    private static Reference demoReference() {
        return new Reference(new Scope("MAIN","E","S"),IndustrySourceFixture.DEMO_SOURCE,"O","SUB");
    }
    private static Fulfill serviceDone(long version,String cumulative) {
        return new Fulfill(demoReference(),"actor",version,"STORE_VERIFY","WO1",null,null,null,null,
                List.of(new ItemTarget(10L,"f".repeat(64),new BigDecimal(cumulative),"EA")));
    }
    /** 一张已付清、买了 2 份服务的到店服务单 */
    private Reference demo() {
        fixture(true);
        var source=source(); source.setSourceSystem("BEAUTY"); source.setSourceType("WORK_ORDER");
        source.setSourceNo("W1"); source.setOrderMode("PREPAY"); source.setStatus("BOUND");
        when(sources.selectOne(any())).thenReturn(source);
        fixtureOrder=new OrdOrder(); fixtureOrder.setPayGroupNo("O"); fixtureOrder.setUserNo("buyer");
        fixtureOrder.setStatus("PAID"); fixtureOrder.setPaidAt(1L); when(orders.selectOne(any())).thenReturn(fixtureOrder);
        fixtureSub.setId(1L); fixtureSub.setFulfillment("STORE_VERIFY"); fixtureSub.setInventoryLifecycleVersion(2);
        fixtureSub.setStatus("FULFILLING");
        fixtureItem=new OrdItem(); fixtureItem.setId(10L); fixtureItem.setSkuNo("SKU"); fixtureItem.setQty(2);
        fixtureItem.setSaleQuantity(new BigDecimal("2")); fixtureItem.setQuantityUnit("EA");
        fixtureItem.setSourceComponentRef("f".repeat(64)); fixtureItem.setRefundedQty(0);
        when(items.selectList(any())).thenReturn(List.of(fixtureItem));
        return demoReference();
    }
    @SuppressWarnings("unchecked") private AtomicReference<BigDecimal> progress(IndustryFulfillmentServiceImpl service) {
        var lines=mock(IndustryLineProgress.class); var done=new AtomicReference<>(BigDecimal.ZERO);
        when(lines.of(any())).thenAnswer(i -> done(done.get()));
        doAnswer(i -> { done.set(i.getArgument(2)); return null; }).when(lines).deliver(any(),any(),any(),any());
        service.configurePartial(lines,mock(IndustryOrderAmendmentMapper.class),mock(ObjectProvider.class));
        when(subs.update(any(),any())).thenReturn(1);
        return done;
    }
    private static IndustryLineProgress.Progress done(BigDecimal quantity) {
        return new IndustryLineProgress.Progress(quantity,BigDecimal.ZERO);
    }
    private void wireJournal(boolean buyerConfirm) {
        fixtureSub.setRequireBuyerConfirm(buyerConfirm?1:0);
        var rows=new ArrayList<OrdFulfillment>(); var next=new AtomicReference<OrdFulfillment>();
        when(journal.selectOne(any())).thenAnswer(i -> next.get());
        when(journal.insert(any(OrdFulfillment.class))).thenAnswer(i -> {
            OrdFulfillment row=i.getArgument(0); row.setId(rows.size()+1L); rows.add(row);
            // 一次就记成终态的（服务单）不会再更新，下一个新键同样查不到
            next.set("PENDING".equals(row.getStatus())?row:null); return 1;
        });
        when(journal.updateById(any(OrdFulfillment.class))).thenAnswer(i -> {
            OrdFulfillment row=i.getArgument(0);
            // 每个操作键各查各的：这一次记完后，下一个新键查不到
            if (!"PENDING".equals(row.getStatus())) next.set(null);
            return 1;
        });
        doAnswer(i -> {
            OrdSubOrder sub=i.getArgument(0); OrderContext context=i.getArgument(5);
            sub.setStatus(context.requireBuyerConfirm()?"FULFILLING":"COMPLETED"); return null;
        }).when(writer).order(any(),any(),any(),anyString(),any(StatusNote.class),any());
    }
}
