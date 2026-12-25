package ai.neargo.shop.trade.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ai.neargo.shop.spi.user.OpsCustomerDirectoryPort;
import ai.neargo.shop.store.entity.OrdTerminalPayment;
import ai.neargo.shop.store.mapper.PaymentMappers.TerminalPaymentMapper;
import ai.neargo.shop.trade.delivery.OrderLineDelivery;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.mapper.OpsStoreOrderMapper;
import ai.neargo.shop.trade.mapper.StoreOrderRefundMapper;
import ai.neargo.shop.trade.mapper.TradeMappers;
import ai.neargo.shop.trade.order.machine.collection.CollectionAttemptStatus;
import ai.neargo.shop.trade.payment.OrderPaymentCodes.Source;
import ai.neargo.shop.trade.service.CollectionEntry;
import ai.neargo.shop.trade.service.OrderPageQueryService.OpsEvent;
import ai.neargo.shop.trade.service.OrderPageQueryService.OpsPayment;
import ai.neargo.shop.trade.service.OrderPageQueryService.OpsRow;
import ai.neargo.shop.trade.service.OrderPageQueryService.Query;
import ai.neargo.shop.trade.service.PaymentExceptionNotices;
import ai.neargo.shop.trade.support.StoreCalendars;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

/** 运营端门店订单的商家名、收款入口与流水方式（TDD-运营端门店订单与异常收款页面 §9） */
class OpsStoreOrderRowTest {

    private final TradeMappers.SubOrderMapper orders = mock(TradeMappers.SubOrderMapper.class);
    private final TerminalPaymentMapper attempts = mock(TerminalPaymentMapper.class);
    private final OpsStoreOrderMapper details = mock(OpsStoreOrderMapper.class);
    private final OpsCustomerDirectoryPort directory = mock(OpsCustomerDirectoryPort.class);
    private final OrdSubOrder order = new OrdSubOrder();
    private final List<OrdTerminalPayment> tried = new ArrayList<>();

    private final OrderPageQueryServiceImpl service = new OrderPageQueryServiceImpl(orders,
            mock(TradeMappers.OrderItemMapper.class), attempts, mock(StoreOrderRefundMapper.class), details,
            mock(StoreCalendars.class), mock(OrderLineDelivery.class), mock(PaymentExceptionNotices.class),
            new StaticListableBeanFactory(Map.of("directory", directory))
                    .getBeanProvider(OpsCustomerDirectoryPort.class));

    OpsStoreOrderRowTest() {
        order.setId(1L);
        order.setStoreOrderNo("SO1");
        order.setEntityNo("E1");
        order.setPayState("UNPAID");
        order.setCreatedAt(LocalDateTime.of(2026, 12, 24, 10, 0));
        when(orders.selectList(any())).thenReturn(List.of(order));
        when(orders.selectOne(any())).thenReturn(order);
        when(attempts.selectList(any())).thenReturn(tried);
    }

    /** 柜台建的单没有商家名快照 */
    @Test
    void aStoreOrderWithoutASnapshotShowsTheCurrentName() {
        when(directory.entityNames("MAIN", List.of("E1"))).thenReturn(Map.of("E1", "海岸商行"));
        assertThat(row().merchantName()).isEqualTo("海岸商行");
        verify(directory).entityNames("MAIN", List.of("E1"));
    }

    @Test
    void theSnapshotWins() {
        order.setEntityName("下单时的名字");
        assertThat(row().merchantName()).isEqualTo("下单时的名字");
        verifyNoInteractions(directory);
    }

    /** 列表显示的入口与筛选同一口径：筛不出来的不显示 */
    @ParameterizedTest
    @CsvSource({
            "CANCELLED, FAILED,    ",
            "CANCELLED, REPLACED,  ",
            "CANCELLED, EXPIRED,   COLLECT_QR",
            "UNPAID,    PENDING,   COLLECT_QR",
            "PAID,      CANCELLED, ",
            "PAID,      SUCCEEDED, COLLECT_QR"})
    void theShownEntryIsOneTheFilterFinds(String payState, String status, String entry) {
        order.setPayState(payState);
        tried(CollectionEntry.COLLECT_QR, status);
        assertThat(row().order().entry()).isEqualTo(entry);
    }

    /** 建失败的不算，再往前那次还有效的照样显示；收款状态不受影响 */
    @Test
    void anEarlierLiveAttemptIsShownInsteadOfAFailedOne() {
        tried(CollectionEntry.COLLECT_LINK, CollectionAttemptStatus.EXPIRED);
        tried(CollectionEntry.COLLECT_QR, CollectionAttemptStatus.FAILED);
        assertThat(row().order().entry()).isEqualTo(CollectionEntry.COLLECT_LINK);
    }

    @Test
    void anUnbookedPaymentStillFlagsAPaidOrder() {
        order.setPayState("PAID");
        tried(CollectionEntry.TERMINAL_READER, CollectionAttemptStatus.EXCEPTION);
        assertThat(row().order()).returns(null, o -> o.entry()).returns("TO_CONFIRM", o -> o.collectState());
    }

    /** 商家端的列表照旧显示最近一次 */
    @Test
    void theMerchantListIsUnchanged() {
        order.setPayState("CANCELLED");
        order.setCheckoutAt(order.getCreatedAt());
        tried(CollectionEntry.COLLECT_QR, CollectionAttemptStatus.FAILED);
        var page = service.page("E1", null, query());
        assertThat(page.items().getFirst().entry()).isEqualTo(CollectionEntry.COLLECT_QR);
    }

    /** 外接刷卡机与终端刷卡在库里都是 CARD */
    @Test
    void theDetailTellsTheTwoCardMachinesApart() {
        when(details.payments("SO1")).thenReturn(List.of(
                Map.of("record_no", "R1", "source", Source.OFFLINE, "method", "CARD"),
                Map.of("record_no", "R2", "source", Source.STORE_COLLECT, "method", "CARD")));
        assertThat(service.opsDetail("SO1").payments()).extracting(OpsPayment::method)
                .containsExactly("EXTERNAL_POS", "CARD");
    }

    /** 代号与参数同商家端完整详情；加代号之前的旧行为空，参数是空对象 */
    @Test
    void theTimelineCarriesTheSameActionCodesAsTheMerchantDetail() {
        when(details.timeline("SO1")).thenReturn(List.of(Map.of("label", "已下单，待付款"),
                Map.of("label", "商家取消：卖完了", "action_code", "ORDER_CANCELLED_BY_MERCHANT",
                        "action_params", "{\"reason\":\"卖完了\"}")));
        assertThat(service.opsDetail("SO1").timeline()).extracting(OpsEvent::label, OpsEvent::action, OpsEvent::params)
                .containsExactly(tuple("已下单，待付款", null, Map.of()),
                        tuple("商家取消：卖完了", "ORDER_CANCELLED_BY_MERCHANT", Map.of("reason", "卖完了")));
    }

    private OpsRow row() {
        return service.opsPage(null, null, query()).items().getFirst();
    }

    private static Query query() {
        return new Query(List.of("STORE"), null, null, null, null, null, null, 20, null, null, null);
    }

    private void tried(String entry, String status) {
        var a = new OrdTerminalPayment();
        a.setStoreOrderNo("SO1");
        a.setEntry(entry);
        a.setStatus(status);
        tried.add(a);
    }
}
