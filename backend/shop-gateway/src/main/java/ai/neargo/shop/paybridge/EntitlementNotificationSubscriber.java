package ai.neargo.shop.paybridge;

import ai.neargo.shop.event.OutboxConsumer;
import ai.neargo.shop.event.SysOutbox;
import ai.neargo.shop.message.MessageService;
import ai.neargo.shop.message.entity.MchNotifyPref;
import ai.neargo.shop.message.entity.MsgMessage;
import ai.neargo.shop.message.notify.MerchantNotifyPrefs;
import ai.neargo.shop.message.notify.PushSender;
import ai.neargo.shop.spi.entitlement.EntitlementEvents.EntitlementGranted;
import ai.neargo.shop.spi.entitlement.EntitlementEvents.EntitlementUsed;
import ai.neargo.shop.spi.entitlement.PayEntitlementEvent;
import ai.neargo.shop.spi.entitlement.PayEntitlementEventCodec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Set;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/** Receives committed facts only. Message retries never invoke any financial or entitlement command. */
@Component
public class EntitlementNotificationSubscriber implements OutboxConsumer {
    @Override public String handlerId() { return "entitlement-notification"; }
    // Original owner/action ledgers provide replay safety across PAY calls and independent core writes.
    @Override public boolean externalWorkflow() { return true; }

    private final MessageService messages;
    private final ObjectMapper json;
    private final MerchantNotifyPrefs prefs;
    private final PushSender push;

    public EntitlementNotificationSubscriber(MessageService messages,ObjectMapper json,
            MerchantNotifyPrefs prefs,PushSender push) {
        this.messages=messages; this.json=json; this.prefs=prefs; this.push=push;
    }
    @Override public boolean supports(String type) {
        return Set.of("ENTITLEMENT_GRANTED","ENTITLEMENT_USED").contains(type);
    }
    @Override public void consume(SysOutbox row) {
        PayEntitlementEvent event;
        String user,title,body;
        Set<String> stores=Set.of(); // A grant belongs to the merchant, not to one store.
        switch(row.getEventType()) {
            case "ENTITLEMENT_GRANTED" -> {
                var e=json.readValue(row.getPayload(),EntitlementGranted.class); event=e; user=e.userNo();
                title="权益已到账"; body="您获得的权益已到账，可在会员权益中查看。";
            }
            case "ENTITLEMENT_USED" -> {
                var e=json.readValue(row.getPayload(),EntitlementUsed.class); event=e; user=e.userNo();
                if(e.storeNo()!=null)stores=Set.of(e.storeNo());
                title="核销成功"; body="本次消费已核销，可在消费记录中查看。";
            }
            default -> throw new IllegalArgumentException("Unsupported entitlement notification");
        }
        PayEntitlementEventCodec.validate(event);
        if(!event.eventNo().equals(row.getEventNo()) || !event.aggregateId().equals(row.getAggregateId())
                || !event.aggregateType().equals(row.getAggregateType())) {
            throw new IllegalArgumentException("Notification event identity mismatch");
        }
        if(user==null)return; // Offline customers have no registered C-side inbox.
        // Enter the proxied transactional writer; push() self-invokes pushTo() without a transaction.
        messages.pushTo(MsgMessage.RECEIVER_USER,user,MessageService.TRADE,title,body,null,key(event.eventNo(),user));
        if(prefs.onCustomer(stores,row.getEventType(),MchNotifyPref.CH_PUSH))
            push.notify(MsgMessage.RECEIVER_USER,user,title,body,null);
    }
    private static String key(String no,String user) {
        try {
            return "EN"+HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest((no+":USER:"+user).getBytes(StandardCharsets.UTF_8)));
        } catch(NoSuchAlgorithmException missing) { throw new IllegalStateException(missing); }
    }
}
