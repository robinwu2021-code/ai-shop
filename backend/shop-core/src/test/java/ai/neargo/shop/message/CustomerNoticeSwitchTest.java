package ai.neargo.shop.message;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ai.neargo.shop.event.SysOutbox;
import ai.neargo.shop.message.notify.MerchantNotifyPrefs;
import ai.neargo.shop.message.notify.PushSender;
import ai.neargo.shop.message.notify.SceneChannelRouting;
import ai.neargo.shop.message.notify.ShipRecipientNotify;
import ai.neargo.shop.message.notify.WxSubscribeSender;
import ai.neargo.shop.spi.trade.SubOrderBuyerPort;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import tools.jackson.databind.ObjectMapper;

/** 每一种顾客消息都看那张单所在门店的开关；站内信不受影响（TDD-打印出票与消息门店配置 §3.4）。 */
class CustomerNoticeSwitchTest {
    private final MessageService messages = mock(MessageService.class);
    private final PushSender push = mock(PushSender.class);
    private final WxSubscribeSender wx = mock(WxSubscribeSender.class);
    private final SceneChannelRouting routing = mock(SceneChannelRouting.class);
    private final MerchantNotifyPrefs prefs = mock(MerchantNotifyPrefs.class);
    private final SubOrderBuyerPort orders = mock(SubOrderBuyerPort.class);
    private final ShipRecipientNotify ship = mock(ShipRecipientNotify.class);
    private final NotificationConsumer consumer = new NotificationConsumer(messages, wx, push, null, null, routing,
            new ObjectMapper(), orders, null, prefs, null, null, null, null, ship);

    @BeforeEach
    void platformOpensEverything() {
        when(routing.enabled(any(), any(), any())).thenReturn(true);
        when(orders.buyerOf("O1")).thenReturn(Optional.of(new SubOrderBuyerPort.Buyer("U", "P1")));
        when(orders.storesOf(Set.of("O1"))).thenReturn(Set.of("S"));
    }

    private void consume(String scene, String aggregate, String payload) {
        var event = new SysOutbox();
        event.setEventNo("EV");
        event.setEventType(scene);
        event.setAggregateId(aggregate);
        event.setPayload(payload.replace('`', '"'));
        consumer.consume(event);
    }

    /** 最后一栏：开着时发几条微信。 */
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "ORDER_PAID                    | O1  | {`userNo`:`U`} | 0",
        "ORDER_ARRIVED                 | O1  | {`userNo`:`U`,`subOrderNos`:[`O1`]} | 1",
        "SUB_ORDER_COMPLETED           | O1  | {`userNo`:`U`,`subOrderNo`:`O1`} | 0",
        "SUB_ORDER_FULFILLMENT_CHANGED | O1  | {`userNo`:`U`,`storeNo`:`S`} | 0",
        "SUB_ORDER_SHIPPED             | O1  | {`userNo`:`U`,`subOrderNo`:`O1`} | 1",
        "WAYBILL_PROGRESSED            | W1  | {`bizRef`:`O1`,`profile`:`SELF`,`status`:`DELIVERING`} | 1",
        "WAYBILL_SIGNED                | W1  | {`bizRef`:`O1`,`profile`:`SELF`} | 1",
        "AFTER_SALE_REFUNDED           | A1  | {`userNo`:`U`,`storeNo`:`S`} | 1",
        "AFTER_SALE_REJECTED           | A1  | {`userNo`:`U`,`subOrderNo`:`O1`} | 1",
        "AFTER_SALE_RETURN_WAIT        | A1  | {`userNo`:`U`,`subOrderNo`:`O1`} | 1",
        "GROUP_FORMED                  | G1  | {`userNos`:[`U`],`orderNos`:{`U`:`O1`}} | 1",
        "GROUP_FAILED                  | G1  | {`userNos`:[`U`],`orderNos`:{`U`:`O1`}} | 1"
    })
    void theStoreSwitchDecides(String scene, String aggregate, String payload, int wechat) {
        consume(scene, aggregate, payload);
        verify(messages).push(eq("U"), anyString(), anyString(), anyString(), anyString(), anyString());
        verifyNoInteractions(push, wx);

        when(prefs.onCustomer(eq(Set.of("S")), eq(scene), anyString())).thenReturn(true);
        consume(scene, aggregate, payload);
        verify(push).notify(eq("USER"), eq("U"), anyString(), anyString(), anyString());
        assertEquals(wechat, mockingDetails(wx).getInvocations().size());
    }

    @Test
    void groupMembersFollowTheirOwnStore() {
        when(orders.storesOf(Set.of("O2"))).thenReturn(Set.of("S2"));
        when(prefs.onCustomer(eq(Set.of("S2")), anyString(), anyString())).thenReturn(true);
        consume("GROUP_FORMED", "G1", "{`userNos`:[`U`,`U2`],`orderNos`:{`U`:`O1`,`U2`:`O2`}}");
        verify(push).notify(eq("USER"), eq("U2"), anyString(), anyString(), anyString());
        assertEquals(1, mockingDetails(push).getInvocations().stream()
                .filter(i -> i.getMethod().getName().equals("notify")).count());
    }

    /** 升级时还在路上的旧事件没有团员单号：照平台。 */
    @Test
    void olderGroupEventsFollowThePlatform() {
        when(prefs.onCustomer(eq(Set.of()), anyString(), anyString())).thenReturn(true);
        consume("GROUP_FAILED", "G1", "{`userNos`:[`U`]}");
        verify(push).notify(eq("USER"), eq("U"), anyString(), anyString(), anyString());
    }

    /** 门店查不出来：照平台设定发，站内信、推送、微信都在。 */
    @Test
    void anUnreadableStoreFallsBackToThePlatform() {
        when(orders.storesOf(any())).thenThrow(new IllegalStateException("db down"));
        consume("ORDER_ARRIVED", "O1", "{`userNo`:`U`,`subOrderNos`:[`O1`]}");
        verify(messages).push(eq("U"), anyString(), anyString(), anyString(), anyString(), anyString());
        verify(push).notify(eq("USER"), eq("U"), anyString(), anyString(), anyString());
        assertEquals(1, mockingDetails(wx).getInvocations().size());
        verify(orders).storesOf(any());
    }

    /** 平台关着的，查不出门店也不发。 */
    @Test
    void anUnreadableStoreDoesNotOverrideThePlatform() {
        when(routing.enabled(any(), any(), any())).thenReturn(false);
        when(orders.storesOf(any())).thenThrow(new IllegalStateException("db down"));
        consume("ORDER_ARRIVED", "O1", "{`userNo`:`U`,`subOrderNos`:[`O1`]}");
        verifyNoInteractions(push, wx);
    }

    /** 快递发货：读开关失败，收件人的物流短信照发。 */
    @Test
    void anUnreadableSwitchDoesNotLoseTheRecipientsShippingSms() {
        when(prefs.onCustomer(any(), any(), any())).thenThrow(new IllegalStateException("db down"));
        consume("SUB_ORDER_SHIPPED", "O1", "{`userNo`:`U`,`subOrderNo`:`O1`,`expressNo`:`SF1`}");
        verify(messages).push(eq("U"), anyString(), anyString(), anyString(), anyString(), anyString());
        verify(push).notify(eq("USER"), eq("U"), anyString(), anyString(), anyString());
        verify(ship).notify("O1");
    }

    /** 拼团：前一个人的店查不出来，后面的人照收，也照看自己那家店。 */
    @Test
    void oneMembersFailureDoesNotStopTheRestOfTheGroup() {
        when(orders.storesOf(Set.of("O1"))).thenThrow(new IllegalStateException("db down"));
        when(orders.storesOf(Set.of("O2"))).thenReturn(Set.of("S2"));
        when(orders.storesOf(Set.of("O3"))).thenReturn(Set.of("S3"));
        when(prefs.onCustomer(eq(Set.of("S2")), anyString(), anyString())).thenReturn(true);
        consume("GROUP_FORMED", "G1", "{`userNos`:[`U`,`U2`,`U3`],`orderNos`:{`U`:`O1`,`U2`:`O2`,`U3`:`O3`}}");
        for (String user : new String[] {"U", "U2", "U3"}) {
            verify(messages).push(eq(user), anyString(), anyString(), anyString(), anyString(), anyString());
        }
        verify(push).notify(eq("USER"), eq("U"), anyString(), anyString(), anyString());
        verify(push).notify(eq("USER"), eq("U2"), anyString(), anyString(), anyString());
        verify(push, never()).notify(eq("USER"), eq("U3"), anyString(), anyString(), anyString());
        assertEquals(2, mockingDetails(wx).getInvocations().size());
    }
}
