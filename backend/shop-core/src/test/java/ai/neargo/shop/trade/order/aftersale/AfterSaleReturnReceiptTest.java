package ai.neargo.shop.trade.order.aftersale;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.numbering.CoreMarketingDocumentNumbers;
import ai.neargo.shop.spi.product.StockPort;
import ai.neargo.shop.spi.product.StockPort.ReturnLine;
import ai.neargo.shop.spi.product.StockPort.ReturnQuality;
import ai.neargo.shop.trade.entity.OrdAfterSale;
import ai.neargo.shop.trade.entity.OrdItem;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.order.mapper.AfterSaleMapper;
import ai.neargo.shop.trade.order.mapper.OrderItemMapper;
import ai.neargo.shop.trade.order.mapper.OrderPointsBindingMapper;
import ai.neargo.shop.trade.order.mapper.StoreOrderMapper;
import ai.neargo.shop.trade.order.refund.model.RefundLine;
import ai.neargo.shop.trade.order.refund.port.AfterSaleLineStore;
import ai.neargo.shop.trade.order.refund.service.BasicRefundExecutionService;
import ai.neargo.shop.trade.order.refund.service.RefundableQuery;
import ai.neargo.shop.trade.service.AfterSaleRuleService;
import ai.neargo.shop.trade.service.AfterSaleService.ReturnReceiveLine;
import ai.neargo.shop.trade.service.impl.AfterSaleServiceImpl;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.ObjectMapper;

/** 店员收到退货时逐件写能不能再卖（TDD-售后退款走统一退款单 §2.13，D34）。这一单退两行：7 号两件、8 号一件 */
class AfterSaleReturnReceiptTest {

    private final Map<Class<?>, Object> parts = new HashMap<>();
    private final OrdSubOrder order = new OrdSubOrder();
    private final OrdAfterSale afterSale = new OrdAfterSale();
    private final AfterSaleLineStore lines = mock(AfterSaleLineStore.class);
    private final AfterSaleStoreRefunds storeRefunds = mock(AfterSaleStoreRefunds.class);
    private AfterSaleServiceImpl service;

    @BeforeEach
    void setUp() {
        order.setStoreOrderNo("SO1");
        order.setPayGroupNo("PG1");
        order.setEntityNo("E1");
        order.setStoreNo("S1");
        order.setStatus(OrdSubOrder.COMPLETED);
        afterSale.setAfterSaleNo("AS1");
        afterSale.setStoreOrderNo("SO1");
        afterSale.setPayGroupNo("PG1");
        afterSale.setEntityNo("E1");
        afterSale.setType(OrdAfterSale.RETURN_REFUND);
        afterSale.setStatus(OrdAfterSale.RETURNING);
        parts.put(ObjectMapper.class, new ObjectMapper());
        when(part(StoreOrderMapper.class).selectOne(any())).thenReturn(order);
        when(part(AfterSaleMapper.class).selectOne(any())).thenReturn(afterSale);
        when(part(AfterSaleMapper.class).updateById(any(OrdAfterSale.class))).thenReturn(1);
        when(part(OrderPointsBindingMapper.class).binding("SO1")).thenReturn(null);
        when(part(OrderItemMapper.class).selectById(7L)).thenReturn(item(7, "SKU-A", 2));
        when(part(OrderItemMapper.class).selectById(8L)).thenReturn(item(8, "SKU-B", 1));
        when(part(AfterSaleRuleService.class).get()).thenReturn(new AfterSaleRuleService.AfterSaleRuleVO(
                true, 0, 0, List.of(), 24, 7, 48, 3, null, null));
        when(lines.lines("AS1")).thenReturn(List.of(new RefundLine(7, 2, 200), new RefundLine(8, 1, 100)));
        when(storeRefunds.takes("AS1")).thenReturn(true);
        when(storeRefunds.accept(any(), any(), any())).thenReturn(true);
        service = build();
        service.setAfterSaleLines(lines);
        service.setDocumentNumbers(mock(CoreMarketingDocumentNumbers.class, call -> switch (call.getMethod().getName()) {
            case "load", "loadOne" -> call.getArgument(3);
            default -> null;
        }));
        service.setBasicRefundExecution(mock(BasicRefundExecutionService.class), mock(RefundableQuery.class));
        service.setStoreRefunds(storeRefunds, null);
    }

    /** Pocket 送的就是这样：只有逐件的品质，没有 restockApproved */
    @Test
    void theQualityOfEachPieceCountsOnEveryOrder() {
        service.confirmReturn("E1", "AS1", "RR-AS1", received("SALEABLE", "UNSALEABLE"));

        assertThat(afterSale.getRestockApproved()).isTrue();
        assertThat(afterSale.getReturnReceivedAt()).isNotNull();
        verify(part(StockPort.class), never()).receiveReturn(any(), any(), any(), any(), any());
        verify(lines).saveQualities("AS1", Map.of(7L, ReturnQuality.SALEABLE, 8L, ReturnQuality.UNSALEABLE));
        verify(storeRefunds).accept(eq(afterSale), any(), any());
    }

    @Test
    void nothingGoesBackWhenNoPieceCanBeSoldAgain() {
        service.confirmReturn("E1", "AS1", "RR-AS1", received("UNSALEABLE", "UNSALEABLE"));

        assertThat(afterSale.getRestockApproved()).isFalse();
        verify(lines).saveQualities("AS1", Map.of(7L, ReturnQuality.UNSALEABLE, 8L, ReturnQuality.UNSALEABLE));
    }

    /** 旧字段：整单一个是或否，不逐件记 */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void theFormerSingleAnswerStillWorks(boolean restock) {
        service.confirmReturn("E1", "AS1", restock);

        assertThat(afterSale.getRestockApproved()).isEqualTo(restock);
        verify(lines, never()).saveQualities(any(), anyMap());
    }

    static Stream<List<ReturnReceiveLine>> wrongReceipts() {
        return Stream.of(
                received("SALEABLE", "BROKEN"),
                received("SALEABLE", null),
                List.of(new ReturnReceiveLine(7L, 2, "SALEABLE")),
                List.of(new ReturnReceiveLine(7L, 1, "SALEABLE"), new ReturnReceiveLine(8L, 1, "SALEABLE")),
                List.of(new ReturnReceiveLine(7L, 2, "SALEABLE"), new ReturnReceiveLine(9L, 1, "SALEABLE")));
    }

    /** 品质不认识、少一行、件数不符、不是这一单的：都不收，也不退款 */
    @ParameterizedTest
    @MethodSource("wrongReceipts")
    void aReceiptThatDoesNotMatchTheReturnIsRefused(List<ReturnReceiveLine> receipt) {
        assertThatThrownBy(() -> service.confirmReturn("E1", "AS1", "RR-AS1", receipt))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.BAD_REQUEST));

        assertThat(afterSale.getReturnReceivedAt()).isNull();
        verify(lines, never()).saveQualities(any(), anyMap());
        verify(storeRefunds, never()).accept(any(), any(), any());
    }

    /** 库存流程第二版：收货时就入库，仍然必须逐件写 */
    @Test
    void ordersThatStockOnReceiptAreUnchanged() {
        order.setInventoryLifecycleVersion(2);
        assertThatThrownBy(() -> service.confirmReturn("E1", "AS1", true)).isInstanceOf(BizException.class);

        service.confirmReturn("E1", "AS1", "RR-AS1", received("SALEABLE", "UNSALEABLE"));

        verify(part(StockPort.class)).receiveReturn("RR-AS1", "AS1", "PG1", "SO1", List.of(
                new ReturnLine("SKU-A", 2, ReturnQuality.SALEABLE),
                new ReturnLine("SKU-B", 1, ReturnQuality.UNSALEABLE)));
    }

    private static List<ReturnReceiveLine> received(String first, String second) {
        return List.of(new ReturnReceiveLine(7L, 2, first), new ReturnReceiveLine(8L, 1, second));
    }

    private static OrdItem item(long id, String skuNo, int qty) {
        var item = new OrdItem();
        item.setId(id);
        item.setStoreOrderNo("SO1");
        item.setSkuNo(skuNo);
        item.setQty(qty);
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
