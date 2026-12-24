package ai.neargo.shop.message;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ai.neargo.shop.message.entity.MchNotifyPref;
import ai.neargo.shop.message.entity.MsgSceneChannel;
import ai.neargo.shop.message.mapper.MessageMappers.MchNotifyPrefMapper;
import ai.neargo.shop.message.notify.MerchantNotifyPrefs;
import ai.neargo.shop.message.notify.SceneChannelRouting;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** 门店能设哪些店员消息、没设过时开不开（TDD-打印出票与消息门店配置 §3.3）。 */
class MerchantNotifyPrefsTest {
    private final MchNotifyPrefMapper mapper = mock(MchNotifyPrefMapper.class);
    private final SceneChannelRouting routing = mock(SceneChannelRouting.class);
    private final MerchantNotifyPrefs prefs = new MerchantNotifyPrefs(mapper, routing);
    private final List<MsgSceneChannel> platform = new ArrayList<>();

    @BeforeEach
    void platformAllowsEverything() {
        for (String scene : List.of(NotifyScene.SUB_ORDER_PAID, NotifyScene.AFTER_SALE_APPLIED, NotifyScene.REVIEW_CREATED,
                NotifyScene.COLLECTION_RECEIVED, NotifyScene.SERVICE_TASK_NOTICE, NotifyScene.SERVICE_SCHEDULE_NOTICE,
                NotifyScene.SERVICE_TRADE_EXCEPTION))
            for (String channel : MchNotifyPref.SWITCHABLE) platform.add(cell(scene, channel));
        when(routing.list()).thenReturn(platform);
        when(routing.enabled(any(), any(), any())).thenReturn(true);
    }

    private static MsgSceneChannel cell(String scene, String channel) {
        var row = new MsgSceneChannel();
        row.setSceneCode(scene);
        row.setAudience(MsgSceneChannel.AUD_B_STAFF);
        row.setChannel(channel);
        row.setEnabled(true);
        return row;
    }

    private static MchNotifyPref saved(String scene, String channel, boolean on) {
        var row = new MchNotifyPref();
        row.setScene(scene);
        row.setChannel(channel);
        row.setEnabled(on);
        return row;
    }

    @Test
    void onlyChannelsThatReallySendAreListed() {
        var items = prefs.settable("S", false);
        assertEquals(List.of(NotifyScene.SUB_ORDER_PAID, NotifyScene.COLLECTION_RECEIVED, NotifyScene.AFTER_SALE_APPLIED,
                NotifyScene.REVIEW_CREATED), List.copyOf(items.keySet()));
        assertEquals(MchNotifyPref.SWITCHABLE, List.copyOf(items.get(NotifyScene.SUB_ORDER_PAID).keySet()));
        assertEquals(Set.of("WXSUB", "SMS", "PUSH"), items.get(NotifyScene.AFTER_SALE_APPLIED).keySet());
        assertEquals(Set.of("WXSUB", "PUSH"), items.get(NotifyScene.REVIEW_CREATED).keySet());
    }

    @Test
    void serviceStoresAlsoGetTheirOwnThree() {
        var items = prefs.settable("S", true);
        assertEquals(7, items.size());
        assertEquals(Map.of("PUSH", true), items.get(NotifyScene.SERVICE_TASK_NOTICE));
    }

    @Test
    void aChannelThePlatformTurnedOffIsNotOfferedAndAnEmptyOneDisappears() {
        platform.removeIf(r -> r.getSceneCode().equals(NotifyScene.COLLECTION_RECEIVED));
        platform.stream().filter(r -> r.getSceneCode().equals(NotifyScene.REVIEW_CREATED)
                && r.getChannel().equals("WXSUB")).forEach(r -> r.setEnabled(false));
        var items = prefs.settable("S", false);
        assertFalse(items.containsKey(NotifyScene.COLLECTION_RECEIVED));
        assertEquals(Set.of("PUSH"), items.get(NotifyScene.REVIEW_CREATED).keySet());
    }

    @Test
    void untouchedStoresKeepWhatTheyHadSoCollectionPushStartsOff() {
        assertEquals(Map.of("PUSH", false), prefs.settable("S", false).get(NotifyScene.COLLECTION_RECEIVED));
        assertFalse(prefs.on("S", NotifyScene.COLLECTION_RECEIVED, "PUSH"));
        assertFalse(prefs.on(null, NotifyScene.COLLECTION_RECEIVED, "PUSH"));
        assertTrue(prefs.on("S", NotifyScene.SUB_ORDER_PAID, "PUSH"));
        assertTrue(prefs.on(null, NotifyScene.AFTER_SALE_APPLIED, "PUSH"));
    }

    @Test
    void whatTheStoreChoseWins() {
        when(mapper.selectList(any())).thenReturn(List.of(saved(NotifyScene.COLLECTION_RECEIVED, "PUSH", true),
                saved(NotifyScene.SUB_ORDER_PAID, "SMS", false)));
        var items = prefs.settable("S", false);
        assertTrue(items.get(NotifyScene.COLLECTION_RECEIVED).get("PUSH"));
        assertFalse(items.get(NotifyScene.SUB_ORDER_PAID).get("SMS"));
        when(mapper.selectOne(any())).thenReturn(saved(NotifyScene.COLLECTION_RECEIVED, "PUSH", true));
        assertTrue(prefs.on("S", NotifyScene.COLLECTION_RECEIVED, "PUSH"));
        when(routing.enabled(any(), any(), any())).thenReturn(false);
        assertFalse(prefs.on("S", NotifyScene.COLLECTION_RECEIVED, "PUSH"), "平台关了，门店开也不发");
    }

    @Test
    void customerMessagesListOnlyWhatThisStoreCanTurnOff() {
        for (String scene : List.of(NotifyScene.ORDER_PAID, NotifyScene.ORDER_ARRIVED, NotifyScene.ENTITLEMENT_USED,
                NotifyScene.ENTITLEMENT_GRANTED, NotifyScene.NEW_GOODS_ON_SALE, NotifyScene.SERVICE_PAYMENT_NOTICE))
            for (String channel : MchNotifyPref.SWITCHABLE) {
                var row = cell(scene, channel);
                row.setAudience(MsgSceneChannel.AUD_C_USER);
                platform.add(row);
            }
        var items = prefs.customerSettable("S", false);
        assertEquals(List.of(NotifyScene.ORDER_PAID, NotifyScene.ORDER_ARRIVED, NotifyScene.ENTITLEMENT_USED),
                List.copyOf(items.keySet()));
        assertEquals(Map.of("PUSH", true), items.get(NotifyScene.ORDER_PAID));
        assertEquals(Map.of("WXSUB", true, "PUSH", true), items.get(NotifyScene.ORDER_ARRIVED));
        assertEquals(Map.of("PUSH", false), items.get(NotifyScene.ENTITLEMENT_USED));
        assertTrue(prefs.customerSettable("S", true).containsKey(NotifyScene.SERVICE_PAYMENT_NOTICE));
        assertFalse(prefs.settable("S", true).containsKey(NotifyScene.ORDER_PAID), "顾客的不混进店员的");
    }

    @Test
    void aStoreCanOnlyBeStricterThanThePlatformForCustomers() {
        assertTrue(prefs.onCustomer(Set.of("S"), NotifyScene.ORDER_ARRIVED, "PUSH"));
        assertTrue(prefs.onCustomer(Set.of(), NotifyScene.ORDER_ARRIVED, "PUSH"), "查不出门店照平台");
        assertFalse(prefs.onCustomer(Set.of("S"), NotifyScene.ENTITLEMENT_USED, "PUSH"), "没设过不推");
        when(mapper.selectOne(any())).thenReturn(saved(NotifyScene.ORDER_ARRIVED, "PUSH", false));
        assertFalse(prefs.onCustomer(Set.of("S"), NotifyScene.ORDER_ARRIVED, "PUSH"));
        when(mapper.selectOne(any())).thenReturn(saved(NotifyScene.ORDER_ARRIVED, "PUSH", false), (MchNotifyPref) null);
        assertTrue(prefs.onCustomer(List.of("S", "S2"), NotifyScene.ORDER_ARRIVED, "PUSH"), "合并付款里有一家没关就发");
        when(mapper.selectOne(any())).thenReturn(saved(NotifyScene.ORDER_ARRIVED, "PUSH", true));
        when(routing.enabled(any(), any(), any())).thenReturn(false);
        assertFalse(prefs.onCustomer(Set.of("S"), NotifyScene.ORDER_ARRIVED, "PUSH"), "平台关了，门店开也不发");
    }

    @Test
    void afterSaleHasNoMailOrGroupMessage() {
        assertFalse(MerchantNotifyPrefs.sends(NotifyScene.AFTER_SALE_APPLIED, "MAIL"));
        assertFalse(MerchantNotifyPrefs.sends(NotifyScene.ORDER_PAID, "SMS"));
        assertFalse(MerchantNotifyPrefs.sends(NotifyScene.NEW_GOODS_ON_SALE, "WXSUB"), "不属于哪家店");
        assertTrue(MerchantNotifyPrefs.sends(NotifyScene.SERVICE_TASK_NOTICE, "PUSH"));
    }
}
