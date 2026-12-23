package ai.neargo.shop.realtime.core;

import ai.neargo.shop.realtime.DeliveryClass;
import ai.neargo.shop.realtime.RealtimeMailbox;
import ai.neargo.shop.realtime.RealtimeNotice;
import ai.neargo.shop.realtime.RealtimeNoticeRules;
import ai.neargo.shop.realtime.RealtimeNotifier;
import ai.neargo.shop.realtime.RealtimeRegistry;
import ai.neargo.shop.realtime.RealtimeSubscriber;
import ai.neargo.shop.realtime.RealtimeTargets;
import ai.neargo.shop.realtime.RejectReason;
import ai.neargo.shop.realtime.core.inbox.RealtimeInbox;
import ai.neargo.shop.realtime.core.inbox.RtInbox;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * 收件箱对业务域与拉取端点开的口（TDD-餐饮外带叫号与播报改用收件箱 §2.1）。能不能收与推送用同一个判断
 * （{@link RealtimeRouter}），抢同一行租约；这里不碰连接。
 */
@Component
public class RealtimeInboxAccess implements RealtimeMailbox {

    /** 一次拉取最多给几条 */
    static final int PULL_LIMIT = 10;
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final RealtimeRegistry registry = RealtimeRegistry.standard();
    private final RealtimeNoticeRules rules = new RealtimeNoticeRules(registry);
    private final RealtimeInbox inbox;
    private final RealtimeNotifier notifier;
    private final RealtimeProperties properties;

    public RealtimeInboxAccess(RealtimeInbox inbox, RealtimeNotifier notifier, RealtimeProperties properties) {
        this.inbox = inbox;
        this.notifier = notifier;
        this.properties = properties;
    }

    @Override
    public boolean enabled() {
        return properties.isEnabled();
    }

    @Override
    public int post(RealtimeNotice notice) {
        RealtimeNotice n = rules.normalize(notice);
        var rejected = rules.check(n, instant(inbox.now()));
        if (rejected.isPresent()) {
            if (rejected.get() == RejectReason.EXPIRED) return 0;
            throw new IllegalArgumentException("realtime notice " + n.noticeId() + " rejected: " + rejected.get());
        }
        if (!message(n.bizCode())) throw new IllegalArgumentException(n.bizCode() + " is not a MESSAGE");
        int created = inbox.store(n);
        // 各实例收到广播后会再落一次（让出）并推；广播丢了由兜底推
        if (created > 0) notifier.send(n);
        return created;
    }

    @Override
    public List<Message> claim(RealtimeSubscriber reader, Set<String> bizCodes, String noticeId, int limit) {
        return take(reader, bizCodes, noticeId, limit).stream().map(RealtimeInboxAccess::message).toList();
    }

    /** 拉取端点用：内容与推送的 {@code message} 帧相同 */
    public List<Map<String, Object>> pull(RealtimeSubscriber reader, Set<String> bizCodes) {
        return take(reader, bizCodes, null, PULL_LIMIT).stream().map(r -> RealtimeRouter.message(r).data()).toList();
    }

    private List<RtInbox> take(RealtimeSubscriber reader, Set<String> bizCodes, String noticeId, int limit) {
        Set<String> codes = bizCodes.stream().filter(this::message).collect(Collectors.toCollection(HashSet::new));
        if (codes.isEmpty()) return List.of();
        String to = RealtimeRouter.receiver(reader);
        var rows = inbox.open(reader.entityNo(), reader.storeNo(), codes, noticeId);
        boolean templates = false;
        for (var row : rows) {
            if (!RealtimeTargets.STORE.equals(row.getTargetKind()) || !RealtimeRouter.matches(row, reader, codes))
                continue;
            inbox.expand(row, to);
            templates = true;
        }
        if (templates) rows = inbox.open(reader.entityNo(), reader.storeNo(), codes, noticeId);
        var out = new ArrayList<RtInbox>();
        for (var row : rows) {
            if (out.size() >= limit) break;
            if (RealtimeTargets.STORE.equals(row.getTargetKind()) || !RealtimeRouter.matches(row, reader, codes)
                    || !inbox.claim(row, to, properties.getMessageLeaseSeconds())) continue;
            // 领取把次数与租约都改了，凭证要按新的算
            out.add(inbox.find(row.getEntityNo(), row.getStoreNo(), row.getInboxNo()));
        }
        return out;
    }

    @Override
    public boolean ack(String entityNo, String storeNo, String inboxNo, String leaseToken, String result) {
        var row = inbox.find(entityNo, storeNo, inboxNo);
        if (row == null || leaseToken == null || !leaseToken.equals(token(row))) return false;
        if (RealtimeInbox.ACKED.equals(row.getStatus())) return result.equals(row.getResult());
        return inbox.ackLease(row, result) == 1;
    }

    @Override
    public Optional<Message> find(String entityNo, String storeNo, String inboxNo) {
        return Optional.ofNullable(inbox.find(entityNo, storeNo, inboxNo)).map(RealtimeInboxAccess::message);
    }

    @Override
    public List<Message> ofNotice(String entityNo, String storeNo, String noticeId) {
        return inbox.ofNotice(entityNo, storeNo, noticeId).stream().map(RealtimeInboxAccess::message).toList();
    }

    @Override
    public boolean exists(String entityNo, String storeNo, String noticePrefix) {
        return inbox.exists(entityNo, storeNo, noticePrefix);
    }

    @Override
    public int withdraw(String entityNo, String storeNo, String noticePrefix) {
        return inbox.withdraw(entityNo, storeNo, noticePrefix);
    }

    private boolean message(String bizCode) {
        return registry.biz(bizCode).map(b -> b.deliveryClass() == DeliveryClass.MESSAGE).orElse(false);
    }

    private static Message message(RtInbox r) {
        return new Message(r.getInboxNo(), r.getNoticeId(), r.getBizCode(),
                JSON.readValue(r.getPayload(), new TypeReference<Map<String, Object>>() { }), r.getStatus(),
                r.getResult(), r.getAttempts(), token(r), instant(r.getLeaseUntil()), instant(r.getExpiresAt()));
    }

    /** 第几次领就是哪张凭证：租约过了被别人重领，旧凭证自然对不上 */
    private static String token(RtInbox r) {
        return r.getAttempts() == 0 ? null : r.getInboxNo() + ":" + r.getAttempts();
    }

    private static Instant instant(LocalDateTime at) {
        return at == null ? null : at.atZone(ZoneId.systemDefault()).toInstant();
    }
}
