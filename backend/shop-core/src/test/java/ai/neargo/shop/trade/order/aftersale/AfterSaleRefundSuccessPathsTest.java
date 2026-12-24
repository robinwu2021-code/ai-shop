package ai.neargo.shop.trade.order.aftersale;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.neargo.auth.store.SubjectKind;
import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.auth.Realm;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.event.OutboxEventBus;
import ai.neargo.shop.numbering.CoreMarketingDocumentNumbers;
import ai.neargo.shop.promotion.port.OrderBenefitPortImpl;
import ai.neargo.shop.spi.marketing.CouponPort;
import ai.neargo.shop.spi.settle.RefundDispatchResult;
import ai.neargo.shop.spi.settle.RefundDispatchResult.DispatchStatus;
import ai.neargo.shop.spi.trade.OrderEvents.AfterSaleRefunded;
import ai.neargo.shop.spi.trade.OrderLogAction;
import ai.neargo.shop.spi.trade.StatusNote;
import ai.neargo.shop.trade.entity.OrdAfterSale;
import ai.neargo.shop.trade.entity.OrdItem;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.order.entity.OrdRefundExecution;
import ai.neargo.shop.trade.order.machine.aftersale.AfterSaleContext;
import ai.neargo.shop.trade.order.machine.aftersale.AfterSaleEvent;
import ai.neargo.shop.trade.order.machine.order.OrderEvent;
import ai.neargo.shop.trade.order.mapper.AfterSaleMapper;
import ai.neargo.shop.trade.order.mapper.OrderItemMapper;
import ai.neargo.shop.trade.order.mapper.OrderPointsBindingMapper;
import ai.neargo.shop.trade.order.mapper.RefundExecutionMapper;
import ai.neargo.shop.trade.order.mapper.RefundLedgerMapper;
import ai.neargo.shop.trade.order.mapper.StatusCasMapper;
import ai.neargo.shop.trade.order.mapper.StoreOrderMapper;
import ai.neargo.shop.trade.order.points.OrderPointsClosureFlowService;
import ai.neargo.shop.trade.order.points.OrderPointsRefundCoordinator;
import ai.neargo.shop.trade.order.refund.model.LedgerResult;
import ai.neargo.shop.trade.order.refund.model.RefundLine;
import ai.neargo.shop.trade.order.refund.model.RefundPlan;
import ai.neargo.shop.trade.order.refund.model.RefundProgress;
import ai.neargo.shop.trade.order.refund.service.BasicRefundExecutionService;
import ai.neargo.shop.trade.order.refund.service.RefundExecutionService;
import ai.neargo.shop.trade.order.refund.service.RefundExecutionStore;
import ai.neargo.shop.trade.order.refund.service.RefundObligationService;
import ai.neargo.shop.trade.order.refund.service.impl.RefundResultServiceImpl;
import ai.neargo.shop.trade.order.statemachine.Actor;
import ai.neargo.shop.trade.order.transition.TradeStatusWriter;
import ai.neargo.shop.trade.service.impl.AfterSaleServiceImpl;
import ai.neargo.shop.trade.support.CounterOperator;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/**
 * 售后退款成功的几条路（TDD-售后退款走统一退款单 §1.4）结果要一样：售后转已退款、放开占位、全退完才转订单、只发一次到账事件。
 * 普通单两条（一次收尾、权益结清后再收尾），积分单两条（有现金、零现金）。
 */
class AfterSaleRefundSuccessPathsTest {
    private static final long PAID_AT = 1_700_000_000_000L;
    private static final long REFUNDED_AT = 1_700_000_100_000L;
    private static final RefundPlan PLAN = new RefundPlan("SO1", List.of(new RefundLine(7, 2, 2000)), 0);

    private final ObjectMapper json = JsonMapper.builder().build();
    private final Map<Class<?>, Object> parts = new HashMap<>();
    private final OrdAfterSale afterSale = new OrdAfterSale();
    private final OrdSubOrder order = new OrdSubOrder();
    private final OrdItem item = new OrdItem();
    private final OrdRefundExecution execution = new OrdRefundExecution();
    private final CouponPort coupons = mock(CouponPort.class);

    @BeforeEach
    void facts() {
        parts.put(ObjectMapper.class, json);
        when(part(PlatformTransactionManager.class).getTransaction(any()))
                .thenAnswer(call -> new SimpleTransactionStatus());

        afterSale.setAfterSaleNo("AS1");
        afterSale.setStoreOrderNo("SO1");
        afterSale.setPayGroupNo("PG1");
        afterSale.setUserNo("U1");
        afterSale.setType(OrdAfterSale.REFUND_ONLY);
        afterSale.setStatus(OrdAfterSale.REFUNDING);
        order.setStoreOrderNo("SO1");
        order.setPayGroupNo("PG1");
        order.setEntityNo("E1");
        order.setStoreNo("S1");
        order.setCurrency("TWD");
        order.setStatus(OrdSubOrder.WAIT_FULFILL);
        order.setPayAmount(2000L);
        order.setRefundedMinor(0L);
        order.setPaidAt(PAID_AT);
        item.setId(7L);
        item.setSkuNo("SKU-A");
        item.setQty(2);
        item.setShippedQty(0);
        item.setAmount(2000L);
        item.setPaidShareMinor(2000L);

        when(part(AfterSaleMapper.class).selectOne(any())).thenReturn(afterSale);
        when(part(AfterSaleMapper.class).updateById(any(OrdAfterSale.class))).thenReturn(1);
        when(part(StoreOrderMapper.class).selectOne(any())).thenReturn(order);
        when(part(OrderItemMapper.class).selectList(any())).thenReturn(List.of(item));
        when(part(RefundExecutionMapper.class).items("SO1")).thenReturn(List.of(item));
        when(part(StatusCasMapper.class).lockOrder("SO1")).thenReturn(order);
        when(part(StatusCasMapper.class).openAfterSaleNo("SO1")).thenReturn("AS1");

        execution.setExecutionNo("RF-AS1");
        execution.setAfterSaleNo("AS1");
        execution.setSubOrderNo("SO1");
        execution.setPhase(OrdRefundExecution.CASH);
        execution.setStatus(OrdRefundExecution.PROCESSING);
        execution.setAmountMinor(2000L);
        execution.setClosureVersion(1);
        when(part(RefundExecutionStore.class).read("RF-AS1")).thenReturn(execution);
        when(part(RefundExecutionStore.class).lock("RF-AS1")).thenReturn(execution);
    }

    @Test
    void ordinaryRefundClosesInOneStep() {
        ordinary(PLAN, 2000);

        assertClosed(AfterSaleEvent.REFUND_SUCCEEDED, 2000, true);
        assertEquals("PR1", afterSale.getRefundPaymentNo());
        assertEquals(REFUNDED_AT, afterSale.getRefundedAt());
        assertEquals(Boolean.TRUE, afterSale.getSplitReversed());
    }

    /** 只退一件：售后照样转已退款，订单不动 */
    @Test
    void partialOrdinaryRefundLeavesTheOrderAlone() {
        ordinary(new RefundPlan("SO1", List.of(new RefundLine(7, 1, 1000)), 0), 1000);

        assertClosed(AfterSaleEvent.REFUND_SUCCEEDED, 1000, false);
    }

    /** 权益要先结清的：钱到账那一步只记已退，不转状态、不发事件；结清之后才收尾 */
    @Test
    void versionedOrdinaryRefundClosesOnlyAfterBenefitsSettle() {
        execution.setClosureVersion(2);
        execution.setClosureStatus("PENDING");
        ordinary(PLAN, 2000);
        verify(part(TradeStatusWriter.class), never()).afterSale(any(), any(), any(), any(), any(), any());
        verify(part(OutboxEventBus.class), never()).publish(any());

        item.setRefundedQty(2);
        order.setRefundedMinor(2000L);
        when(part(RefundObligationService.class).settled("RF-AS1")).thenReturn(true);
        build(RefundResultServiceImpl.class).closePending("RF-AS1");

        assertClosed(AfterSaleEvent.REFUND_SUCCEEDED, 2000, true);
        assertEquals("DONE", execution.getClosureStatus());
    }

    /** 售后单别人改过了：整笔收尾回滚，不能只发事件 */
    @Test
    void staleAfterSaleRollsTheClosingBack() {
        when(part(AfterSaleMapper.class).updateById(any(OrdAfterSale.class))).thenReturn(0);

        var refused = assertThrows(BizException.class, () -> ordinary(PLAN, 2000));

        assertEquals(ErrorCode.CONFLICT, refused.errorCode());
        verify(part(OutboxEventBus.class), never()).publish(any());
    }

    @Test
    void pointsRefundWithCashClosesTheSameWay() throws Exception {
        points(2000, "PAY1");

        assertClosed(AfterSaleEvent.REFUND_SUCCEEDED, 2000, true);
        assertEquals("PAY1", afterSale.getRefundPaymentNo());
        assertNotNull(afterSale.getRefundedAt());
        assertEquals(Boolean.TRUE, afterSale.getSplitReversed());
    }

    @Test
    void pointsRefundWithoutCashClosesAsBenefitsSettled() throws Exception {
        points(0, null);

        assertClosed(AfterSaleEvent.BENEFITS_SETTLED, 0, true);
    }

    /** 积分单的订单已经不在可退完的状态（例如已取消）：跳过转订单，售后照样收尾 */
    @Test
    void pointsRefundSkipsAnOrderThatCannotBeRefunded() throws Exception {
        order.setStatus(OrdSubOrder.CANCELLED);
        points(2000, "PAY1");

        verify(part(TradeStatusWriter.class), never()).order(any(), any(), any(), any(), any(), any());
        assertTrue(published().full());
    }

    /** 合并付款里每张单都退完或取消了才退券，按支付单号退一次；还有没退的就不退 */
    @Test
    void pointsRefundReturnsTheCouponOnceTheWholePaymentIsClosed() throws Exception {
        var refunded = new OrdSubOrder();
        refunded.setStatus(OrdSubOrder.REFUNDED);
        var sibling = new OrdSubOrder();
        sibling.setStatus(OrdSubOrder.WAIT_FULFILL);
        when(part(StoreOrderMapper.class).selectList(any())).thenReturn(List.of(refunded, sibling));
        points(2000, "PAY1");
        verify(coupons, never()).release(any());

        sibling.setStatus(OrdSubOrder.CANCELLED);
        afterSale.setStatus(OrdAfterSale.REFUNDING);
        points(2000, "PAY1");
        verify(coupons, times(1)).release("PG1");
    }

    /** 由统一退款单执行的售后：卡单续跑任务碰到它，不能再建一份旧的退款执行 */
    @Test
    void aRefundOwnedByTheStoreRefundIsNeverStartedTheOldWay() {
        afterSale.setSourceSystem("MANUAL");
        var unified = mock(AfterSaleStoreRefunds.class);
        var basic = mock(BasicRefundExecutionService.class);
        var service = build(AfterSaleServiceImpl.class);
        service.setDocumentNumbers(mock(CoreMarketingDocumentNumbers.class, call -> call.getArguments().length > 3
                ? call.getArgument(3) : null));
        ReflectionTestUtils.setField(service, "basicRefunds", basic);
        when(part(OrderPointsBindingMapper.class).binding("SO1")).thenReturn(null);
        service.setStoreRefunds(unified, null);

        service.resumeRefund("AS1", "OP1");
        verify(basic).prepare(eq("AS1"), any());

        when(unified.owns("AS1")).thenReturn(true);
        service.resumeRefund("AS1", "OP1");
        verify(basic, times(1)).prepare(any(), any());
    }

    /** 商家决定的带上点按钮的员工，现金由他退；买家自己触发的没有店员在场 */
    @Test
    void onlyAStaffDecisionNamesWhoHandsBackTheCash() {
        var unified = mock(AfterSaleStoreRefunds.class);
        when(unified.takes(any())).thenReturn(true);
        when(unified.accept(any(), any(), any())).thenReturn(true);
        var service = build(AfterSaleServiceImpl.class);
        service.setDocumentNumbers(mock(CoreMarketingDocumentNumbers.class, call -> call.getArguments().length > 3
                ? call.getArgument(3) : null));
        ReflectionTestUtils.setField(service, "basicRefunds", mock(BasicRefundExecutionService.class));
        when(part(OrderPointsBindingMapper.class).binding("SO1")).thenReturn(null);
        service.setStoreRefunds(unified, new CounterOperator((entity, principal, staff) ->
                staff ? principal : "SF-OWNER"));
        var user = new LoginUser(Realm.MERCHANT, SubjectKind.MCH, "STAFF1", "店员", List.of(), List.of(), "MAIN", null);
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(user, null, List.of()));
        try {
            ReflectionTestUtils.invokeMethod(service, "doRefund", afterSale, OrderLogAction.REFUND_APPROVED.note(),
                    AfterSaleEvent.APPROVE, Actor.MERCHANT, "M1");
            verify(unified).accept(afterSale, "M1", "STAFF1");
            // 店主的会话是登录号，记的仍是他的员工号，与他开的班对得上
            var owner = new LoginUser(Realm.MERCHANT, SubjectKind.USR, "MLG1", "店主", List.of(), List.of(), "MAIN", null);
            SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(owner, null, List.of()));
            ReflectionTestUtils.invokeMethod(service, "doRefund", afterSale, OrderLogAction.REFUND_APPROVED.note(),
                    AfterSaleEvent.APPROVE, Actor.MERCHANT, "M1");
            verify(unified).accept(afterSale, "M1", "SF-OWNER");
            ReflectionTestUtils.invokeMethod(service, "doRefund", afterSale, OrderLogAction.REFUND_STARTED_UNPREPARED.note(),
                    AfterSaleEvent.PREPARATION_NOT_STARTED_REFUND, Actor.BUYER, "U1");
            verify(unified).accept(afterSale, "U1", null);
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    private void ordinary(RefundPlan plan, long amount) {
        execution.setPlanJson(json.writeValueAsString(plan));
        execution.setAmountMinor(amount);
        when(part(RefundLedgerMapper.class).addItemRefund(anyLong(), anyInt(), anyLong())).thenReturn(1);
        when(part(RefundLedgerMapper.class).addSubRefund("SO1", amount)).thenReturn(1);
        when(part(RefundLedgerMapper.class).subRefundedAndPay("SO1"))
                .thenReturn(Map.of("refunded", amount, "pay", 2000L));
        build(RefundResultServiceImpl.class).apply(new RefundDispatchResult("RF-AS1", "PR1", DispatchStatus.SUCCEEDED,
                null, false, REFUNDED_AT));
    }

    private void points(long cash, String paymentNo) throws Exception {
        var executions = part(RefundExecutionService.class);
        when(executions.commit("AS1")).thenReturn(new LedgerResult(RefundProgress.FULL, 2000));
        var service = build(AfterSaleServiceImpl.class);
        service.setDocumentNumbers(mock(CoreMarketingDocumentNumbers.class, call -> call.getArguments().length > 3
                ? call.getArgument(3) : null));
        service.setPointsRefundIntegration(null, null, part(OrderPointsRefundCoordinator.class), null);
        service.setBenefits(new OrderBenefitPortImpl(null, coupons, null, null));
        service.setPointsClosure(part(OrderPointsClosureFlowService.class));
        // 前面与积分、收银的往来不在这里看，直接从收尾这一步进
        ReflectionTestUtils.invokeMethod(service, "finishPointsRefund", "AS1", PLAN, cash, paymentNo);
    }

    private void assertClosed(AfterSaleEvent event, long cash, boolean full) {
        var writer = part(TradeStatusWriter.class);
        var context = ArgumentCaptor.forClass(AfterSaleContext.class);
        verify(writer).afterSale(eq(afterSale), eq(event), eq(Actor.SYSTEM), isNull(), any(StatusNote.class),
                context.capture());
        assertEquals(cash, context.getValue().refundProof.cashMinor());
        assertEquals(cash > 0, context.getValue().refundProof.cashConfirmed());
        verify(part(AfterSaleSlots.class)).releaseIfDone(afterSale);
        verify(writer, full ? times(1) : never()).order(eq(order), eq(OrderEvent.FULLY_REFUNDED),
                eq(Actor.SYSTEM), isNull(), any(StatusNote.class), any());
        assertEquals(new AfterSaleRefunded("AS1", "SO1", "U1", cash, "E1", "S1", full, "TWD", 2000L, PAID_AT),
                published());
    }

    private AfterSaleRefunded published() {
        var event = ArgumentCaptor.forClass(AfterSaleRefunded.class);
        verify(part(OutboxEventBus.class)).publish(event.capture());
        return event.getValue();
    }

    private <T> T part(Class<T> type) {
        var known = parts.get(type);
        if (known == null) {
            // 收尾那一处用真的，它也只看这套替身
            known = type == AfterSaleRefundCompletion.class ? build(type) : mock(type);
            parts.put(type, known);
        }
        return type.cast(known);
    }

    /** 两个服务共用同一套替身 */
    private <T> T build(Class<T> type) {
        var constructor = type.getConstructors()[0];
        try {
            return type.cast(constructor.newInstance(Arrays.stream(constructor.getParameterTypes())
                    .map(this::part).toArray()));
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }
}
