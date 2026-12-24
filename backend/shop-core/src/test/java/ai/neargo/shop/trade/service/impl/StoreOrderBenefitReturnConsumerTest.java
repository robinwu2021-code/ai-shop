package ai.neargo.shop.trade.service.impl;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ai.neargo.shop.CashStepsFixture;
import ai.neargo.shop.promotion.port.OrderBenefitPortImpl;
import ai.neargo.shop.spi.marketing.CouponPort;
import ai.neargo.shop.promotion.service.OrderActivityService;
import ai.neargo.shop.spi.platform.PlatformSwitchPort;
import ai.neargo.shop.spi.trade.OrderEvents.StoreOrderRefunded;
import ai.neargo.shop.trade.mapper.TradeMappers.SubOrderMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

/** 哪些情况不退；真的退回去由 {@code MemberMarketingWithoutLegacyTablesTest} 覆盖。 */
class StoreOrderBenefitReturnConsumerTest {

    private final SubOrderMapper orders = mock(SubOrderMapper.class);
    private final OrderActivityService activities = mock(OrderActivityService.class);
    private final CouponPort coupons = mock(CouponPort.class);
    private final PlatformSwitchPort flags = mock(PlatformSwitchPort.class);
    private final ObjectMapper json = new ObjectMapper();
    private final StoreOrderBenefitReturnConsumer consumer =
            new StoreOrderBenefitReturnConsumer(orders,
                    new OrderBenefitPortImpl(activities, coupons, CashStepsFixture.taiwan(),
                        mock(ai.neargo.shop.spi.member.MemberQueryPort.class)), flags, json);

    @Test
    @DisplayName("整单退完、单已是已退款、开关开着：券和名额都退")
    void returnsBoth() {
        given(true, true);
        consume(true);
        verify(activities).release("SO1");
        verify(coupons).release("SO1");
    }

    @Test
    @DisplayName("部分退、开关关掉、单还没转成已退款：都不退")
    void keepsBothOtherwise() {
        given(true, true);
        consume(false);
        given(false, true);
        consume(true);
        given(true, false);
        consume(true);
        verifyNoInteractions(activities, coupons);
    }

    @Test
    @DisplayName("升级前排队的退款事件没有付清信息：照样能退")
    void readsEventsQueuedBeforeTheUpgrade() {
        given(true, true);
        consumer.consumePayload("EV1", "SO1", """
                {"storeOrderNo":"SO1","payGroupNo":null,"caller":"RETAIL","entityNo":"E1","storeNo":"ST1",
                 "refundNo":"RF1","refundMinor":100,"refundedMinorTotal":100,"full":true}""");
        verify(coupons).release("SO1");
    }

    @Test
    @DisplayName("退券没成：异常抛出去让事件重投，再来一次两样都补上（退回幂等，活动名额多调一次不多退）")
    void failureIsRedeliveredAndMadeUp() {
        given(true, true);
        doThrow(new IllegalStateException("券服务不可用")).doNothing().when(coupons).release("SO1");
        assertThrows(IllegalStateException.class, () -> consume(true));
        consume(true);
        verify(activities, times(2)).release("SO1");
        verify(coupons, times(2)).release("SO1");
    }

    private void given(boolean switchedOn, boolean orderRefunded) {
        when(flags.bool(eq(AfterSaleServiceImpl.FLAG_RETURN_COUPON), anyBoolean())).thenReturn(switchedOn);
        when(orders.exists(any())).thenReturn(orderRefunded);
    }

    private void consume(boolean full) {
        consumer.consumePayload("EV1", "SO1", json.writeValueAsString(
                new StoreOrderRefunded("SO1", null, "RETAIL", "E1", "ST1", "RF1", 100L, 100L, full, null,
                        "CNY", 100L, null)));
    }
}
