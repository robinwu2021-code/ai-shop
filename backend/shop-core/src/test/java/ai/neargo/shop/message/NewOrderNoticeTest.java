package ai.neargo.shop.message;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ai.neargo.shop.event.SysOutbox;
import ai.neargo.shop.message.notify.MerchantNotifyPrefs;
import ai.neargo.shop.message.notify.PushSender;
import ai.neargo.shop.message.notify.SceneChannelRouting;
import ai.neargo.shop.message.notify.WeComOrderAlert;
import ai.neargo.shop.spi.trade.OrderEvents;
import ai.neargo.shop.spi.trade.SubOrderBuyerPort;
import ai.neargo.shop.spi.trade.SubOrderBuyerPort.Placement;
import ai.neargo.shop.spi.user.MerchantQueryPort;
import ai.neargo.shop.spi.user.MerchantStaffPort;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.ObjectMapper;

/** 付清后提醒店员的「新订单」：按履约方式说话，台港澳用繁体，餐饮结帐单不提醒（X40）。 */
class NewOrderNoticeTest {
    private final MessageService messages = mock(MessageService.class);
    private final PushSender push = mock(PushSender.class);
    private final MerchantStaffPort staff = mock(MerchantStaffPort.class);
    private final MerchantNotifyPrefs prefs = mock(MerchantNotifyPrefs.class);
    private final SubOrderBuyerPort orders = mock(SubOrderBuyerPort.class);
    private final WeComOrderAlert group = mock(WeComOrderAlert.class);
    private final MerchantQueryPort merchants = mock(MerchantQueryPort.class);
    private final ObjectMapper json = new ObjectMapper();

    private void paid(String market, Placement placement) {
        var consumer = new NotificationConsumer(messages, null, push, staff, null, mock(SceneChannelRouting.class),
                json, orders, group, prefs, null, null, null, null, null);
        consumer.setMerchants(merchants);
        when(merchants.marketOf("E")).thenReturn(market);
        when(orders.placementOf("O")).thenReturn(Optional.ofNullable(placement));
        when(staff.staffUserNos(eq("E"), any())).thenReturn(List.of("U"));
        when(prefs.on("S", "SUB_ORDER_PAID", "PUSH")).thenReturn(true);
        when(prefs.on("S", "SUB_ORDER_PAID", "WEBHOOK")).thenReturn(true);
        var event = new SysOutbox();
        event.setEventNo("EV");
        event.setEventType("SUB_ORDER_PAID");
        event.setPayload(json.writeValueAsString(new OrderEvents.SubOrderPaid("O", "G", "E", "S", null, 100L)));
        consumer.consume(event);
    }

    private String[] sent() {
        var title = ArgumentCaptor.forClass(String.class);
        var body = ArgumentCaptor.forClass(String.class);
        verify(messages).pushTo(any(), eq("U"), anyString(), title.capture(), body.capture(), anyString(),
                anyString(), any());
        verify(push).notify(any(), eq("U"), eq(title.getValue()), eq(body.getValue()), anyString());
        return new String[] {title.getValue(), body.getValue()};
    }

    @ParameterizedTest
    @CsvSource({
        "NEIGHBOR_PICKUP, 有新的订单待备货，记得按时送到自提点",
        "STORE_PICKUP, 有新的自取单，请准备好等顾客来取",
        "MERCHANT_DELIVERY, 有新的配送单，请准备好按时送达",
        "EXPRESS, 有新的快递单，请尽快发货",
        "DINE_IN, 有新的堂食单，请备餐",
        "STORE_VERIFY, 有新的到店服务单，请留意顾客到店",
        "APPOINTMENT, 有新的预约单，请按约定时间安排",
        "CHANNEL_DELIVERY, 有新的订单，请及时处理",
        ", 门店有一笔新的成交"
    })
    void bodyFollowsTheFulfillment(String fulfillment, String body) {
        paid("CN", new Placement(fulfillment, false));
        assertThat(sent()).containsExactly("新订单", body);
    }

    @ParameterizedTest
    @CsvSource({"TW", "HK", "MO"})
    void traditionalChineseMarkets(String market) {
        paid(market, new Placement("DINE_IN", false));
        assertThat(sent()).containsExactly("新訂單", "有新的內用單，請備餐");
    }

    @Test
    void unknownOrderAndMarketStillReminds() {
        paid(null, null);
        assertThat(sent()).containsExactly("新订单", "有新的订单，请及时处理");
    }

    @Test
    void foodManagersAndCashiersOfThatStoreHearAboutNewOrders() {
        when(staff.storeStaffUserNos("E", "S", Set.of("SYS_FNB_MANAGER", "SYS_FNB_CASHIER"))).thenReturn(List.of("FM", "FC", "U"));
        paid("TW", new Placement("DINE_IN", false));
        for (String who : List.of("U", "FM", "FC"))
            verify(messages).pushTo(any(), eq(who), anyString(), anyString(), anyString(), anyString(), anyString(), any());
    }

    @Test
    void afterSaleTellsTheFoodManagerButNotTheCashierAndReviewsStayAsTheyWere() {
        var consumer = new NotificationConsumer(messages, null, push, staff, null, mock(SceneChannelRouting.class),
                json, orders, group, prefs, null, null, null, null, null);
        when(staff.staffUserNos(eq("E"), any())).thenReturn(List.of("U"));
        when(staff.storeStaffUserNos("E", "S", Set.of("SYS_FNB_MANAGER"))).thenReturn(List.of("FM"));
        for (String type : List.of("AFTER_SALE_APPLIED", "REVIEW_CREATED")) {
            var event = new SysOutbox();
            event.setEventNo(type);
            event.setEventType(type);
            event.setAggregateId("A");
            event.setPayload("{\"entityNo\":\"E\",\"storeNo\":\"S\",\"rating\":5}");
            consumer.consume(event);
        }
        verify(messages).pushTo(any(), eq("FM"), anyString(), eq("新的售后申请"), anyString(), anyString(), anyString(), any());
        verify(staff, times(1)).storeStaffUserNos(any(), any(), any());
        verify(messages, times(2)).pushTo(any(), eq("U"), anyString(), anyString(), anyString(), anyString(), anyString(), any());
    }

    @Test
    void foodCheckoutBillIsNotANewOrder() {
        paid("TW", new Placement("DINE_IN", true));
        verifyNoInteractions(messages, push, group);
    }
}
