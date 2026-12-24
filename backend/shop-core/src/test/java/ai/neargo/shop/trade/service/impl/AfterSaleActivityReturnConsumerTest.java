package ai.neargo.shop.trade.service.impl;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ai.neargo.shop.spi.marketing.OrderBenefitPort;
import ai.neargo.shop.spi.platform.PlatformSwitchPort;
import ai.neargo.shop.spi.trade.OrderEvents.AfterSaleRefunded;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.mapper.TradeMappers.SubOrderMapper;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

/** 哪些情况退、按哪个单号退；真的退回去由 {@code MemberMarketingWithoutLegacyTablesTest} 覆盖。 */
class AfterSaleActivityReturnConsumerTest {

    private final SubOrderMapper orders = mock(SubOrderMapper.class);
    private final OrderBenefitPort benefits = mock(OrderBenefitPort.class);
    private final PlatformSwitchPort flags = mock(PlatformSwitchPort.class);
    private final ObjectMapper json = new ObjectMapper();
    private final AfterSaleActivityReturnConsumer consumer =
            new AfterSaleActivityReturnConsumer(orders, benefits, flags, json);

    @Test
    @DisplayName("一次付款里的单都退完：整笔占的名额都退；券不归这里管")
    void wholeGroup() {
        given(true, order("SO1", "PG1", OrdSubOrder.REFUNDED), order("SO2", "PG1", OrdSubOrder.CANCELLED));
        consume(true);
        verify(benefits).releaseActivities("PG1");
        verify(benefits, never()).releaseCoupon(any());
    }

    @Test
    @DisplayName("别家的单还没退：只退这一张占的")
    void onlyThisStore() {
        given(true, order("SO1", "PG1", OrdSubOrder.REFUNDED), order("SO2", "PG1", OrdSubOrder.WAIT_FULFILL));
        consume(true);
        verify(benefits).releaseActivities("PG1", "SO1");
        verify(benefits, never()).releaseActivities("PG1");
    }

    @Test
    @DisplayName("没有合并支付单的门店单：按门店订单号退")
    void withoutPayGroup() {
        given(true, order("SO1", null, OrdSubOrder.REFUNDED));
        consume(true);
        verify(benefits).releaseActivities("SO1");
    }

    @Test
    @DisplayName("部分退、升级前没带是否退完的事件、开关关掉、单还没转成已退款：都不退")
    void keepsOtherwise() {
        given(true, order("SO1", "PG1", OrdSubOrder.REFUNDED));
        consume(false);
        consume(null);
        given(false, order("SO1", "PG1", OrdSubOrder.REFUNDED));
        consume(true);
        given(true, order("SO1", "PG1", OrdSubOrder.WAIT_FULFILL));
        consume(true);
        verifyNoInteractions(benefits);
    }

    private static OrdSubOrder order(String no, String payGroupNo, String status) {
        var o = new OrdSubOrder();
        o.setStoreOrderNo(no);
        o.setPayGroupNo(payGroupNo);
        o.setStatus(status);
        return o;
    }

    private void given(boolean switchedOn, OrdSubOrder... group) {
        when(flags.bool(eq(AfterSaleServiceImpl.FLAG_RETURN_COUPON), anyBoolean())).thenReturn(switchedOn);
        when(orders.selectOne(any())).thenReturn(group[0]);
        when(orders.selectList(any())).thenReturn(List.of(group));
    }

    private void consume(Boolean full) {
        consumer.consumePayload("EV1", "AS1", json.writeValueAsString(
                new AfterSaleRefunded("AS1", "SO1", "U1", 100L, "E1", "ST1", full, "CNY", 100L, 1L)));
    }
}
