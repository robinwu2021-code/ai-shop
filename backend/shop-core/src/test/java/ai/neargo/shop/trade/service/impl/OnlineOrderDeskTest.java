package ai.neargo.shop.trade.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.PayModes;
import ai.neargo.shop.numbering.CountingNumbers;
import ai.neargo.shop.spi.settle.SettlePort;
import ai.neargo.shop.spi.trade.OrderLogAction;
import ai.neargo.shop.spi.trade.ShipmentTraceQueryPort;
import ai.neargo.shop.spi.user.MerchantQueryPort;
import ai.neargo.shop.spi.user.UserQueryPort;
import ai.neargo.shop.trade.delivery.OrderLineDelivery;
import ai.neargo.shop.trade.dto.MerchantOrderFullVO;
import ai.neargo.shop.trade.dto.OrderVO;
import ai.neargo.shop.trade.entity.OrdOrder;
import ai.neargo.shop.trade.entity.OrdStatusLog;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.mapper.OfflinePaymentMapper;
import ai.neargo.shop.trade.order.StoreOrderValues.Admission;
import ai.neargo.shop.trade.order.mapper.AfterSaleMapper;
import ai.neargo.shop.trade.order.mapper.OrderItemMapper;
import ai.neargo.shop.trade.order.mapper.OrderStatusLogMapper;
import ai.neargo.shop.trade.order.mapper.PaymentMapper;
import ai.neargo.shop.trade.order.mapper.StoreOrderMapper;
import ai.neargo.shop.trade.order.service.lifecycle.PaymentLifecycleService;
import ai.neargo.shop.trade.order.service.lifecycle.PaymentResolutionService;
import ai.neargo.shop.trade.order.transition.impl.StatusLogStore;
import ai.neargo.shop.trade.service.OrderService;
import ai.neargo.shop.trade.service.PaymentExceptionNotices;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

/** 商家处理线上单：确认当面收款带方式、店内备注、取消未付款（TDD-线上单当面收款与备注取消） */
class OnlineOrderDeskTest {

    private static final String CLERK = "U1";

    private final StoreOrderMapper subs = mock(StoreOrderMapper.class);
    private final PaymentMapper payments = mock(PaymentMapper.class);
    private final OrderService orders = mock(OrderService.class);
    private final OfflinePaymentMapper receipts = mock(OfflinePaymentMapper.class);
    private final PaymentLifecycleService lifecycle = mock(PaymentLifecycleService.class);
    private final OrderStatusLogMapper logs = mock(OrderStatusLogMapper.class);
    private final OrdSubOrder first = sub(1L, "SO1", "S1");
    private final OrdSubOrder second = sub(2L, "SO2", "S1");
    private final OrdOrder payment = payment(OrdOrder.WAIT_OFFLINE_PAY);
    private MerchantOrderServiceImpl service;

    @BeforeEach
    void wire() {
        var tx = mock(PlatformTransactionManager.class);
        when(tx.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        service = new MerchantOrderServiceImpl(subs, mock(OrderItemMapper.class), payments, orders,
                logs, mock(UserQueryPort.class), mock(AfterSaleMapper.class),
                mock(ShipmentTraceQueryPort.class));
        service.setOfflineTransactions(tx);
        service.setOfflineReceipts(receipts);
        service.setSequenceNumbers(new CountingNumbers());
        service.setPaymentLifecycle(lifecycle);
        service.setPaymentResolutions(mock(PaymentResolutionService.class));
        service.setLineDelivery(mock(OrderLineDelivery.class));
        service.setPaymentExceptions(mock(PaymentExceptionNotices.class));
        when(subs.selectOne(any())).thenReturn(second);
        when(subs.selectList(any())).thenReturn(List.of(second, first));
        when(payments.selectOne(any())).thenReturn(payment);
        when(receipts.insertGroupOffline(any(), any(), any(), anyLong(), any(), any(), any(), any(), any(), any()))
                .thenReturn(1);
    }

    @Test
    @DisplayName("现金：整笔记一行，挂在第一张子单上，收款人是员工，时间存 UTC")
    void cashIsRecordedOnceForTheWholePayment() {
        service.confirmOfflinePay("E1", "S1", "SO2", CLERK, "CASH");

        var at = ArgumentCaptor.forClass(LocalDateTime.class);
        verify(receipts).insertGroupOffline(eq("E1"), eq("S1"), anyString(), eq(3000L), eq("TWD"), eq("CASH"),
                eq("PG1"), eq("SO1"), eq(CLERK), at.capture());
        assertThat(Duration.between(at.getValue(), LocalDateTime.now(ZoneOffset.UTC)).abs())
                .isLessThan(Duration.ofMinutes(1));
        verify(orders).markPaid("PG1", PayModes.OFFLINE, "OFFLINE:" + CLERK);
        assertThat(payment.getOfflineConfirmedBy()).isEqualTo(CLERK);
    }

    /** 配送待办的收件人与订单详情同一处判断：自送给完整电话，其余只给后四位；没填的不出现 */
    @Test
    void receiversFollowTheSameMaskingAsTheOrder() {
        first.setReceiverName("王先生");
        first.setReceiverPhone("13800001234");
        first.setReceiverAddress("文三路 100 号");
        first.setFulfillment(OrdSubOrder.MERCHANT_DELIVERY);

        assertThat(service.receivers("E1", "S1", List.of("SO1", "SO2"))).containsOnlyKeys("SO1")
                .extractingByKey("SO1").isEqualTo(new OrderVO.Receiver("王先生", "13800001234", "文三路 100 号"));

        first.setFulfillment(OrdSubOrder.STORE_PICKUP);
        assertThat(service.receivers("E1", "S1", List.of("SO1")).get("SO1").phone()).isEqualTo("****1234");
    }

    @Test
    @DisplayName("银行转账、刷卡机换成收款表里的词")
    void methodsAreStoredInTheLedgersWords() {
        service.confirmOfflinePay("E1", "S1", "SO2", CLERK, "BANK_TRANSFER");
        verify(receipts).insertGroupOffline(any(), any(), any(), anyLong(), any(), eq("TRANSFER"), any(), any(), any(),
                any());
    }

    @Test
    @DisplayName("旧入口不带方式：照样转已付，不写收款行")
    void theOldEntryRecordsNothing() {
        service.confirmOfflinePay("E1", "S1", "SO2", "E1", null);
        verify(orders).markPaid("PG1", PayModes.OFFLINE, "OFFLINE:E1");
        verifyNoInteractions(receipts);
    }

    @Test
    @DisplayName("应付为 0 没有钱可记")
    void zeroAmountRecordsNothing() {
        payment.setPayAmount(0L);
        service.confirmOfflinePay("E1", "S1", "SO2", CLERK, "CASH");
        verifyNoInteractions(receipts);
    }

    @Test
    @DisplayName("已经确认过：20004，不再记")
    void confirmingAgainIsRefused() {
        payment.setStatus(OrdOrder.PAID);
        assertRefused(ErrorCode.ORDER_STATE_ILLEGAL, () -> service.confirmOfflinePay("E1", "S1", "SO2", CLERK, "CASH"));
        verifyNoInteractions(receipts, orders);
    }

    @Test
    @DisplayName("详情：收款方式用对外的词，金额是这张子单的；店内备注与顾客留言分开")
    void fullShowsTheMethodAndTheStoreRemark() {
        payment.setOfflineConfirmedAt(1L);
        payment.setOfflineConfirmedBy(CLERK);
        second.setRemark("少冰");
        second.setStoreRemark("老客人");
        when(receipts.groupOfflineMethod("E1", "PG1")).thenReturn("TRANSFER");
        MerchantQueryPort merchants = mock();
        when(merchants.staffDisplayNames("E1", Set.of(CLERK))).thenReturn(Map.of(CLERK, "小陈"));
        service.setStoreReceipts(new StoreOrderReceipts(mock(), mock(), merchants));

        var full = service.full("E1", "S1", "SO2");

        assertThat(full.payments()).singleElement().satisfies(p -> {
            assertThat(p.confirmedByName()).isEqualTo("小陈");
            assertThat(p.kind()).isEqualTo("OFFLINE");
            assertThat(p.paymentMethod()).isEqualTo("BANK_TRANSFER");
            assertThat(p.amountMinor()).isEqualTo(1000L);
            assertThat(p.confirmedBy()).isEqualTo(CLERK);
        });
        assertThat(full.remark()).isEqualTo("少冰");
        assertThat(full.storeRemark()).isEqualTo("老客人");
    }

    @Test
    @DisplayName("详情：时间线带代号与参数；加代号之前的旧行代号为空、参数是空对象，原文照旧")
    void fullShowsWhatEachLogLineWas() {
        var old = new OrdStatusLog();
        old.setLabel("已下单，待付款");
        when(logs.selectList(any())).thenReturn(List.of(old, StatusLogStore.row("SO2", "CANCELLED",
                OrderLogAction.ORDER_CANCELLED_BY_MERCHANT.note("卖完了"), OrdStatusLog.BY_MERCHANT, CLERK)));

        assertThat(service.full("E1", "S1", "SO2").operations())
                .extracting(MerchantOrderFullVO.Operation::label, MerchantOrderFullVO.Operation::action,
                        MerchantOrderFullVO.Operation::params)
                .containsExactly(tuple("已下单，待付款", null, Map.of()),
                        tuple("商家取消：卖完了", "ORDER_CANCELLED_BY_MERCHANT", Map.of("reason", "卖完了")));
    }

    @Test
    @DisplayName("详情：操作人与收款人的姓名一次取完；顾客、平台做的不取名，查不到的为空")
    void fullNamesTheStaffInOneLookup() {
        payment.setOfflineConfirmedAt(1L);
        payment.setOfflineConfirmedBy(CLERK);
        when(logs.selectList(any())).thenReturn(List.of(
                StatusLogStore.row("SO2", "WAIT_PAY", OrderLogAction.ORDER_PLACED.note(), OrdStatusLog.BY_USER, CLERK),
                StatusLogStore.row("SO2", "WAIT_FULFILL", OrderLogAction.PREPARATION_STARTED.note(),
                        OrdStatusLog.BY_MERCHANT, "SF-2"),
                StatusLogStore.row("SO2", "WAIT_FULFILL", OrderLogAction.PREPARATION_STARTED.note(),
                        OrdStatusLog.BY_MERCHANT, "E1"),
                StatusLogStore.row("SO2", "CANCELLED", OrderLogAction.PAYMENT_TIMED_OUT.note(), OrdStatusLog.BY_SYSTEM,
                        null)));
        MerchantQueryPort merchants = mock();
        when(merchants.staffDisplayNames("E1", Set.of(CLERK, "SF-2", "E1")))
                .thenReturn(Map.of(CLERK, "小陈", "SF-2", "阿明"));
        service.setStoreReceipts(new StoreOrderReceipts(mock(), mock(), merchants));

        var full = service.full("E1", "S1", "SO2");

        assertThat(full.operations()).extracting(MerchantOrderFullVO.Operation::operatorNo,
                        MerchantOrderFullVO.Operation::operatorName)
                .containsExactly(tuple(CLERK, null), tuple("SF-2", "阿明"), tuple("E1", null), tuple(null, null));
        assertThat(full.payments()).singleElement().returns(CLERK, MerchantOrderFullVO.Payment::operatorNo)
                .returns("小陈", MerchantOrderFullVO.Payment::operatorName);
        verify(merchants, times(1)).staffDisplayNames(any(), any());
    }

    @Test
    @DisplayName("详情：顾客线上自己付的没有收款人")
    void anOnlinePaymentHasNoCollector() {
        payment.setPaidAt(1L);
        payment.setPayTradeNo("T1");
        service.setStoreReceipts(new StoreOrderReceipts(mock(), mock(), mock()));

        assertThat(service.full("E1", "S1", "SO2").payments()).singleElement()
                .returns("ONLINE", MerchantOrderFullVO.Payment::kind)
                .returns(null, MerchantOrderFullVO.Payment::operatorNo)
                .returns(null, MerchantOrderFullVO.Payment::operatorName);
    }

    @Test
    @DisplayName("详情：带出这笔付款共几张子单、整笔应付；各行付款仍是这张子单的")
    void fullShowsHowManyOrdersThePaymentCovers() {
        payment.setOfflineConfirmedAt(1L);

        var full = service.full("E1", "S1", "SO2");

        assertThat(full.payGroup().orderCount()).isEqualTo(2);
        assertThat(full.payGroup().amountMinor()).isEqualTo(3000L);
        assertThat(full.payments()).singleElement().satisfies(p -> assertThat(p.amountMinor()).isEqualTo(1000L));
    }

    @Test
    @DisplayName("详情：没有合并支付单的柜台单不带这一块")
    void anOrderWithoutAPayGroupHasNone() {
        second.setPayGroupNo(null);
        assertThat(service.full("E1", "S1", "SO2").payGroup()).isNull();
    }

    @Test
    @DisplayName("店内备注只写自己那一列；去掉首尾空白，写空就是清掉")
    void remarkTouchesOnlyItsOwnColumn() {
        assertThat(service.updateRemark("E1", "S1", "SO2", " 晚点来拿 ")).isEqualTo("晚点来拿");
        assertThat(service.updateRemark("E1", "S1", "SO2", "  ")).isNull();

        @SuppressWarnings("unchecked")
        ArgumentCaptor<UpdateWrapper<OrdSubOrder>> written = ArgumentCaptor.forClass(UpdateWrapper.class);
        verify(subs, times(2)).update(any(), written.capture());
        for (var w : written.getAllValues()) {
            assertThat(w.getSqlSet()).startsWith("store_remark=").doesNotContain(",store", " remark");
        }
        assertThat(written.getAllValues().get(0).getParamNameValuePairs()).containsValue("晚点来拿");
    }

    @Test
    @DisplayName("别家店的单：找不到")
    void otherStoresOrdersAreNotFound() {
        when(subs.selectOne(any())).thenReturn(null);
        assertRefused(ErrorCode.NOT_FOUND, () -> service.updateRemark("E1", "S9", "SO2", "x"));
        assertRefused(ErrorCode.NOT_FOUND, () -> service.cancel("E1", "S9", "SO2", "缺货", CLERK));
    }

    @Test
    @DisplayName("取消：整笔交给订单服务，操作人是员工")
    void cancelHandsTheWholePaymentOver() {
        payment.setStatus(OrdOrder.WAIT_PAY);
        service.cancel("E1", "S1", "SO2", "缺货", CLERK);
        verify(orders).cancelByMerchant("PG1", "缺货", CLERK);
    }

    @Test
    @DisplayName("这笔付款还有别的门店的单：20040，什么都不做")
    void paymentsCoveringOtherStoresAreRefused() {
        when(subs.selectList(any())).thenReturn(List.of(sub(1L, "SO1", "S2"), second));
        assertRefused(ErrorCode.PAYMENT_COVERS_OTHER_STORES, () -> service.cancel("E1", "S1", "SO2", "缺货", CLERK));
        verify(orders, never()).cancelByMerchant(any(), any(), any());
    }

    @Test
    @DisplayName("柜台单、旧人工收款单、外部渠道单不从这里取消")
    void onlyOnlineOrdersCanBeCancelledHere() {
        for (String kind : List.of(Admission.STORE_SALE, Admission.MANUAL_OFFLINE, Admission.CHANNEL)) {
            second.setAdmissionKind(kind);
            assertRefused(ErrorCode.ORDER_STATE_ILLEGAL, () -> service.cancel("E1", "S1", "SO2", "缺货", CLERK));
        }
        verify(orders, never()).cancelByMerchant(any(), any(), any());
    }

    @Test
    @DisplayName("支付侧已付成功、订单还没更新：20034")
    void moneyAlreadyReceivedBlocksCancelling() {
        payment.setStatus(OrdOrder.WAIT_PAY);
        when(lifecycle.readConfirmed("PG1", null, null)).thenReturn(new SettlePort.PaymentReceipt("P1", "PG1", "B1",
                "TEST", "T1", 3000L, "TWD", "SUCCESS", null, null));
        assertRefused(ErrorCode.STORE_ORDER_COLLECTION_PENDING,
                () -> service.cancel("E1", "S1", "SO2", "缺货", CLERK));
        verify(orders, never()).cancelByMerchant(any(), any(), any());
    }

    @Test
    @DisplayName("支付侧问不到：照样取消，与顾客取消一致；待当面付款的单不去问")
    void anUnreachablePaymentSideDoesNotBlock() {
        payment.setStatus(OrdOrder.WAIT_PAY);
        when(lifecycle.readConfirmed("PG1", null, null)).thenThrow(new IllegalStateException("down"));
        service.cancel("E1", "S1", "SO2", "缺货", CLERK);
        verify(orders).cancelByMerchant("PG1", "缺货", CLERK);

        payment.setStatus(OrdOrder.WAIT_OFFLINE_PAY);
        service.cancel("E1", "S1", "SO2", "缺货", CLERK);
        verify(lifecycle).readConfirmed("PG1", null, null);
    }

    private static void assertRefused(ErrorCode code, ThrowingCallable call) {
        assertThatThrownBy(call).isInstanceOfSatisfying(BizException.class,
                e -> assertThat(e.errorCode()).isEqualTo(code));
    }

    private static OrdSubOrder sub(long id, String no, String storeNo) {
        var sub = new OrdSubOrder();
        sub.setId(id);
        sub.setTenantNo("MAIN");
        sub.setEntityNo("E1");
        sub.setStoreNo(storeNo);
        sub.setPayGroupNo("PG1");
        sub.setStoreOrderNo(no);
        sub.setStatus(OrdSubOrder.WAIT_PAY);
        sub.setAdmissionKind(Admission.LEGACY_FUNDED);
        sub.setPayAmount(1000L);
        return sub;
    }

    private static OrdOrder payment(String status) {
        var payment = new OrdOrder();
        payment.setPayGroupNo("PG1");
        payment.setUserNo("B1");
        payment.setStatus(status);
        payment.setPayAmount(3000L);
        payment.setCurrency("TWD");
        return payment;
    }
}
