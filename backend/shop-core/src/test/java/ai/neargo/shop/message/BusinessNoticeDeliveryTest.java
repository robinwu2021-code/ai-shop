package ai.neargo.shop.message;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import ai.neargo.shop.event.SysOutbox;
import ai.neargo.shop.message.MessageService.BizRef;
import ai.neargo.shop.message.entity.MsgMessage;
import ai.neargo.shop.message.entity.MsgSceneChannel;
import ai.neargo.shop.message.notify.MerchantNotifyPrefs;
import ai.neargo.shop.message.notify.PushSender;
import ai.neargo.shop.message.notify.SceneChannelRouting;
import ai.neargo.shop.spi.notify.BusinessNotice;
import ai.neargo.shop.spi.user.MerchantQueryPort;
import ai.neargo.shop.spi.user.MerchantStaffPort;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

/** 行业给好文案的通知怎么送（TDD-美业通知提醒与单据打印 AC1、AC4、AC11）。 */
class BusinessNoticeDeliveryTest {
    private final MessageService messages = mock(MessageService.class);
    private final PushSender push = mock(PushSender.class);
    private final MerchantStaffPort staff = mock(MerchantStaffPort.class);
    private final SceneChannelRouting routing = mock(SceneChannelRouting.class);
    private final MerchantNotifyPrefs prefs = mock(MerchantNotifyPrefs.class);
    private final ObjectMapper json = new ObjectMapper();
    private final NotificationConsumer consumer = new NotificationConsumer(messages, null, push, staff, null, routing,
            json, null, null, prefs, null, null, null, null, null);

    private void consume(BusinessNotice notice) {
        var event = new SysOutbox();
        event.setEventNo("BTNO1");
        event.setEventType(notice.eventType());
        event.setPayload(json.writeValueAsString(notice));
        consumer.consume(event);
    }

    @Test
    void customerNoticeNamesTheStoreAndPushesWhenTheSceneIsOn() {
        var merchants = mock(MerchantQueryPort.class);
        when(merchants.storeNames(any())).thenReturn(Map.of("S", "小林美髮"));
        consumer.setMerchants(merchants);
        when(routing.enabled(BusinessNotice.SERVICE_APPOINTMENT, MsgSceneChannel.AUD_C_USER, MsgSceneChannel.CH_PUSH))
                .thenReturn(true);
        when(prefs.onCustomer(Set.of("S"), BusinessNotice.SERVICE_APPOINTMENT, MsgSceneChannel.CH_PUSH)).thenReturn(true);
        consume(new BusinessNotice(BusinessNotice.SERVICE_APPOINTMENT, "E", "S", "U1", null, null, "預約已確認", "明天見",
                "APPOINTMENT", "A1"));
        verify(messages).pushTo(eq(MsgMessage.RECEIVER_USER), eq("U1"), anyString(), eq("預約已確認"),
                eq("【小林美髮】明天見"), isNull(), eq("BTNO1"), eq(new BizRef("APPOINTMENT", "A1", "S", "E")));
        verify(push).notify(MsgMessage.RECEIVER_USER, "U1", "預約已確認", "【小林美髮】明天見", null);
    }

    /** 没有门店号的通知照平台，不能因此发不出去。 */
    @Test
    void customerNoticeWithoutAStoreFollowsThePlatform() {
        when(routing.enabled(any(), any(), any())).thenReturn(true);
        when(prefs.onCustomer(Set.of(), BusinessNotice.SERVICE_PAYMENT, MsgSceneChannel.CH_PUSH)).thenReturn(true);
        consume(new BusinessNotice(BusinessNotice.SERVICE_PAYMENT, "E", null, "U1", null, null, "已退款", "原路退回",
                "PAYMENT", "P1"));
        verify(push).notify(MsgMessage.RECEIVER_USER, "U1", "已退款", "原路退回", null);
    }

    @Test
    void staffNoticeReachesNamedPeopleAndRolesOnceEach() {
        when(staff.staffUserNos("E", Set.of("MANAGER"))).thenReturn(List.of("OWNER", "M1"));
        when(staff.personnelUserNos("E", Set.of("P1"))).thenReturn(List.of("M1", "M2"));
        consume(new BusinessNotice(BusinessNotice.SERVICE_TASK, "E", "S", null, List.of("P1"), List.of("MANAGER"),
                "標題", "內容", "WORK_ORDER", "W1"));
        for (String user : List.of("OWNER", "M1", "M2")) {
            verify(messages).pushTo(eq(MsgMessage.RECEIVER_STAFF), eq(user), anyString(), eq("標題"), eq("內容"),
                    isNull(), eq("BTNO1:" + user), any());
        }
        verifyNoMoreInteractions(messages);
        // 门店没开推送
        verify(push, never()).notify(any(), any(), any(), any(), any());
    }
}
