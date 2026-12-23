package ai.neargo.shop.paybridge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.CashSteps;
import ai.neargo.shop.payclient.port.TaiwanMarketPort;
import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.pay.biz.PayBizFacade.CollectView;
import ai.neargo.shop.paybridge.port.StoreOrderCollectionPortImpl;
import ai.neargo.shop.payclient.BizPaymentAppService;
import ai.neargo.shop.spi.trade.StoreOrderCollectionPort.LinkCommand;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.mapper.TradeMappers;
import ai.neargo.shop.trade.service.CollectionAttempts;
import ai.neargo.shop.trade.service.CollectionEntry;
import ai.neargo.shop.trade.service.StoreOrderSettlementService;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

/**
 * 行业代顾客要门店订单付款链接（TDD-美业结账改走零售门店订单 S9、R4）：走门店订单出码的同一套校验与收款尝试，
 * 但照立牌收款不带操作员 —— 顾客会话里的 userNo 不能当店员传给 near-pay。
 */
class StoreOrderCollectionPortImplTest {

    private final TradeMappers.SubOrderMapper subOrders = mock(TradeMappers.SubOrderMapper.class);
    private final StoreOrderSettlementService settlements = mock(StoreOrderSettlementService.class);
    private final CollectionAttempts attempts = mock(CollectionAttempts.class);
    private final BizPaymentAppService pay = mock(BizPaymentAppService.class);
    private final StoreOrderCollectionPortImpl port = new StoreOrderCollectionPortImpl(new StoreOrderCollectionService(
            subOrders, settlements,
            new StaticListableBeanFactory(Map.of("a", attempts)).getBeanProvider(CollectionAttempts.class), pay,
            new CashSteps(new TaiwanMarketPort())));
    private final long expireAt = Instant.parse("2026-12-21T10:30:00Z").toEpochMilli();

    @BeforeEach
    void aBeautyStoreSaleAwaitingPayment() {
        var sub = new OrdSubOrder();
        sub.setStoreOrderNo("OS1");
        sub.setEntityNo("E1");
        sub.setStoreNo("S1");
        sub.setCaller("BEAUTY");
        sub.setAdmissionKind("STORE_SALE");
        sub.setStatus(OrdSubOrder.WAIT_PAY);
        sub.setCurrency("TWD");
        sub.setPayAmount(80000L);
        when(subOrders.selectOne(any())).thenReturn(sub);
        when(attempts.begin(anyString(), anyString(), anyString(), anyString(), anyString(), anyLong(), anyString(), any(), any()))
                .thenAnswer(a -> new CollectionAttempts.Begun(a.getArgument(4), false, null, null));
        when(pay.collectStoreOrderUnattended(anyString(), anyLong(), anyString(), any(), anyString(), any()))
                .thenReturn(new CollectView("PO1", "tok", expireAt, "https://pay/c/tok", 80000L, "TWD", "店", "店"));
    }

    @Test
    void linkDelegatesToStoreOrderCollectionWithoutOperator() {
        DataScopeContext.set(LoginUser.merchantByUser("U-CUSTOMER", "顧客").dataScope());
        try {
            var link = port.link(new LinkCommand("E1", "S1", "OS1", "REQ-1", 30));
            assertThat(DataScopeContext.isSkipped()).isFalse();
            assertThat(link.storeOrderNo()).isEqualTo("OS1");
            assertThat(link.payOrderNo()).isEqualTo("PO1");
            assertThat(link.payUrl()).isEqualTo("https://pay/c/tok");
            assertThat(link.expireAt()).isEqualTo(OffsetDateTime.ofInstant(Instant.ofEpochMilli(expireAt), ZoneOffset.UTC));
        } finally {
            DataScopeContext.clear();
        }
        String out = StoreOrderCollectionService.outOrderNo("S1", "OS1", "REQ-1");
        verify(pay).collectStoreOrderUnattended("S1", 80000L, "OS1", 30, out, null);
        verify(pay, never()).collectStoreOrder(any(), anyLong(), any(), any(), any(), any(), any());
        // 收款尝试按付款链接入口占位，操作员记 SYSTEM（不是顾客）
        verify(attempts).begin(eq("E1"), eq("S1"), eq("OS1"), eq(CollectionEntry.LINK), eq(out), eq(80000L), eq("TWD"),
                any(), eq(StoreOrderCollectionService.UNATTENDED));
        verify(attempts).created(eq(out), eq("PO1"), any());
    }
}
