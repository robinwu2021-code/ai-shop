package ai.neargo.shop.trade;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.product.StockPort;
import ai.neargo.shop.trade.entity.OrdAfterSale;
import ai.neargo.shop.trade.entity.OrdItem;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.order.mapper.AfterSaleMapper;
import ai.neargo.shop.trade.order.mapper.StoreOrderMapper;
import ai.neargo.shop.trade.order.mapper.OrderItemMapper;
import ai.neargo.shop.trade.order.points.OrderPointsClosureFlowService;
import ai.neargo.shop.trade.order.points.OrderPointsRefundCoordinator;
import ai.neargo.shop.trade.order.refund.model.LedgerResult;
import ai.neargo.shop.trade.order.refund.model.RefundLine;
import ai.neargo.shop.trade.order.refund.model.RefundPlan;
import ai.neargo.shop.trade.order.refund.service.RefundExecutionService;
import ai.neargo.shop.trade.service.impl.AfterSaleServiceImpl;
import ai.neargo.shop.numbering.CoreMarketingDocumentNumbers;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

/** 积分单退款收尾时库存还不回去（TDD-退款后归还补全 §2.8）：钱已经退了，退款照常完成，之后能补且只补一次。 */
class PointsRefundStockFailureTest {
    private static final RefundPlan PLAN = new RefundPlan("SO1", List.of(new RefundLine(7, 2, 2000)), 0);

    private final Map<Class<?>, Object> parts = new HashMap<>();
    private final OrderPointsRefundCoordinator source = mock(OrderPointsRefundCoordinator.class);
    private final OrdAfterSale afterSale = new OrdAfterSale();
    private AfterSaleServiceImpl service;
    private StockPort stock;

    @BeforeEach
    void wire() throws Exception {
        var constructor = AfterSaleServiceImpl.class.getConstructors()[0];
        service = (AfterSaleServiceImpl) constructor.newInstance(Arrays.stream(constructor.getParameterTypes())
                .map(type -> parts.computeIfAbsent(type, part -> mock(part))).toArray());
        stock = part(StockPort.class);
        when(part(PlatformTransactionManager.class).getTransaction(any())).thenAnswer(call -> new SimpleTransactionStatus());
        // 单据号只是回填展示用，原样交回读到的那一行
        service.setDocumentNumbers(mock(CoreMarketingDocumentNumbers.class, call -> call.getArguments().length > 3
                ? call.getArgument(3) : null));
        service.setPointsRefundIntegration(null, null, source, null);
        service.setPointsClosure(mock(OrderPointsClosureFlowService.class));

        afterSale.setAfterSaleNo("AS1");
        afterSale.setStoreOrderNo("SO1");
        afterSale.setPayGroupNo("PG1");
        afterSale.setType(OrdAfterSale.RETURN_REFUND);
        afterSale.setStatus(OrdAfterSale.REFUNDING);
        var order = new OrdSubOrder();
        order.setStoreOrderNo("SO1");
        order.setPayGroupNo("PG1");
        order.setStoreNo("S1");
        var item = new OrdItem();
        item.setId(7L);
        item.setSkuNo("SKU-A");
        when(part(AfterSaleMapper.class).selectOne(any())).thenReturn(afterSale);
        when(part(AfterSaleMapper.class).updateById(any(OrdAfterSale.class))).thenReturn(1);
        when(part(StoreOrderMapper.class).selectOne(any())).thenReturn(order);
        when(part(OrderItemMapper.class).selectList(any())).thenReturn(List.of(item));
        when(part(RefundExecutionService.class).commit("AS1")).thenReturn(mock(LedgerResult.class));
        when(part(RefundExecutionService.class).inspect("AS1")).thenReturn(new RefundExecutionService.Execution(
                new RefundExecutionService.Preparation("AS1", "SO1", "h", "COMMITTED", 2000), PLAN, null));
    }

    @Test
    void refundCompletesAndTheStockIsMadeUpOnceLater() {
        stockAnswers(BizException.of(ErrorCode.CONFLICT));
        finish();
        verify(source).commit("AS1");
        assertEquals(null, afterSale.getStockRestored(), "没还回去就不能记成已归还");

        afterSale.setStatus(OrdAfterSale.REFUNDED);
        doReturn(StockPort.RestoreResult.COMPLETED).when(stock).restoreOriginal(anyString(), anyString(), anyString(), any());
        assertEquals(StockPort.RestoreResult.COMPLETED, service.reconcileReturnedStock("AS1"));
        assertEquals(StockPort.RestoreResult.COMPLETED, service.reconcileReturnedStock("AS1"));
        assertEquals(1, afterSale.getStockRestored());
        verify(stock, times(2)).restoreOriginal("AS1", "PG1", "SO1", List.of(new StockPort.SkuQty("SKU-A", 2, "S1")));
    }

    /** 死锁、断连不是「还不回去」：整笔收尾回滚，下一轮重跑，不能把退款记成完成 */
    @Test
    void databaseTroubleStillRollsTheWholeStepBack() {
        stockAnswers(new CannotAcquireLockException("deadlock"));
        assertThrows(CannotAcquireLockException.class, this::finish);
        verify(source, never()).commit("AS1");
    }

    private void stockAnswers(RuntimeException failure) {
        doAnswer(call -> {
            throw failure;
        }).when(stock).restoreOriginal(anyString(), anyString(), anyString(), any());
    }

    /** 前面的积分、收银确认步骤与库存无关，直接从收尾这一步进 */
    private void finish() {
        ReflectionTestUtils.invokeMethod(service, "finishPointsRefund", "AS1", PLAN, 2000L, "PAY1");
    }

    private <T> T part(Class<T> type) {
        return type.cast(parts.get(type));
    }
}
