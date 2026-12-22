package ai.neargo.shop.paybridge;

import ai.neargo.shop.event.OutboxConsumer;
import ai.neargo.shop.event.SysOutbox;
import ai.neargo.shop.message.MessageService;
import ai.neargo.shop.message.entity.MsgMessage;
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

    public EntitlementNotificationSubscriber(MessageService messages,ObjectMapper json) {
        this.messages=messages; this.json=json;
    }
    @Override public boolean supports(String type) {
        return Set.of("ENTITLEMENT_GRANTED","ENTITLEMENT_USED").contains(type);
    }
    @Override public void consume(SysOutbox row) {
        PayEntitlementEvent event;
        String user,title,body;
        switch(row.getEventType()) {
            case "ENTITLEMENT_GRANTED" -> {
                var e=json.readValue(row.getPayload(),EntitlementGranted.class); event=e; user=e.userNo();
                title="权益已到账"; body="您获得的权益已到账，可在会员权益中查看。";
            }
            case "ENTITLEMENT_USED" -> {
                var e=json.readValue(row.getPayload(),EntitlementUsed.class); event=e; user=e.userNo();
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
    }
    private static String key(String no,String user) {
        try {
            return "EN"+HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest((no+":USER:"+user).getBytes(StandardCharsets.UTF_8)));
        } catch(NoSuchAlgorithmException missing) { throw new IllegalStateException(missing); }
    }
}
