package ai.neargo.shop.food.scenario;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.event.outbox.OutboxPublisher;
import ai.neargo.shop.food.dto.KitchenContracts.HandoverLine;
import ai.neargo.shop.food.dto.KitchenContracts.HandoverReq;
import ai.neargo.shop.food.dto.KitchenContracts.HandoverVO;
import ai.neargo.shop.food.dto.KitchenContracts.CustodyReceiptVO;
import ai.neargo.shop.food.dto.KitchenContracts.PackingReq;
import ai.neargo.shop.food.dto.KitchenContracts.TaskActionReq;
import ai.neargo.shop.food.entity.FnbCoreLineAllocation;
import ai.neargo.shop.food.entity.FnbCoreOrderBinding;
import ai.neargo.shop.food.entity.FnbKitchenTask;
import ai.neargo.shop.food.entity.FnbKitchenTicket;
import ai.neargo.shop.food.entity.FnbOrderBatch;
import ai.neargo.shop.food.entity.FnbOrderLine;
import ai.neargo.shop.food.entity.FnbKitchenEvent;
import ai.neargo.shop.food.mapper.FoodMappers.CheckMapper;
import ai.neargo.shop.food.mapper.FoodMappers.ConfigRevisionMapper;
import ai.neargo.shop.food.mapper.FoodMappers.CoreLineAllocationMapper;
import ai.neargo.shop.food.mapper.FoodMappers.CoreOrderBindingMapper;
import ai.neargo.shop.food.mapper.FoodMappers.CourseMapper;
import ai.neargo.shop.food.mapper.FoodMappers.KitchenTaskMapper;
import ai.neargo.shop.food.mapper.FoodMappers.KitchenTicketMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OrderBatchMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OrderComponentMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OrderLineMapper;
import ai.neargo.shop.food.mapper.FoodMappers.KitchenEventMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OperationReceiptMapper;
import ai.neargo.shop.food.service.impl.KitchenTaskServiceImpl;
import ai.neargo.shop.food.service.support.HandoverReports;
import ai.neargo.shop.spi.idempotency.RequestIdempotencyPort;
import ai.neargo.shop.spi.trade.IndustryFulfillmentPort;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import java.math.BigDecimal;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.SimpleTransactionStatus;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** In-memory control-flow coverage; transaction rollback and database races need the native integration phase. */
class KitchenCustodyServiceTest {
    private final OrderBatchMapper batches=mock(OrderBatchMapper.class);
    private final OrderLineMapper lines=mock(OrderLineMapper.class);
    private final KitchenTicketMapper tickets=mock(KitchenTicketMapper.class);
    private final ai.neargo.shop.food.mapper.FoodMappers.ReturnItemMapper returnItems=
            mock(ai.neargo.shop.food.mapper.FoodMappers.ReturnItemMapper.class);
    private final KitchenTaskMapper tasks=mock(KitchenTaskMapper.class);
    private final KitchenEventMapper events=mock(KitchenEventMapper.class);
    private final CoreOrderBindingMapper bindings=mock(CoreOrderBindingMapper.class);
    private final CoreLineAllocationMapper allocations=mock(CoreLineAllocationMapper.class);
    private final RequestIdempotencyPort idem=mock(RequestIdempotencyPort.class);
    private final PlatformTransactionManager manager=mock(PlatformTransactionManager.class);
    private final List<FnbKitchenEvent> facts=new ArrayList<>();
    private final FnbKitchenTask task=new FnbKitchenTask();
    private KitchenTaskServiceImpl service;

    @BeforeEach void setup() {
        var assistant=new MapperBuilderAssistant(new MybatisConfiguration(),"custody-test");
        assistant.setCurrentNamespace("custody-test");
        TableInfoHelper.initTableInfo(assistant,FnbKitchenEvent.class);
        when(manager.getTransaction(any(TransactionDefinition.class))).thenReturn(new SimpleTransactionStatus());
        when(idem.execute(anyString(),anyString(),anyString(),anyString(),any(),any()))
                .thenAnswer(i -> ((Supplier<?>)i.getArgument(5)).get());
        var batch=new FnbOrderBatch(); batch.setEntityNo("E"); batch.setStoreNo("S"); batch.setBatchNo("B");
        batch.setStatus("ACCEPTED"); batch.setFulfillment("DELIVERY"); batch.setFrozenRequest("{}");
        when(batches.selectOne(any())).thenReturn(batch);
        var binding=new FnbCoreOrderBinding(); binding.setPaymentRootNo("ROOT"); binding.setStoreOrderNo("STORE_ORDER");
        when(bindings.selectOne(any())).thenReturn(binding);
        var line=new FnbOrderLine(); line.setFoodLineNo("L"); line.setQty(new BigDecimal("3"));
        line.setBatchNo("B"); line.setSourceLineRef("ORIGINAL_LINE");
        when(lines.selectList(any())).thenReturn(List.of(line)); when(lines.selectOne(any())).thenReturn(line);
        var allocation=new FnbCoreLineAllocation(); allocation.setAllocationNo("ALLOC"); allocation.setOrderItemId(7L);
        allocation.setQty(new BigDecimal("3")); allocation.setUnit("EA");
        allocation.setCoreSnapshotHash("original-hash");
        when(allocations.selectList(any())).thenReturn(List.of(allocation));
        var ticket=new FnbKitchenTicket(); ticket.setTicketNo("T"); ticket.setBatchNo("B"); ticket.setKind("MAKE");
        when(tickets.selectOne(any())).thenReturn(ticket); when(tickets.selectList(any())).thenReturn(List.of(ticket));
        when(tickets.updateById(any(FnbKitchenTicket.class))).thenReturn(1);
        task.setEntityNo("E"); task.setTaskNo("TASK"); task.setTicketNo("T"); task.setFoodLineNo("L");
        task.setTaskRole("PACK"); task.setStationNo("PACKING"); task.setRouteVersion(5L); task.setVersion(0L);
        task.setQty(new BigDecimal("3")); task.setMakingQty(new BigDecimal("3"));
        task.setReadyQty(new BigDecimal("3")); task.setServedQty(BigDecimal.ZERO); task.setVoidQty(BigDecimal.ZERO);
        task.setStatus("READY"); when(tasks.selectOne(any())).thenReturn(task);
        when(tasks.selectList(any())).thenReturn(List.of(task));
        when(tasks.updateById(any(FnbKitchenTask.class))).thenReturn(1);
        when(events.selectList(any())).thenAnswer(i -> {
            LambdaQueryWrapper<FnbKitchenEvent> query=i.getArgument(0); String sql=query.getSqlSegment();
            var values=query.getParamNameValuePairs().values();
            return facts.stream().filter(e -> values.contains(e.getTaskNo()))
                    .filter(e -> !sql.contains("event_type") || values.contains(e.getAction()))
                    .filter(e -> !sql.contains("custody_snapshot") || e.getCustodySnapshot()!=null).toList();
        });
        when(events.insert(any(FnbKitchenEvent.class))).thenAnswer(i -> {
            FnbKitchenEvent fact=i.getArgument(0); fact.setId((long)facts.size()+1); facts.add(fact); return 1;
        });
        when(events.updateById(any(FnbKitchenEvent.class))).thenReturn(1);
        service=new KitchenTaskServiceImpl(batches,lines,mock(OrderComponentMapper.class),
                mock(ConfigRevisionMapper.class),
                tickets,tasks,events,mock(CourseMapper.class),mock(CheckMapper.class),returnItems,idem,new ObjectMapper(),manager,
                mock(OutboxPublisher.class),bindings,allocations);
        reportTo(null);
    }

    private void reportTo(IndustryFulfillmentPort owner) {
        service.handoverReports(new HandoverReports(batches,lines,returnItems,mock(OperationReceiptMapper.class),
                new ObjectMapper(),() -> owner,() -> service,Clock.systemUTC()));
    }

    @Test void requiresPackingBeforeAnyRiderHandover() {
        assertThatThrownBy(() -> handover("1","hand-1")).isInstanceOf(BizException.class);
        assertThat(task.getServedQty()).isZero(); assertThat(facts).isEmpty();
    }

    @Test void partialPackingAndRiderCustodyPreserveOriginalScopeAndNeverClaimCoreCompletion() {
        var packed=pack("2","pack-1"); assertThat(packed.complete()).isFalse();
        var handed=handover("1","hand-1");
        assertThat(handed.status()).isEqualTo("PARTIAL_LOCAL_HANDOVER_RECORDED");
        assertThat(handed.deliveryPending()).isTrue(); assertThat(handed.coreDeliveryRef()).isNull();
        assertThat(task.getServedQty()).isEqualByComparingTo("1");
        assertThat(facts).noneMatch(e -> "HANDOVER".equals(e.getAction()));
        var receipt=service.custodyReceipts("E","S","B").stream()
                .filter(r -> r.action().equals("CUSTODY_HANDOVER")).findFirst().orElseThrow();
        assertThat(receipt.recipientNo()).isEqualTo("RIDER"); assertThat(receipt.recipientRef()).isEqualTo("JOB");
        assertThat(receipt.orderNo()).isEqualTo("ROOT"); assertThat(receipt.storeOrderNo()).isEqualTo("STORE_ORDER");
        assertThat(receipt.sources().getFirst().originalLines().getFirst().orderItemId()).isEqualTo(7L);
        assertThat(receipt.sources().getFirst().tasks().getFirst().routeVersion()).isEqualTo(5L);
        assertThat(receipt.coreDeliveryPending()).isTrue();
        assertThat(receipt.lines().getFirst().qty()).isEqualByComparingTo("1");
    }

    @Test void rejectsHandingMoreThanPackedAndAllowsRemainingQuantityLater() {
        pack("1","pack-1"); handover("1","hand-1");
        assertThatThrownBy(() -> handover("1","hand-2")).isInstanceOf(BizException.class);
        pack("2","pack-2"); assertThat(handover("2","hand-3").status()).isEqualTo("LOCAL_HANDOVER_RECORDED");
        assertThat(task.getServedQty()).isEqualByComparingTo("3");
        assertThat(facts.stream().filter(e -> "HANDOVER".equals(e.getAction())).toList())
                .singleElement().satisfies(e -> assertThat(e.getQty()).isEqualByComparingTo("3"));
        assertThatThrownBy(() -> handover("1","hand-4")).isInstanceOf(BizException.class);
    }

    /** 整单交接后厨房不能再动，只有客人退回来的菜还能记报损 */
    @Test void wholeHandoverStillAllowsReturnDisposalButNothingElse() {
        pack("3","pack-1"); handover("3","hand-1");
        assertThat(facts).anyMatch(e -> "HANDOVER".equals(e.getAction()));
        service.returnAct("E","S","A","TASK",new TaskActionReq(task.getVersion(),"RETURN_DISPOSE",BigDecimal.ONE,
                "spoiled"),"return-1");
        assertThat(facts).anyMatch(e -> "RETURN_LOSS".equals(e.getAction()) && BigDecimal.ONE.compareTo(e.getQty())==0);
        for (String action : List.of("VOID","LOSS","SERVE"))
            assertThatThrownBy(() -> service.act("E","S","A","TASK",new TaskActionReq(task.getVersion(),action,
                    BigDecimal.ONE,"after handover"),"after-"+action)).isInstanceOf(BizException.class);
    }

    @Test void netCancelledCompleteCustodyNeverProducesOriginalWholePickupEvidence() {
        when(returnItems.cancelledMainQty("E","L")).thenReturn(BigDecimal.ONE);
        task.setVoidQty(BigDecimal.ONE); task.setReadyQty(new BigDecimal("2"));
        pack("2","pack-1"); handover("2","hand-1");
        assertThat(facts).noneMatch(e -> "HANDOVER".equals(e.getAction()));
    }

    @Test void packedQuantityCannotExceedActualReadyOutput() {
        task.setReadyQty(BigDecimal.ONE);
        assertThatThrownBy(() -> pack("2","pack-1")).isInstanceOf(BizException.class);
        assertThat(facts).isEmpty();
    }

    @Test void deliveryRequiresAnIdentifiedRecipientAndDeliveryReference() {
        assertThatThrownBy(() -> service.handover("E","S","A","B",new HandoverReq("DELIVERY",
                List.of(new HandoverLine("L",BigDecimal.ONE)),"handover"),"key"))
                .isInstanceOf(BizException.class);
    }

    @Test void postpayDineInWithoutARetailOrderHandsOverWithEmptyOrderScope() {
        var batch=new FnbOrderBatch(); batch.setEntityNo("E"); batch.setStoreNo("S"); batch.setBatchNo("B");
        batch.setStatus("ACCEPTED"); batch.setFulfillment("DINE_IN"); batch.setPayMode("POSTPAY");
        batch.setCheckNo("CHECK"); batch.setFrozenRequest("{}");
        when(batches.selectOne(any())).thenReturn(batch);
        when(bindings.selectOne(any())).thenReturn(null); when(bindings.selectCount(any())).thenReturn(0L);
        when(allocations.selectList(any())).thenReturn(List.of());
        serve("serve-1");
        var receipt=service.custodyReceipts("E","S","B").getFirst();
        assertThat(receipt.orderNo()).isNull(); assertThat(receipt.bindingNo()).isNull();
        assertThat(receipt.sources().getFirst().originalLines()).isEmpty();
        // 没有零售订单，就没有要回报给零售的履约
        assertThat(receipt.coreDeliveryPending()).isFalse();
        assertThat(task.getServedQty()).isEqualByComparingTo("1");
        // 曾经有过对应关系（哪怕已不是绑定状态）的批次不算
        when(bindings.selectCount(any())).thenReturn(1L);
        assertThatThrownBy(() -> serve("serve-2")).isInstanceOf(BizException.class);
    }

    /** 点的菜都不用原料、不占库存：没有用料清单，零售那张单也要收到上菜回报 */
    @Test void orderWithoutAPlanIsStillReportedToRetail() {
        var batch=new FnbOrderBatch(); batch.setEntityNo("E"); batch.setStoreNo("S"); batch.setBatchNo("B");
        batch.setStatus("ACCEPTED"); batch.setFulfillment("DINE_IN"); batch.setPayMode("PREPAY");
        batch.setCartNo("CART"); batch.setCartVersion(1L); batch.setFrozenRequest("{}");
        when(batches.selectOne(any())).thenReturn(batch);
        var binding=new FnbCoreOrderBinding(); binding.setBindingNo("BIND"); binding.setPaymentRootNo("ROOT");
        binding.setStoreOrderNo("STORE_ORDER");
        when(bindings.selectOne(any())).thenReturn(binding);
        var owner=mock(IndustryFulfillmentPort.class);
        when(owner.query(any(),any(),any())).thenReturn(
                retail(null,"NOT_STARTED",3L));
        when(owner.fulfill(any(),any())).thenReturn(
                retail("FUL","PARTIAL",4L));
        reportTo(owner);
        assertThat(serve("serve-1").deliveryPending()).isFalse();
        var sent=ArgumentCaptor.forClass(IndustryFulfillmentPort.Fulfill.class);
        verify(owner).fulfill(sent.capture(),any());
        assertThat(sent.getValue().planHash()).isNull();
        assertThat(sent.getValue().reference().orderNo()).isEqualTo("ROOT");
    }

    @Test void deniesUnboundOriginalScopeAndUnownedBatch() {
        when(bindings.selectOne(any())).thenReturn(null);
        assertThatThrownBy(() -> pack("1","pack-1")).isInstanceOf(BizException.class);
        when(batches.selectOne(any())).thenReturn(null);
        assertThatThrownBy(() -> service.custodyReceipts("E","OTHER","B")).isInstanceOf(BizException.class);
    }

    @Test void rejectsDuplicateLinesAndForeignLineBeforeWritingPhysicalEvidence() {
        assertThatThrownBy(() -> service.confirmPacking("E","S","A","B",new PackingReq(List.of(
                new HandoverLine("L",BigDecimal.ONE),new HandoverLine("L",BigDecimal.ONE)),"checked"),"key"))
                .isInstanceOf(BizException.class);
        assertThatThrownBy(() -> service.confirmPacking("E","S","A","B",new PackingReq(List.of(
                new HandoverLine("OTHER",BigDecimal.ONE)),"checked"),"key-2"))
                .isInstanceOf(BizException.class);
        assertThat(facts).isEmpty();
    }

    @Test void refusesPackingWithoutOriginalCoreLineMapping() {
        when(allocations.selectList(any())).thenReturn(List.of());
        assertThatThrownBy(() -> pack("1","pack-1")).isInstanceOf(BizException.class);
        assertThat(facts).isEmpty();
    }

    @Test void oldWholeHandoverReceiptCannotBeReusedForPartialCustody() {
        var legacy=new FnbKitchenEvent(); legacy.setTaskNo("TASK"); legacy.setAction("HANDOVER");
        legacy.setQty(new BigDecimal("3")); facts.add(legacy);
        assertThatThrownBy(() -> pack("1","pack-1")).isInstanceOf(BizException.class);
    }

    private static IndustryFulfillmentPort.Receipt retail(String number,String status,long version) {
        return new IndustryFulfillmentPort.Receipt(number,null,status,"WAIT_FULFILL",false,false,null,null,0,version);
    }
    private CustodyReceiptVO pack(String qty,String key) {
        return service.confirmPacking("E","S","A","B",new PackingReq(
                List.of(new HandoverLine("L",new BigDecimal(qty))),"checked"),key);
    }
    private HandoverVO serve(String key) {
        return service.handover("E","S","A","B",new HandoverReq("DINE_IN",
                List.of(new HandoverLine("L",new BigDecimal("1"))),"handover",null,null),key);
    }
    private HandoverVO handover(String qty,String key) {
        return service.handover("E","S","A","B",new HandoverReq("DELIVERY",
                List.of(new HandoverLine("L",new BigDecimal(qty))),"handover","RIDER","JOB"),key);
    }
}
