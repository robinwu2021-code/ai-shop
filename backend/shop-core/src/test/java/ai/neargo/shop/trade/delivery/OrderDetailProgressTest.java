package ai.neargo.shop.trade.delivery;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ai.neargo.shop.common.CashSteps;
import ai.neargo.shop.numbering.store.DocumentNumberCoordinator;
import ai.neargo.shop.spi.invoice.InvoicePort;
import ai.neargo.shop.spi.pay.MarketPort;
import ai.neargo.shop.spi.product.GoodsPricingPolicyPort;
import ai.neargo.shop.spi.product.GoodsQueryPort;
import ai.neargo.shop.spi.user.MerchantQueryPort;
import ai.neargo.shop.spi.user.UserQueryPort;
import ai.neargo.shop.store.mapper.PaymentMappers.TerminalPaymentMapper;
import ai.neargo.shop.trade.dto.PaymentExceptionVO;
import ai.neargo.shop.trade.dto.ServiceDeliveryVO;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.mapper.OfflinePaymentMapper;
import ai.neargo.shop.trade.mapper.OpsStoreOrderMapper;
import ai.neargo.shop.trade.mapper.StoreOrderRefundMapper;
import ai.neargo.shop.trade.mapper.TradeMappers;
import ai.neargo.shop.trade.order.StoreOrderValues.Admission;
import ai.neargo.shop.trade.order.mapper.OrderItemMapper;
import ai.neargo.shop.trade.order.mapper.OrderStatusLogMapper;
import ai.neargo.shop.trade.order.mapper.PaymentMapper;
import ai.neargo.shop.trade.order.mapper.StoreOrderMapper;
import ai.neargo.shop.trade.service.OrderService;
import ai.neargo.shop.trade.service.PaymentExceptionNotices;
import ai.neargo.shop.trade.service.StoreOrderService.Scope;
import ai.neargo.shop.trade.service.StoreOrderSettlementService;
import ai.neargo.shop.trade.service.impl.MerchantOrderServiceImpl;
import ai.neargo.shop.trade.service.impl.OrderPageQueryServiceImpl;
import ai.neargo.shop.trade.service.impl.StoreOrderServiceImpl;
import ai.neargo.shop.trade.service.impl.StoreSaleDetail;
import ai.neargo.shop.trade.service.impl.StoreSaleDiscounts;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;

/** 商家端与运营端的四个订单详情没有共用的组装处，逐个守住都带出服务进度；完整详情与两个运营详情还带出多收的付款。 */
class OrderDetailProgressTest {

    private final List<ServiceDeliveryVO> progress = List.of(
            new ServiceDeliveryVO("LN1", "WASH", "洗护", null, 2, 1, List.of()));
    private final OrderLineDelivery delivery = mock(OrderLineDelivery.class);
    private final List<PaymentExceptionVO> extra = List.of(
            new PaymentExceptionVO(700, "TWD", "LATE", null, null, 1L, null));
    private final PaymentExceptionNotices exceptions = mock(PaymentExceptionNotices.class);
    private final OrdSubOrder order = new OrdSubOrder();

    @BeforeEach
    void order() {
        order.setTenantNo("MAIN");
        order.setStoreOrderNo("OS1");
        order.setEntityNo("E1");
        order.setStoreNo("S1");
        order.setStatus(OrdSubOrder.COMPLETED);
        order.setAdmissionKind(Admission.STORE_SALE);
        order.setCurrency("TWD");
        order.setPayAmount(100L);
        order.setCreatedAt(LocalDateTime.of(2026, 12, 23, 10, 0));
        when(delivery.progressOf(same(order))).thenReturn(progress);
        when(exceptions.ofStore(same(order))).thenReturn(extra);
        when(exceptions.ofScope(same(order))).thenReturn(extra);
    }

    @Test
    void storeOrderDetail() {
        var subs = mock(TradeMappers.SubOrderMapper.class);
        when(subs.selectOne(any())).thenReturn(order);
        var service = new StoreOrderServiceImpl(mock(TradeMappers.OrderMapper.class), subs,
                mock(TradeMappers.OrderItemMapper.class), null, mock(GoodsQueryPort.class),
                mock(GoodsPricingPolicyPort.class), null, mock(DocumentNumberCoordinator.class),
                new StaticListableBeanFactory().getBeanProvider(InvoicePort.class),
                mock(PlatformTransactionManager.class), mock(StoreOrderSettlementService.class));
        ReflectionTestUtils.setField(service, "lineDelivery", delivery);
        var steps = mock(CashSteps.class);
        when(steps.of("TWD")).thenReturn(100L);
        ReflectionTestUtils.setField(service, "cashSteps", steps);

        assertSame(progress, service.get(new Scope("E1", "S1", "OP1", false, false), "OS1").deliveries());
    }

    @ParameterizedTest
    @ValueSource(strings = {Admission.STORE_SALE, Admission.LEGACY_FUNDED})
    void merchantFullDetail(String admission) {
        order.setAdmissionKind(admission);
        var detail = merchantOrders().full("E1", "S1", "OS1");
        assertSame(progress, detail.deliveries());
        assertSame(extra, detail.paymentExceptions());
    }

    @Test
    void opsOrderDetailCarriesItAndRowsDoNot() {
        var service = merchantOrders();
        var detail = service.opsDetail("OS1");
        assertSame(progress, detail.deliveries());
        assertSame(extra, detail.paymentExceptions());
        assertEquals(100, detail.payAmount(), "多收的不算进订单金额");
        assertNull(service.siblings("OD1").getFirst().deliveries(), "列表不查，不给空数组，免得被当成没有服务");
    }

    @Test
    void opsOrderCurrencyIsTheOrdersOwn() {
        var service = merchantOrders();
        assertEquals("TWD", service.opsDetail("OS1").currency());
        order.setCurrency("CNY");
        assertEquals("CNY", service.opsDetail("OS1").currency());
    }

    /** 台湾部署的市场主数据问什么市场都答台湾，大陆门店不能因此显示成台币 */
    @ParameterizedTest
    @CsvSource({"TW,TWD", "CN,", ","})
    void opsOrderWithoutCurrencyFollowsTheStoreMarketOrStaysUnknown(String market, String expected) {
        order.setCurrency("");
        var merchants = mock(MerchantQueryPort.class);
        when(merchants.storeProfileOf("S1")).thenReturn(
                Optional.of(new MerchantQueryPort.StoreProfile("S1", "E1", "店", null, market)));
        var markets = mock(MarketPort.class);
        when(markets.find(any())).thenReturn(Optional.of(
                new MarketPort.MarketBrief("TW", "中国台湾", "TWD", 2, "Asia/Taipei", 4.4, true)));
        var service = merchantOrders();
        service.setMarketFacts(merchants, markets);
        assertEquals(expected, service.opsDetail("OS1").currency());
    }

    @Test
    void opsStoreOrderDetail() {
        var subs = mock(TradeMappers.SubOrderMapper.class);
        when(subs.selectOne(any())).thenReturn(order);
        var service = new OrderPageQueryServiceImpl(subs, mock(TradeMappers.OrderItemMapper.class),
                mock(TerminalPaymentMapper.class), mock(StoreOrderRefundMapper.class), mock(OpsStoreOrderMapper.class),
                mock(ai.neargo.shop.trade.support.StoreCalendars.class), delivery, exceptions,
                new StaticListableBeanFactory(java.util.Map.of("directory",
                        mock(ai.neargo.shop.spi.user.OpsCustomerDirectoryPort.class)))
                        .getBeanProvider(ai.neargo.shop.spi.user.OpsCustomerDirectoryPort.class));

        var detail = service.opsDetail("OS1");
        assertSame(progress, detail.deliveries());
        assertSame(extra, detail.paymentExceptions());
    }

    private MerchantOrderServiceImpl merchantOrders() {
        var subs = mock(StoreOrderMapper.class);
        when(subs.selectOne(any())).thenReturn(order);
        when(subs.selectList(any())).thenReturn(List.of(order));
        var service = new MerchantOrderServiceImpl(subs, mock(OrderItemMapper.class), mock(PaymentMapper.class),
                mock(OrderService.class), mock(OrderStatusLogMapper.class), mock(UserQueryPort.class), null, null);
        service.setStoreSaleDetail(new StoreSaleDetail(mock(OfflinePaymentMapper.class),
                new StaticListableBeanFactory().getBeanProvider(InvoicePort.class)));
        service.setStoreSaleDiscounts(mock(StoreSaleDiscounts.class));
        service.setLineDelivery(delivery);
        service.setPaymentExceptions(exceptions);
        return service;
    }
}
