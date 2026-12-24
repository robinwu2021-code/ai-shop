package ai.neargo.shop.trade.order.aftersale;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.neargo.shop.CashStepsFixture;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.numbering.CoreMarketingDocumentNumbers;
import ai.neargo.shop.trade.service.AfterSaleRuleService;
import ai.neargo.shop.trade.entity.OrdAfterSale;
import ai.neargo.shop.trade.entity.OrdItem;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.order.mapper.AfterSaleMapper;
import ai.neargo.shop.trade.order.mapper.OrderItemMapper;
import ai.neargo.shop.trade.order.mapper.OrderPointsBindingMapper;
import ai.neargo.shop.trade.order.mapper.StoreOrderMapper;
import ai.neargo.shop.trade.order.refund.model.RefundLine;
import ai.neargo.shop.trade.order.refund.model.RefundPlan;
import ai.neargo.shop.trade.order.refund.model.RefundableView;
import ai.neargo.shop.trade.order.refund.policy.AfterSaleWindowPolicy;
import ai.neargo.shop.trade.order.refund.policy.ApprovedAmountAllocator;
import ai.neargo.shop.trade.order.refund.port.AfterSaleLineStore;
import ai.neargo.shop.trade.order.refund.service.AfterSaleRequestPlanner;
import ai.neargo.shop.trade.order.refund.service.BasicRefundExecutionService;
import ai.neargo.shop.trade.order.refund.service.RefundPlanner;
import ai.neargo.shop.trade.order.refund.service.RefundableQuery;
import ai.neargo.shop.trade.service.AfterSaleService.ApplyCommand;
import ai.neargo.shop.trade.service.impl.AfterSaleServiceImpl;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import tools.jackson.databind.ObjectMapper;

/**
 * 线上单申请只退款时按商品行退一部分（TDD-售后退款走统一退款单 §2.9，场景 GS-29）。
 * 这一单：A 两件实付 1800、B 一件实付 900，运费 100，共减了 300。
 */
class AfterSaleLineApplyTest {

    private final Map<Class<?>, Object> parts = new HashMap<>();
    private final OrdSubOrder order = new OrdSubOrder();
    private final OrdItem a = item(7, "SKU-A", 2, 2000, 1800);
    private final OrdItem b = item(8, "SKU-B", 1, 1000, 900);
    private final AfterSaleStoreRefunds unified = mock(AfterSaleStoreRefunds.class);
    private final AfterSaleLineStore lines = mock(AfterSaleLineStore.class);
    private AfterSaleServiceImpl service;

    @BeforeEach
    void setUp() {
        order.setStoreOrderNo("SO1");
        order.setPayGroupNo("PG1");
        order.setUserNo("U1");
        order.setEntityNo("E1");
        order.setStoreNo("S1");
        order.setCurrency("TWD");
        order.setStatus(OrdSubOrder.WAIT_FULFILL);
        order.setPreparedAt(1L);
        order.setGoodsAmount(3000L);
        order.setDiscountAmount(300L);
        order.setDiscountMerchant(200L);
        order.setDiscountPlatform(100L);
        order.setFreightAmount(100L);
        order.setPayAmount(2800L);
        order.setRefundedMinor(0L);

        parts.put(ObjectMapper.class, new ObjectMapper());
        when(part(PlatformTransactionManager.class).getTransaction(any()))
                .thenAnswer(call -> new SimpleTransactionStatus());
        when(part(StoreOrderMapper.class).selectOne(any())).thenReturn(order);
        when(part(OrderItemMapper.class).selectList(any())).thenReturn(List.of(a, b));
        when(part(OrderPointsBindingMapper.class).binding("SO1")).thenReturn(null);
        when(part(AfterSaleRuleService.class).get()).thenReturn(new AfterSaleRuleService.AfterSaleRuleVO(
                true, 0, 0, List.of(), 48, 7, 72, 3, null, null));
        var query = mock(RefundableQuery.class);
        when(query.lockItems(order)).thenReturn(List.of(a, b));
        when(query.view(order)).thenReturn(new RefundableView("SO1", List.of(), 0, null, true));
        var window = mock(AfterSaleWindowPolicy.class);
        when(window.isOpen(any(), any(), anyLong())).thenReturn(true);
        parts.put(AfterSaleRequestPlanner.class, new AfterSaleRequestPlanner(query, mock(RefundPlanner.class),
                mock(ApprovedAmountAllocator.class), window, lines, CashStepsFixture.taiwan()));

        service = build();
        service.setDocumentNumbers(mock(CoreMarketingDocumentNumbers.class, call -> switch (call.getMethod().getName()) {
            case "withReservation" -> ((Supplier<?>) call.getArgument(1)).get();
            case "load", "loadOne" -> call.getArgument(3);
            case "bind" -> 1;
            default -> null;
        }));
        service.setBasicRefundExecution(mock(BasicRefundExecutionService.class), query);
        service.setStoreRefunds(unified, null);
        when(unified.payable(any(), any(), any())).thenAnswer(
                call -> call.<RefundPlan>getArgument(2).totalMinor());
    }

    /** 退 A 一件：只退这一件的实付 900，运费不退 */
    @Test
    void oneOfTwoPiecesIsPricedFromWhatThatLinePaid() {
        when(unified.lineRefundBlock(order, List.of(a, b))).thenReturn(null);

        apply(OrdAfterSale.REFUND_ONLY, new ApplyCommand.ItemQty(7, 1));

        assertThat(saved()).containsExactly(new RefundLine(7, 1, 900));
    }

    /** 这张单不能只退一部分：说清是哪一种原因（D39），有没有优惠都一样；什么都不留 */
    @ParameterizedTest
    @EnumSource(value = ErrorCode.class, names = {"AFTERSALE_LINES_NOT_OPEN", "AFTERSALE_LINES_FREE_ITEM",
            "AFTERSALE_LINES_STOCK_RESERVED"})
    void refusedWithTheReasonWhenLineRefundsAreNotOpen(ErrorCode reason) {
        when(unified.lineRefundBlock(order, List.of(a, b))).thenReturn(reason);
        refused(OrdAfterSale.REFUND_ONLY, reason);

        order.setDiscountAmount(0L);
        order.setDiscountMerchant(0L);
        order.setDiscountPlatform(0L);
        refused(OrdAfterSale.REFUND_ONLY, reason);
    }

    /** 用了积分的单只能整单退 */
    @Test
    void pointsAreTheReasonWhenTheOrderUsedThem() {
        order.setPointsDeduct(50);
        refused(OrdAfterSale.REFUND_ONLY, ErrorCode.AFTERSALE_LINES_POINTS_USED);
    }

    /** 货还没发出去，退货退款按行没有货可寄 */
    @Test
    void returningGoodsByLineStaysClosed() {
        refused(OrdAfterSale.RETURN_REFUND, ErrorCode.AFTERSALE_LINES_REFUND_ONLY);
    }

    /** 金额真的对不上，才说金额不正确 */
    @Test
    void aWrongAmountIsStillCalledThat() {
        assertThatThrownBy(() -> service.applyForBuyer("SO1", "U1", new ApplyCommand(OrdAfterSale.REFUND_ONLY, "不想要了",
                null, 901L, null, List.of(new ApplyCommand.ItemQty(7, 1)))))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.AFTERSALE_AMOUNT_INVALID));
    }

    /** 上一张的库存、券还没归还完，不能接着开下一张 */
    @Test
    void theNextOneWaitsUntilThePreviousOneIsSettled() {
        when(unified.lineRefundBlock(order, List.of(a, b))).thenReturn(null);
        var previous = new OrdAfterSale();
        previous.setAfterSaleNo("AS0");
        previous.setStatus(OrdAfterSale.REFUNDED);
        when(part(AfterSaleMapper.class).selectOne(any())).thenReturn(null, previous);
        when(unified.unfinished("AS0")).thenReturn(true);

        assertThatThrownBy(() -> apply(OrdAfterSale.REFUND_ONLY, new ApplyCommand.ItemQty(7, 1)))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.CONFLICT));
    }

    private void refused(String type, ErrorCode reason) {
        assertThatThrownBy(() -> apply(type, new ApplyCommand.ItemQty(7, 1)))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.errorCode()).isEqualTo(reason));
        verify(lines, never()).saveLines(any(), any(), any());
    }

    private void apply(String type, ApplyCommand.ItemQty... items) {
        service.applyForBuyer("SO1", "U1", new ApplyCommand(type, "不想要了", null, null, null, List.of(items)));
    }

    @SuppressWarnings("unchecked")
    private List<RefundLine> saved() {
        var saved = ArgumentCaptor.forClass(List.class);
        verify(lines).saveLines(anyString(), eq("SO1"), saved.capture());
        return saved.getValue();
    }

    private static OrdItem item(long id, String skuNo, int qty, long amount, long paid) {
        var item = new OrdItem();
        item.setId(id);
        item.setSkuNo(skuNo);
        item.setQty(qty);
        item.setShippedQty(0);
        item.setAmount(amount);
        item.setPaidShareMinor(paid);
        return item;
    }

    private <T> T part(Class<T> type) {
        return type.cast(parts.computeIfAbsent(type, key -> mock(type)));
    }

    private AfterSaleServiceImpl build() {
        var constructor = AfterSaleServiceImpl.class.getConstructors()[0];
        try {
            return (AfterSaleServiceImpl) constructor.newInstance(Arrays.stream(constructor.getParameterTypes())
                    .map(this::part).toArray());
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }
}
