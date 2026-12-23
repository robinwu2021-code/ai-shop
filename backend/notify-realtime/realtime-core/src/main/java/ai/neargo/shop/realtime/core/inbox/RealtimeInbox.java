package ai.neargo.shop.realtime.core.inbox;

import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.realtime.RealtimeNotice;
import ai.neargo.shop.realtime.RealtimeTargets;
import ai.neargo.shop.realtime.core.mapper.RtInboxMapper;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Set;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Component;

import tools.jackson.databind.json.JsonMapper;

/**
 * 收件箱（TDD-实时通知模块SSE §2.5）：MESSAGE 落表、抢租约、确认、过期。
 *
 * <p>每个实例都收到同一条广播，都会来落表；{@code notice_id + target_key} 唯一，重复的插入直接让出 ——
 * 于是「落一次」不需要额外的竞争消费订阅。
 *
 * <p>目标到行：{@code DEVICE} / {@code USER} / {@code STATION} 每个值一行（工位的由订了它的任一台厨显收）；{@code STORE_ANY} 一行（谁抢到谁推）；
 * {@code STORE}（每一台）先落一行模板，某台设备 / 某个人连着时再展开成它自己的一行 {@code RECEIVER}，
 * 于是有效期内重连上来的设备也补得到。
 */
@Component
public class RealtimeInbox {

    public static final String KIND_RECEIVER = "RECEIVER";
    public static final String PENDING = "PENDING";
    public static final String DELIVERED = "DELIVERED";
    public static final String ACKED = "ACKED";
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final RtInboxMapper mapper;
    private final Clock clock;

    @Autowired
    public RealtimeInbox(RtInboxMapper mapper) {
        this(mapper, Clock.systemDefaultZone());
    }

    /** 测试拨时钟用；时区须是系统时区 */
    public RealtimeInbox(RtInboxMapper mapper, Clock clock) {
        this.mapper = mapper;
        this.clock = clock;
    }

    public LocalDateTime now() {
        return LocalDateTime.now(clock);
    }

    /** 落表；返回新落的行数（重复的不算） */
    public int store(RealtimeNotice n) {
        var t = n.target();
        List<String[]> rows = new ArrayList<>();
        switch (t.kind()) {
            case RealtimeTargets.DEVICE, RealtimeTargets.USER, RealtimeTargets.STATION ->
                    t.values().forEach(v -> rows.add(new String[] {t.kind() + ":" + v, t.kind(), v}));
            case RealtimeTargets.STORE_ANY -> rows.add(new String[] {"ANY", RealtimeTargets.STORE_ANY, null});
            case RealtimeTargets.STORE -> rows.add(new String[] {"STORE", RealtimeTargets.STORE, null});
            default -> throw new IllegalArgumentException("MESSAGE target " + t.kind());
        }
        LocalDateTime occurred = LocalDateTime.ofInstant(n.occurredAt(), ZoneId.systemDefault());
        LocalDateTime expires = occurred.plusSeconds(n.ttlSeconds());
        String payload = JSON.writeValueAsString(n.payload());
        int created = 0;
        for (String[] r : rows) {
            RtInbox row = new RtInbox();
            row.setInboxNo(BizKey.next(BizKey.EVENT));
            row.setNoticeId(n.noticeId());
            row.setTargetKey(r[0]);
            row.setTargetKind(r[1]);
            row.setTargetRef(r[2]);
            row.setBizCode(n.bizCode());
            row.setEntityNo(n.entityNo());
            row.setStoreNo(n.storeNo());
            row.setClientCodes(String.join(",", t.clientCodes()));
            row.setPayload(payload);
            row.setLevel(n.level() == null ? RealtimeNotice.LEVEL_NORMAL : n.level());
            row.setOccurredAt(occurred);
            row.setExpiresAt(expires);
            row.setStatus(PENDING);
            row.setAttempts(0);
            if (insert(row)) created++;
        }
        return created;
    }

    /** 模板展开成某个收件人的一行；已有就什么也不做 */
    public void expand(RtInbox template, String receiver) {
        if (mapper.exists(new LambdaQueryWrapper<RtInbox>()
                .eq(RtInbox::getNoticeId, template.getNoticeId())
                .eq(RtInbox::getTargetKey, "RECV:" + receiver))) return;
        RtInbox row = new RtInbox();
        row.setInboxNo(BizKey.next(BizKey.EVENT));
        row.setNoticeId(template.getNoticeId());
        row.setTargetKey("RECV:" + receiver);
        row.setTargetKind(KIND_RECEIVER);
        row.setTargetRef(receiver);
        row.setBizCode(template.getBizCode());
        row.setEntityNo(template.getEntityNo());
        row.setStoreNo(template.getStoreNo());
        row.setClientCodes(template.getClientCodes());
        row.setPayload(template.getPayload());
        row.setLevel(template.getLevel());
        row.setOccurredAt(template.getOccurredAt());
        row.setExpiresAt(template.getExpiresAt());
        row.setStatus(PENDING);
        row.setAttempts(0);
        insert(row);
    }

    /** 本店还在有效期、可推的行（含模板）：待推的，或租约已过的 */
    public List<RtInbox> open(String entity, String store) {
        return open(entity, store, Set.of(), null);
    }

    /** 同上，可只看某几个业务、某一条通知；空表示不限 */
    public List<RtInbox> open(String entity, String store, Collection<String> bizCodes, String noticeId) {
        LocalDateTime now = now();
        return mapper.selectList(new LambdaQueryWrapper<RtInbox>()
                .eq(RtInbox::getEntityNo, entity)
                .eq(RtInbox::getStoreNo, store)
                .in(!bizCodes.isEmpty(), RtInbox::getBizCode, bizCodes)
                .eq(noticeId != null, RtInbox::getNoticeId, noticeId)
                .in(RtInbox::getStatus, PENDING, DELIVERED)
                .gt(RtInbox::getExpiresAt, now)
                .and(w -> w.eq(RtInbox::getStatus, PENDING).or().lt(RtInbox::getLeaseUntil, now))
                .orderByAsc(RtInbox::getId)
                .last("LIMIT 200"));
    }

    /** 抢租约；抢到返回 true */
    public boolean claim(RtInbox row, String to, int leaseSeconds) {
        LocalDateTime now = now();
        return mapper.claim(row.getId(), to, now.plusSeconds(leaseSeconds), now) == 1;
    }

    public int ack(String entity, String store, List<String> inboxNos, String result) {
        return inboxNos.isEmpty() ? 0 : mapper.ack(entity, store, inboxNos, result, now());
    }

    /** 只认还没过的那一次租约；1 = 确认成功 */
    public int ackLease(RtInbox row, String result) {
        return mapper.ackLease(row.getId(), row.getAttempts(), result, now());
    }

    public RtInbox find(String entity, String store, String inboxNo) {
        return mapper.selectOne(scope(entity, store).eq(RtInbox::getInboxNo, inboxNo));
    }

    public List<RtInbox> ofNotice(String entity, String store, String noticeId) {
        return mapper.selectList(scope(entity, store).eq(RtInbox::getNoticeId, noticeId)
                .orderByAsc(RtInbox::getId));
    }

    public boolean exists(String entity, String store, String noticePrefix) {
        return mapper.exists(scope(entity, store).likeRight(RtInbox::getNoticeId, literal(noticePrefix)));
    }

    /** 撤回：没确认的（含模板，之后不再展开）一律作废 */
    public int withdraw(String entity, String store, String noticePrefix) {
        return mapper.update(null, new LambdaUpdateWrapper<RtInbox>()
                .set(RtInbox::getStatus, "EXPIRED")
                .set(RtInbox::getResult, "WITHDRAWN")
                .set(RtInbox::getUpdatedAt, now())
                .setSql("version=version+1")
                .eq(RtInbox::getEntityNo, entity)
                .eq(RtInbox::getStoreNo, store)
                .likeRight(RtInbox::getNoticeId, literal(noticePrefix))
                .in(RtInbox::getStatus, PENDING, DELIVERED));
    }

    private static LambdaQueryWrapper<RtInbox> scope(String entity, String store) {
        return new LambdaQueryWrapper<RtInbox>().eq(RtInbox::getEntityNo, entity).eq(RtInbox::getStoreNo, store);
    }

    /** 通知号允许下划线，它在 LIKE 里是通配符 */
    private static String literal(String prefix) {
        return prefix.replace("_", "\\_");
    }

    public int expire() {
        return mapper.expire(now());
    }

    private boolean insert(RtInbox row) {
        try {
            return mapper.insert(row) == 1;
        } catch (DuplicateKeyException duplicate) {
            return false;
        }
    }
}
