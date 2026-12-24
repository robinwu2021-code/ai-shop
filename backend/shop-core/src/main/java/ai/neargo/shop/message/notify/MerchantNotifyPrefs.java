package ai.neargo.shop.message.notify;

import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.message.NotifyScene;
import ai.neargo.shop.message.entity.MchNotifyPref;
import ai.neargo.shop.message.entity.MsgSceneChannel;
import ai.neargo.shop.message.mapper.MessageMappers.MchNotifyPrefMapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * 门店自己的通知开关，与平台总闸**串联**
 * （TDD-来单四渠道与商家通知设置 §2.2）。
 *
 * <pre>
 *   平台 notify_scene_channel（运营配，总闸）
 *     × 门店 mch_notify_pref（店主配，分闸）
 *     = 这条通道发不发
 * </pre>
 *
 * <p><b>商家级只能更严</b>：平台关掉的，商家开着也不发。
 * 反过来会让运营的全局停发（比如某条通道出故障时）被商家的配置绕过。
 *
 * <p><b>缺行 = 开</b>。见 {@link MchNotifyPref} 的类注释 —— 反过来的话这张表一建，
 * 存量商家当天就一条来单提醒都收不到，而且没有任何报错。例外是 {@link NotifyScene#OPT_IN}：缺行 = 关。
 */
@Service
public class MerchantNotifyPrefs {

    /** 一件消息，和代码里真的会发的通道。 */
    private record Item(String scene, List<String> channels) {
    }

    /** 门店能设的店员消息，顺序即页面顺序。加一条通道的发送代码，就在这里加上，页面才会列出来。 */
    private static final List<Item> STAFF_SCENES = List.of(
            new Item(NotifyScene.SUB_ORDER_PAID, MchNotifyPref.SWITCHABLE),
            new Item(NotifyScene.COLLECTION_RECEIVED, List.of(MchNotifyPref.CH_PUSH)),
            new Item(NotifyScene.AFTER_SALE_APPLIED,
                    List.of(MchNotifyPref.CH_WXSUB, MchNotifyPref.CH_SMS, MchNotifyPref.CH_PUSH)),
            new Item(NotifyScene.REVIEW_CREATED, List.of(MchNotifyPref.CH_WXSUB, MchNotifyPref.CH_PUSH)),
            new Item(NotifyScene.SERVICE_TASK_NOTICE, List.of(MchNotifyPref.CH_PUSH)),
            new Item(NotifyScene.SERVICE_SCHEDULE_NOTICE, List.of(MchNotifyPref.CH_PUSH)),
            new Item(NotifyScene.SERVICE_TRADE_EXCEPTION, List.of(MchNotifyPref.CH_PUSH)));

    private static final List<String> WX_AND_PUSH = List.of(MchNotifyPref.CH_WXSUB, MchNotifyPref.CH_PUSH);
    private static final List<String> PUSH_ONLY = List.of(MchNotifyPref.CH_PUSH);

    /** 门店能设的顾客消息，顺序即页面顺序。上新提醒、权益到账不属于哪一家店，只有平台能开关，不列。 */
    private static final List<Item> CUSTOMER_SCENES = List.of(
            new Item(NotifyScene.ORDER_PAID, PUSH_ONLY),
            new Item(NotifyScene.ORDER_ARRIVED, WX_AND_PUSH),
            new Item(NotifyScene.SUB_ORDER_SHIPPED, WX_AND_PUSH),
            new Item(NotifyScene.SUB_ORDER_FULFILLMENT_CHANGED, PUSH_ONLY),
            new Item(NotifyScene.WAYBILL_PROGRESSED, WX_AND_PUSH),
            new Item(NotifyScene.WAYBILL_SIGNED, WX_AND_PUSH),
            new Item(NotifyScene.SUB_ORDER_COMPLETED, PUSH_ONLY),
            new Item(NotifyScene.AFTER_SALE_REFUNDED, WX_AND_PUSH),
            new Item(NotifyScene.AFTER_SALE_REJECTED, WX_AND_PUSH),
            new Item(NotifyScene.AFTER_SALE_RETURN_WAIT, WX_AND_PUSH),
            new Item(NotifyScene.GROUP_FORMED, WX_AND_PUSH),
            new Item(NotifyScene.GROUP_FAILED, WX_AND_PUSH),
            new Item(NotifyScene.ENTITLEMENT_USED, PUSH_ONLY),
            new Item(NotifyScene.SERVICE_APPOINTMENT_NOTICE, PUSH_ONLY),
            new Item(NotifyScene.SERVICE_PAYMENT_NOTICE, PUSH_ONLY));

    /** 只有服务业的门店会发生的事。 */
    private static final Set<String> SERVICE_ONLY = Set.of(NotifyScene.SERVICE_APPOINTMENT_NOTICE,
            NotifyScene.SERVICE_PAYMENT_NOTICE, NotifyScene.SERVICE_TASK_NOTICE,
            NotifyScene.SERVICE_SCHEDULE_NOTICE, NotifyScene.SERVICE_TRADE_EXCEPTION);

    private final MchNotifyPrefMapper mapper;
    private final SceneChannelRouting routing;

    public MerchantNotifyPrefs(MchNotifyPrefMapper mapper, SceneChannelRouting routing) {
        this.mapper = mapper;
        this.routing = routing;
    }

    /**
     * 这条通道对这家门店发不发 —— **调用方只该问这一个方法**，
     * 别自己先问 {@code routing} 再问这里，那样串联顺序会在各处分叉。
     *
     * @param channel {@link MchNotifyPref#SWITCHABLE} 里的一条。
     *                传 INAPP 进来恒 true（站内信不可关），不抛 ——
     *                调用方本来就不该问它，问了也不能让事实记录消失
     */
    public boolean on(String storeNo, String scene, String channel) {
        if (MsgSceneChannel.CH_INAPP.equals(channel)) {
            return true;
        }
        if (!routing.enabled(scene, MsgSceneChannel.AUD_B_STAFF, channel)) {
            return false;   // 平台总闸关着，不用再看商家
        }
        return merchantSwitch(storeNo, scene, channel);
    }

    /**
     * 这条顾客消息发不发。站内信不问这里。
     *
     * @param storeNos 这件事是哪几家店的。合并付款跨几家店时只发一条，有一家没关就发；查不出门店时只看平台
     */
    public boolean onCustomer(Collection<String> storeNos, String scene, String channel) {
        if (!routing.enabled(scene, MsgSceneChannel.AUD_C_USER, channel)) {
            return false;
        }
        return storeNos.isEmpty() ? merchantSwitch(null, scene, channel)
                : storeNos.stream().anyMatch(s -> merchantSwitch(s, scene, channel));
    }

    /** 只看门店那一层（给设置页回显用 —— 页面要显示店主自己的选择，不是串联结果） */
    public boolean merchantSwitch(String storeNo, String scene, String channel) {
        if (storeNo == null || storeNo.isBlank()) {
            /*
             * 没有门店号可问 = 开。**这一条不是兜底，是正路**：
             * 售后与评价那两个场景的事件根本不带 store_no（只有 entity_no），
             * 它们走到这里就是这一支 —— 于是只受平台总闸管，与改造前完全一致。
             */
            return !NotifyScene.OPT_IN.contains(scene);
        }
        MchNotifyPref row = DataScopeContext.executeWithoutScope(() ->
                mapper.selectOne(Wrappers.<MchNotifyPref>lambdaQuery()
                        .eq(MchNotifyPref::getStoreNo, storeNo)
                        .eq(MchNotifyPref::getScene, scene)
                        .eq(MchNotifyPref::getChannel, channel)
                        .last("limit 1")));
        return row == null ? !NotifyScene.OPT_IN.contains(scene) : Boolean.TRUE.equals(row.getEnabled());
    }

    /** 代码里会不会在这条通道上发这件消息（店员、顾客的都算）。 */
    public static boolean sends(String scene, String channel) {
        return Stream.concat(STAFF_SCENES.stream(), CUSTOMER_SCENES.stream()).anyMatch(s -> s.scene().equals(scene) && s.channels().contains(channel));
    }

    /**
     * 这家店能设的店员消息：事 → 通道 → 门店自己的开关。只列真的会发的通道（代码里发得出、平台也开着），
     * 一条都没有的事不列。
     *
     * @param service 这家店是不是服务业
     */
    public Map<String, Map<String, Boolean>> settable(String storeNo, boolean service) {
        return settable(STAFF_SCENES, MsgSceneChannel.AUD_B_STAFF, storeNo, service);
    }

    /** 这家店能设的顾客消息，口径同 {@link #settable(String, boolean)}。 */
    public Map<String, Map<String, Boolean>> customerSettable(String storeNo, boolean service) {
        return settable(CUSTOMER_SCENES, MsgSceneChannel.AUD_C_USER, storeNo, service);
    }

    private Map<String, Map<String, Boolean>> settable(List<Item> scenes, String audience, String storeNo,
                                                       boolean service) {
        var open = routing.list().stream()
                .filter(r -> audience.equals(r.getAudience()) && Boolean.TRUE.equals(r.getEnabled()))
                .map(r -> r.getSceneCode() + ":" + r.getChannel()).collect(Collectors.toSet());
        var saved = DataScopeContext.executeWithoutScope(() -> mapper.selectList(
                        Wrappers.<MchNotifyPref>lambdaQuery().eq(MchNotifyPref::getStoreNo, storeNo))).stream()
                .collect(Collectors.toMap(r -> r.getScene() + ":" + r.getChannel(),
                        r -> Boolean.TRUE.equals(r.getEnabled()), (x, y) -> x));
        var out = new LinkedHashMap<String, Map<String, Boolean>>();
        for (var item : scenes) {
            if (!service && SERVICE_ONLY.contains(item.scene())) continue;
            var switches = new LinkedHashMap<String, Boolean>();
            for (String channel : item.channels()) {
                String key = item.scene() + ":" + channel;
                if (open.contains(key))
                    switches.put(channel, saved.getOrDefault(key, !NotifyScene.OPT_IN.contains(item.scene())));
            }
            if (!switches.isEmpty()) out.put(item.scene(), switches);
        }
        return out;
    }

    /**
     * 设置页要显示的四个开关（商家自己那一层，按 {@link MchNotifyPref#SWITCHABLE} 的顺序）。
     *
     * <p><b>一次查完，不是四次</b>：设置页一进来就要四个值，
     * 逐个查是四条 SQL —— 接口预算是 200ms 量级，这种 N 次查询没有理由。
     */
    public Map<String, Boolean> switchesOf(String storeNo, String scene) {
        Map<String, Boolean> out = new LinkedHashMap<>();
        for (String ch : MchNotifyPref.SWITCHABLE) {
            out.put(ch, true);      // 先铺默认值 —— 缺行就是开
        }
        if (storeNo == null || storeNo.isBlank()) {
            return out;
        }
        List<MchNotifyPref> rows = DataScopeContext.executeWithoutScope(() ->
                mapper.selectList(Wrappers.<MchNotifyPref>lambdaQuery()
                        .eq(MchNotifyPref::getStoreNo, storeNo)
                        .eq(MchNotifyPref::getScene, scene)));
        for (MchNotifyPref r : rows) {
            if (out.containsKey(r.getChannel())) {
                out.put(r.getChannel(), Boolean.TRUE.equals(r.getEnabled()));
            }
        }
        return out;
    }

    /**
     * 店主改这家店的一个开关。幂等 upsert。
     *
     * <p><b>INAPP 直接拒</b>：站内信是事实记录，恒发不可关。
     * 守在这里而不是只守在前端 —— 端点被直接调也兜住。
     * 同理，不在 {@link MchNotifyPref#SWITCHABLE} 里的通道码一律拒，
     * 否则库里会长出一堆没人读的行，而「我明明关了」却毫无效果。
     */
    @Transactional(transactionManager = ModuleDataSources.NOTIFICATION_TX_MANAGER)
    public void set(String storeNo, String scene, String channel, boolean enabled, String operator) {
        if (storeNo == null || storeNo.isBlank()
                || scene == null || scene.isBlank()
                    || !MchNotifyPref.SWITCHABLE.contains(channel)) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        DataScopeContext.executeWithoutScope(() -> {
            MchNotifyPref row = mapper.selectOne(Wrappers.<MchNotifyPref>lambdaQuery()
                    .eq(MchNotifyPref::getStoreNo, storeNo)
                    .eq(MchNotifyPref::getScene, scene)
                    .eq(MchNotifyPref::getChannel, channel)
                    .last("limit 1"));
            if (row == null) {
                row = new MchNotifyPref();
                row.setStoreNo(storeNo);
                row.setScene(scene);
                row.setChannel(channel);
                row.setEnabled(enabled);
                row.setUpdatedBy(operator);
                mapper.insert(row);
            } else {
                row.setEnabled(enabled);
                row.setUpdatedBy(operator);
                mapper.updateById(row);
            }
            return null;
        });
    }
}
