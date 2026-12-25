package ai.neargo.shop.paybridge;

import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.event.OutboxConsumer;
import ai.neargo.shop.event.SysOutbox;
import ai.neargo.shop.message.NotifyScene;
import ai.neargo.shop.message.entity.MchNotifyPref;
import ai.neargo.shop.message.entity.MsgMessage;
import ai.neargo.shop.message.notify.MerchantNotifyPrefs;
import ai.neargo.shop.message.notify.PushSender;
import java.util.Set;
import java.util.stream.Collectors;
import tools.jackson.databind.ObjectMapper;

/**
 * 收款成功推送到店员手机：门店在「通知设置」打开了才发（TDD-打印出票与消息门店配置 §3.3）。
 * 站内信由 {@link PaymentCollectionProjection} 写，与这里无关；推送不能放在那个事务里，所以单独一个消费者。
 */
public final class PaymentCollectionPush implements OutboxConsumer {
    private final PaymentCollectionProjection collections;
    private final MerchantNotifyPrefs prefs;
    private final PushSender push;
    private final ObjectMapper json;

    public PaymentCollectionPush(PaymentCollectionProjection collections, MerchantNotifyPrefs prefs, PushSender push,
            ObjectMapper json) {
        this.collections = collections;
        this.prefs = prefs;
        this.push = push;
        this.json = json;
    }

    @Override
    public String handlerId() {
        return "merchant-collection-push";
    }

    /** 只推送：提交后收，不进发件箱（ADR-067）。 */
    @Override
    public boolean afterCommitOnly() {
        return true;
    }

    @Override
    public Set<String> eventTypes() {
        return Set.of(PaymentCollectionWork.TYPE);
    }

    @Override
    public boolean supports(String type) {
        return PaymentCollectionWork.TYPE.equals(type);
    }

    @Override
    public void consume(SysOutbox event) {
        var notice = collections.notice(json.readTree(event.getPayload()).path("receiptNo").asString());
        if (!prefs.on(notice.store(), NotifyScene.COLLECTION_RECEIVED, MchNotifyPref.CH_PUSH)) return;
        for (String userNo : collections.recipients(notice).stream().map(LoginUser::userNo).collect(Collectors.toSet()))
            push.notify(MsgMessage.RECEIVER_STAFF, userNo, PaymentCollectionProjection.Notice.TITLE, notice.body(),
                    notice.link());
    }
}
