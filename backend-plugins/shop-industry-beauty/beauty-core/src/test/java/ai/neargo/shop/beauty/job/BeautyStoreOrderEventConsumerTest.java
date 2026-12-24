package ai.neargo.shop.beauty.job;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import ai.neargo.shop.beauty.booking.BeautyBooking;
import ai.neargo.shop.beauty.entity.BtyServiceSubmission;
import ai.neargo.shop.beauty.entity.BtyServiceSubmission.Action;
import ai.neargo.shop.beauty.entity.BtyServiceSubmission.TradeState;
import ai.neargo.shop.beauty.mapper.BeautyMappers;
import ai.neargo.shop.beauty.service.impl.AppointmentPersistence;
import ai.neargo.shop.beauty.service.impl.BeautyNotices;
import ai.neargo.shop.beauty.service.impl.ServiceSubmissionQuery;
import ai.neargo.shop.beauty.service.impl.StorePrices;
import ai.neargo.shop.beauty.service.impl.StoreSaleCheckout;
import ai.neargo.shop.event.SysOutbox;
import ai.neargo.shop.spi.trade.IndustryStoreOrderPort;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.PlatformTransactionManager;

import tools.jackson.databind.ObjectMapper;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 美业门店订单事件（TDD-美业结账改走零售门店订单 S4、AC3、规则 4）：只认 {@code caller=BEAUTY}，按门店订单号找送审行，
 * 找不到（旧单）忽略；交易进度只前进，重复事件幂等。送审行是内存里的受控夹具，前进规则走真实的 {@code advanceTrade}。
 */
class BeautyStoreOrderEventConsumerTest {
    final Map<String, BtyServiceSubmission> rows = new ConcurrentHashMap<>();
    final AtomicInteger lookups = new AtomicInteger();
    final AtomicInteger writes = new AtomicInteger();
    final BeautyMappers.ServiceTaskMapper tasks = mock(BeautyMappers.ServiceTaskMapper.class);
    final BeautyMappers.TradeBindingMapper bindings = mock(BeautyMappers.TradeBindingMapper.class);
    final BeautyMappers.WorkOrderMapper orders = mock(BeautyMappers.WorkOrderMapper.class);
    @SuppressWarnings("unchecked")
    final ObjectProvider<IndustryStoreOrderPort> retail = mock(ObjectProvider.class);
    final BeautyNotices notices = mock(BeautyNotices.class);
    final BeautyStoreOrderEventConsumer consumer = new BeautyStoreOrderEventConsumer(checkout(), notices,
            new ObjectMapper());

    @SuppressWarnings("unchecked")
    StoreSaleCheckout checkout() {
        var db = new AppointmentPersistence(mock(BeautyMappers.AppointmentMapper.class),
                mock(BeautyMappers.AppointmentArrangementMapper.class), mock(BeautyMappers.AppointmentItemMapper.class),
                mock(BeautyBooking.class), new ObjectMapper(), null, mock(PlatformTransactionManager.class));
        return new StoreSaleCheckout(db, mock(ServiceSubmissionQuery.class), orders, tasks, submissions(), bindings,
                mock(BeautyMappers.SourceAllocationGuardMapper.class), retail,
                new StorePrices(mock(ObjectProvider.class), mock(ObjectProvider.class), mock(ObjectProvider.class),
                        mock(ObjectProvider.class)),
                null, mock(ObjectProvider.class), mock(ObjectProvider.class),
                Clock.fixed(Instant.parse("2026-12-21T02:00:00Z"), ZoneOffset.UTC));
    }

    /** 送审行：按门店订单号查；比较并交换交易进度。前进规则在 {@code advanceTrade}（接口默认方法），这里原样调用。 */
    BeautyMappers.ServiceSubmissionMapper submissions() {
        InvocationHandler handler = (proxy, method, args) -> switch (method.getName()) {
            case "selectByStoreOrder", "selectByStoreOrderForUpdate" -> {
                lookups.incrementAndGet();
                var row = rows.get((String) args[1]);
                yield row != null && row.getEntityNo().equals(args[0]) ? row : null;
            }
            case "advanceTrade" -> InvocationHandler.invokeDefault(proxy, method, args);
            case "casTradeState" -> {
                var row = rows.values().stream().filter(r -> r.getSubmissionNo().equals(args[1])).findFirst()
                        .orElse(null);
                if (row == null || !row.getTradeState().equals(args[2])) yield 0;
                row.setTradeState((String) args[3]);
                if (args[5] != null) row.setTradePaidAmount((Long) args[5]);
                writes.incrementAndGet();
                yield 1;
            }
            case "toString" -> "submissions";
            case "hashCode" -> System.identityHashCode(proxy);
            case "equals" -> proxy == args[0];
            default -> throw new AssertionError("unexpected " + method.getName());
        };
        return (BeautyMappers.ServiceSubmissionMapper) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[] {BeautyMappers.ServiceSubmissionMapper.class}, handler);
    }

    BtyServiceSubmission row(String storeOrderNo, String state) {
        var row = new BtyServiceSubmission();
        row.setEntityNo("E");
        row.setStoreNo("S");
        row.setSubmissionNo("BTSU-" + storeOrderNo);
        row.setAction(Action.STORE_SALE);
        row.setStoreOrderNo(storeOrderNo);
        row.setTradeState(state);
        row.setTradePaidAmount(0L);
        rows.put(storeOrderNo, row);
        return row;
    }

    static SysOutbox event(String type, String caller, String storeOrderNo, String tail) {
        var event = new SysOutbox();
        event.setEventType(type);
        event.setPayload("{\"storeOrderNo\":\"" + storeOrderNo + "\",\"payGroupNo\":\"G\",\"caller\":\"" + caller
                + "\",\"entityNo\":\"E\",\"storeNo\":\"S\"" + tail + "}");
        return event;
    }

    static SysOutbox paid(String caller, String storeOrderNo) {
        return event("STORE_ORDER_PAID", caller, storeOrderNo, ",\"payAmount\":2000,\"payChannel\":\"CASH\"");
    }

    static SysOutbox cancelled(String storeOrderNo) {
        return event("STORE_ORDER_CANCELLED", "BEAUTY", storeOrderNo, ",\"event\":\"CANCEL\",\"reason\":\"VOID\"");
    }

    static SysOutbox refunded(String storeOrderNo, boolean full) {
        return event("STORE_ORDER_REFUNDED", "BEAUTY", storeOrderNo, ",\"refundNo\":\"R1\",\"refundMinor\":2000,"
                + "\"refundedMinorTotal\":2000,\"full\":" + full);
    }

    @Test
    void subscribesToStoreOrderEventsAsAfterCommitNotification() {
        assertThat(consumer.handlerId()).isEqualTo("beauty-store-sale");
        assertThat(consumer.afterCommitOnly()).isTrue();
        assertThat(consumer.eventTypes()).containsExactlyInAnyOrder("STORE_ORDER_PAID", "STORE_ORDER_CANCELLED",
                "STORE_ORDER_REFUNDED");
        assertThat(consumer.supports("STORE_ORDER_PAID")).isTrue();
        assertThat(consumer.supports("SUB_ORDER_PAID")).isFalse();
    }

    @Test
    void customerIsToldAboutPaymentAndEachRefundOnlyForBeautySales() {
        String who = ",\"userNo\":\"U1\",\"currency\":\"TWD\"";
        consumer.consume(event("STORE_ORDER_PAID", "FOOD", "SO1", ",\"payAmount\":2000" + who));
        verifyNoInteractions(notices);
        consumer.consume(event("STORE_ORDER_PAID", "BEAUTY", "SO1", ",\"payAmount\":2000" + who));
        verify(notices).paid("E", "S", "SO1", "U1", "TWD", 2000);
        consumer.consume(event("STORE_ORDER_REFUNDED", "BEAUTY", "SO1",
                ",\"refundNo\":\"R1\",\"refundMinor\":500,\"full\":true" + who));
        verify(notices).refunded("E", "S", "SO1", "U1", "TWD", 500, "R1");
    }

    @Test
    void paidMarksAppointmentSubmissionPaid() {
        // H5 预约线上付的送审行（AC14）：还没到店，没有工单；按门店订单号找到的就是它
        var row = row("SO9", TradeState.AWAITING_PAYMENT);
        row.setAction(Action.APPOINTMENT_PREPAY);
        row.setAppointmentNo("BTAP1");
        consumer.consume(paid("BEAUTY", "SO9"));
        assertThat(row.getTradeState()).isEqualTo(TradeState.PAID);
        assertThat(row.getTradePaidAmount()).isEqualTo(2000);
        verifyNoInteractions(tasks, bindings, orders, retail);
    }

    @Test
    void paidMarksSubmissionPaid() {
        var row = row("SO1", TradeState.AWAITING_PAYMENT);
        consumer.consume(paid("BEAUTY", "SO1"));
        assertThat(row.getTradeState()).isEqualTo(TradeState.PAID);
        assertThat(row.getTradePaidAmount()).isEqualTo(2000);
        // 已付只记进度：不碰任务、绑定，也不回查零售（载荷自带金额）
        verifyNoInteractions(tasks, bindings, orders, retail);
    }

    @Test
    void ignoresUnknownStoreOrder() {
        // 旧 V4 单与别的送审都查不到送审行：三个事件都直接忽略
        consumer.consume(paid("BEAUTY", "SO-LEGACY"));
        consumer.consume(cancelled("SO-LEGACY"));
        consumer.consume(refunded("SO-LEGACY", true));
        consumer.consume(refunded("SO-LEGACY", false));
        assertThat(writes).hasValue(0);
        verifyNoInteractions(tasks, bindings, orders, retail);
    }

    @Test
    void ignoresOtherCaller() {
        var row = row("SO1", TradeState.AWAITING_PAYMENT);
        consumer.consume(paid("FOOD", "SO1"));
        consumer.consume(paid("RETAIL", "SO1"));
        assertThat(lookups).hasValue(0);
        assertThat(row.getTradeState()).isEqualTo(TradeState.AWAITING_PAYMENT);
    }

    @Test
    void repeatedEventIdempotent() {
        var row = row("SO1", TradeState.AWAITING_PAYMENT);
        consumer.consume(paid("BEAUTY", "SO1"));
        consumer.consume(paid("BEAUTY", "SO1"));
        assertThat(row.getTradeState()).isEqualTo(TradeState.PAID);
        assertThat(writes).hasValue(1);
        // 退款（没有工单、没有预约的行只前进进度）；重投不再写，也不后退
        consumer.consume(refunded("SO1", true));
        consumer.consume(refunded("SO1", true));
        consumer.consume(paid("BEAUTY", "SO1"));
        assertThat(row.getTradeState()).isEqualTo(TradeState.REFUNDED);
        assertThat(writes).hasValue(2);
        // 取消不能把已付或已退的单拉回去
        var cancelledFirst = row("SO2", TradeState.AWAITING_PAYMENT);
        consumer.consume(cancelled("SO2"));
        consumer.consume(cancelled("SO2"));
        consumer.consume(paid("BEAUTY", "SO2"));
        assertThat(cancelledFirst.getTradeState()).isEqualTo(TradeState.CANCELLED);
        assertThat(writes).hasValue(3);
    }

    @Test
    void lostPaidEventStillReachesRefunded() {
        // 付款事件丢了、全额退款先到：先补记已付再前进到已退
        var row = row("SO1", TradeState.AWAITING_PAYMENT);
        consumer.consume(refunded("SO1", true));
        assertThat(row.getTradeState()).isEqualTo(TradeState.REFUNDED);
        assertThat(writes).hasValue(2);
    }
}
