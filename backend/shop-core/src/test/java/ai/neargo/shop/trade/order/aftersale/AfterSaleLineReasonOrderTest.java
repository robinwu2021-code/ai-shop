package ai.neargo.shop.trade.order.aftersale;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ai.neargo.shop.CashStepsFixture;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.numbering.CoreMarketingDocumentNumbers;
import ai.neargo.shop.svc.ServiceName;
import ai.neargo.shop.trade.entity.OrdAfterSale;
import ai.neargo.shop.trade.entity.OrdItem;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.order.StoreOrderValues;
import ai.neargo.shop.trade.order.entity.OrdCreateIntent;
import ai.neargo.shop.trade.order.mapper.AfterSaleMapper;
import ai.neargo.shop.trade.order.mapper.AfterSaleRefundMapper;
import ai.neargo.shop.trade.order.mapper.CreateIntentMapper;
import ai.neargo.shop.trade.order.mapper.OrderItemMapper;
import ai.neargo.shop.trade.order.mapper.OrderPointsBindingMapper;
import ai.neargo.shop.trade.order.mapper.StatusCasMapper;
import ai.neargo.shop.trade.order.mapper.StoreOrderMapper;
import ai.neargo.shop.trade.order.refund.model.RefundableView;
import ai.neargo.shop.trade.order.refund.policy.AfterSaleWindowPolicy;
import ai.neargo.shop.trade.order.refund.policy.ApprovedAmountAllocator;
import ai.neargo.shop.trade.order.refund.port.AfterSaleLineStore;
import ai.neargo.shop.trade.order.refund.service.AfterSaleRequestPlanner;
import ai.neargo.shop.trade.order.refund.service.BasicRefundExecutionService;
import ai.neargo.shop.trade.order.refund.service.OriginalRefundEvidenceService;
import ai.neargo.shop.trade.order.refund.service.RefundPlanner;
import ai.neargo.shop.trade.order.refund.service.RefundableQuery;
import ai.neargo.shop.trade.service.AfterSaleRuleService;
import ai.neargo.shop.trade.service.AfterSaleService.ApplyCommand;
import ai.neargo.shop.trade.service.AfterSaleService.SourceRequest;
import ai.neargo.shop.trade.service.StoreOrderRefundService;
import ai.neargo.shop.trade.service.impl.AfterSaleServiceImpl;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import tools.jackson.databind.ObjectMapper;

/**
 * 只退一部分被拒时回哪个码（TDD-售后退款走统一退款单 §2.14 的表，D40）。
 * 原因由单上的事实推出来，不是桩给的：{@link AfterSaleStoreRefunds} 用真的，只有读库的地方是桩。
 * 这一单：A 两件实付 2000、B 一件实付 1000，没有优惠，退 A 一件。
 */
class AfterSaleLineReasonOrderTest {

    private static final String ACCEPTED = "受理";

    private final Map<Class<?>, Object> parts = new HashMap<>();
    private final OrdSubOrder order = new OrdSubOrder();
    private final OrdItem a = item(7, 2, 2000);
    private final OrdItem b = item(8, 1, 1000);
    private final OrdCreateIntent intent = new OrdCreateIntent();
    private final RefundableQuery query = mock(RefundableQuery.class);

    @BeforeEach
    void setUp() {
        order.setStoreOrderNo("SO1");
        order.setPayGroupNo("PG1");
        order.setUserNo("U1");
        order.setEntityNo("E1");
        order.setStoreNo("S1");
        order.setCurrency("TWD");
        order.setCaller(StoreOrderValues.Caller.RETAIL);
        order.setAdmissionKind(StoreOrderValues.Admission.LEGACY_FUNDED);
        order.setStatus(OrdSubOrder.WAIT_FULFILL);
        order.setPreparedAt(1L);
        order.setGoodsAmount(3000L);
        order.setPayAmount(3000L);
        order.setRefundedMinor(0L);
        intent.setStockAuthority(ServiceName.INVENTORY);

        parts.put(ObjectMapper.class, new ObjectMapper());
        when(part(PlatformTransactionManager.class).getTransaction(any()))
                .thenAnswer(call -> new SimpleTransactionStatus());
        when(part(StoreOrderMapper.class).selectOne(any())).thenReturn(order);
        when(part(OrderItemMapper.class).selectList(any())).thenReturn(List.of(a, b));
        when(part(OrderPointsBindingMapper.class).binding("SO1")).thenReturn(null);
        when(part(CreateIntentMapper.class).selectOne(any())).thenReturn(intent);
        when(part(AfterSaleRuleService.class).get()).thenReturn(new AfterSaleRuleService.AfterSaleRuleVO(
                true, 0, 0, List.of(), 48, 7, 72, 3, null, null));
        when(query.lockItems(order)).thenReturn(List.of(a, b));
        var window = mock(AfterSaleWindowPolicy.class);
        when(window.isOpen(any(), any(), anyLong())).thenReturn(true);
        parts.put(AfterSaleRequestPlanner.class, new AfterSaleRequestPlanner(query, mock(RefundPlanner.class),
                mock(ApprovedAmountAllocator.class), window, mock(AfterSaleLineStore.class),
                CashStepsFixture.taiwan()));
    }

    /** 五种原因各自单独成立：付款方式能不能部分退、有没有优惠，回的都是这个原因 */
    @ParameterizedTest(name = "{0} → {1}")
    @CsvSource({
        "关着, AFTERSALE_LINES_NOT_OPEN",
        "行业单, AFTERSALE_LINES_NOT_OPEN",
        "赠品, AFTERSALE_LINES_FREE_ITEM",
        "积分, AFTERSALE_LINES_POINTS_USED",
        "占货, AFTERSALE_LINES_STOCK_RESERVED",
        "退货, AFTERSALE_LINES_REFUND_ONLY",
    })
    void theLineReasonComesBeforeTheChannel(String fact, String reason) {
        for (boolean discounted : new boolean[] {false, true}) {
            for (boolean partialSupported : new boolean[] {true, false}) {
                assertThat(outcome(fact, partialSupported, discounted, false))
                        .as("付款方式能部分退=%s 有优惠=%s", partialSupported, discounted).isEqualTo(reason);
            }
        }
    }

    /** 几种同时成立只报一种：积分 → 没开放 → 赠品 → 占货 → 要选仅退款 */
    @ParameterizedTest(name = "{0} → {1}")
    @CsvSource({
        "积分+关着+赠品+占货+退货, AFTERSALE_LINES_POINTS_USED",
        "关着+赠品+占货+退货, AFTERSALE_LINES_NOT_OPEN",
        "赠品+占货+退货, AFTERSALE_LINES_FREE_ITEM",
        "占货+退货, AFTERSALE_LINES_STOCK_RESERVED",
    })
    void onlyTheFirstReasonIsReported(String facts, String reason) {
        assertThat(outcome(facts, false, false, false)).isEqualTo(reason);
    }

    /** 按行退的原因拦不住的几种，才轮到付款方式；能按行退的不看付款方式 */
    @ParameterizedTest(name = "{0} 对外来单={1} 能部分退={2} → {3}")
    @CsvSource({
        "'',       false, true,  受理",
        "'',       false, false, 受理",
        "关着+商家券, false, true,  受理",
        "关着+商家券, false, false, AFTERSALE_CHANNEL_PARTIAL_UNSUPPORTED",
        "关着,      true,  true,  受理",
        "关着,      true,  false, AFTERSALE_CHANNEL_PARTIAL_UNSUPPORTED",
    })
    void theChannelMattersOnlyWhenNoLineReasonRefuses(String facts, boolean fromSource, boolean partialSupported,
            String expected) {
        assertThat(outcome(facts, partialSupported, false, fromSource)).isEqualTo(expected);
    }

    private String outcome(String facts, boolean partialSupported, boolean discounted, boolean fromSource) {
        var on = List.of(facts.split("\\+"));
        order.setCaller(on.contains("行业单") ? StoreOrderValues.Caller.FOOD : StoreOrderValues.Caller.RETAIL);
        order.setPointsDeduct(on.contains("积分") ? 50 : 0);
        order.setInventoryLifecycleVersion(on.contains("占货") ? 2 : 1);
        intent.setStockAuthority(on.contains("占货") ? null : ServiceName.INVENTORY);
        boolean gift = on.contains("赠品");
        boolean coupon = on.contains("商家券");
        b.setPaidShareMinor(gift ? 0L : 1000L);
        order.setPayAmount(gift ? 2000L : 3000L);
        // 有优惠：平台出 100，行上没记券额；商家券：逐行记了券额
        order.setDiscountAmount(coupon ? 300L : discounted ? 100L : 0L);
        order.setDiscountPlatform(discounted ? 100L : 0L);
        order.setDiscountMerchant(coupon ? 300L : 0L);
        a.setAmount(coupon ? 2200L : 2000L);
        a.setCouponShareMinor(coupon ? 200L : null);
        b.setAmount(coupon ? 1100L : 1000L);
        b.setCouponShareMinor(coupon ? 100L : null);
        when(query.view(order)).thenReturn(new RefundableView("SO1", List.of(), 0, null, partialSupported));

        var command = new ApplyCommand(on.contains("退货") ? OrdAfterSale.RETURN_REFUND : OrdAfterSale.REFUND_ONLY,
                "不想要了", null, null, null, List.of(new ApplyCommand.ItemQty(7, 1)));
        var source = fromSource ? new SourceRequest("PARTNER", "a".repeat(64), "b".repeat(64)) : null;
        var thrown = catchThrowable(() -> service(!on.contains("关着")).applyForBuyer("SO1", "U1", command, source));
        if (thrown == null) {
            return ACCEPTED;
        }
        assertThat(thrown).isInstanceOf(BizException.class);
        return ((ErrorCode) ((BizException) thrown).errorCode()).name();
    }

    @SuppressWarnings("unchecked")
    private AfterSaleServiceImpl service(boolean unifiedRefund) {
        var constructor = AfterSaleServiceImpl.class.getConstructors()[0];
        AfterSaleServiceImpl service;
        try {
            service = (AfterSaleServiceImpl) constructor.newInstance(Arrays.stream(constructor.getParameterTypes())
                    .map(this::part).toArray());
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
        service.setDocumentNumbers(mock(CoreMarketingDocumentNumbers.class, call -> switch (call.getMethod().getName()) {
            case "withReservation" -> ((Supplier<?>) call.getArgument(1)).get();
            case "load", "loadOne" -> call.getArgument(3);
            case "bind" -> 1;
            default -> null;
        }));
        service.setBasicRefundExecution(mock(BasicRefundExecutionService.class), query);
        service.setStoreRefunds(new AfterSaleStoreRefunds(part(AfterSaleRefundMapper.class),
                part(AfterSaleMapper.class), part(StatusCasMapper.class), query, mock(AfterSaleLineStore.class),
                mock(OriginalRefundEvidenceService.class), part(CreateIntentMapper.class),
                mock(AfterSaleRefundSettlement.class),
                (ObjectProvider<StoreOrderRefundService>) mock(ObjectProvider.class), new ObjectMapper(),
                CashStepsFixture.taiwan(), part(PlatformTransactionManager.class), unifiedRefund), null);
        return service;
    }

    private static OrdItem item(long id, int qty, long paid) {
        var item = new OrdItem();
        item.setId(id);
        item.setSkuNo("SKU-" + id);
        item.setQty(qty);
        item.setShippedQty(0);
        item.setAmount(paid);
        item.setPaidShareMinor(paid);
        return item;
    }

    private <T> T part(Class<T> type) {
        return type.cast(parts.computeIfAbsent(type, key -> mock(type)));
    }
}
