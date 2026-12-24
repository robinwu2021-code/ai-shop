package ai.neargo.shop.member.service.impl;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.time.UtcTime;
import ai.neargo.shop.idem.IdempotencyScope;
import org.springframework.dao.DuplicateKeyException;
import ai.neargo.shop.member.entity.MbrReachTask;
import ai.neargo.shop.member.mapper.MemberMappers.ReachTaskMapper;
import ai.neargo.shop.member.mapper.ReachRecipientMapper;
import ai.neargo.shop.member.service.MemberSegmentService;
import ai.neargo.shop.member.service.ScheduledReachService;
import ai.neargo.shop.spi.member.MemberQueryPort.AudienceItem;
import ai.neargo.shop.spi.notify.UserInboxPort;
import ai.neargo.shop.spi.notify.UserPushPort;
import ai.neargo.shop.spi.pay.MarketPort;
import ai.neargo.shop.spi.user.MerchantQueryPort;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;
import java.util.function.IntPredicate;
import java.util.stream.Collectors;

@Service
public class ScheduledReachServiceImpl implements ScheduledReachService {
    private final ReachTaskMapper tasks;
    private final ReachRecipientMapper recipients;
    private final AudienceResolver resolver;
    private final ReachAttribution attribution;
    private final MemberSegmentService segments;
    private final MerchantQueryPort merchants;
    private final MarketPort markets;
    private final UserInboxPort inbox;
    private final UserPushPort push;
    private final ObjectMapper json;
    private final TransactionTemplate tx;

    public ScheduledReachServiceImpl(ReachTaskMapper tasks, ReachRecipientMapper recipients,
            AudienceResolver resolver, ReachAttribution attribution, MemberSegmentService segments, MerchantQueryPort merchants, MarketPort markets,
            UserInboxPort inbox, UserPushPort push, ObjectMapper json,
            @org.springframework.beans.factory.annotation.Qualifier(ai.neargo.shop.common.config.ModuleDataSources.MEMBER_MARKETING_TX_MANAGER)
            PlatformTransactionManager manager) {
        this.tasks = tasks;
        this.recipients = recipients;
        this.resolver = resolver;
        this.attribution = attribution;
        this.segments = segments;
        this.merchants = merchants;
        this.markets = markets;
        this.inbox = inbox;
        this.push = push;
        this.json = json;
        tx = new TransactionTemplate(manager);
        tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    @Override
    public String schedule(String entityNo, Request r, String operatorNo, String requestKey) {
        String hash = IdempotencyScope.requestHash(json.writeValueAsString(r), operatorNo);
        String replay = previous(entityNo, requestKey, hash);
        if (replay != null) return replay;
        ZoneId zone = markets.find(merchants.marketOf(entityNo)).filter(MarketPort.MarketBrief::enabled)
                .map(m -> ZoneId.of(m.timeZone())).orElseThrow(() -> BizException.of(ErrorCode.BAD_REQUEST));
        var offsets = zone.getRules().getValidOffsets(r.localTime());
        if (offsets.size() != 1) throw BizException.of(ErrorCode.BAD_REQUEST);
        long at = r.localTime().toInstant(offsets.getFirst()).toEpochMilli();
        if (at <= System.currentTimeMillis()) throw BizException.of(ErrorCode.BAD_REQUEST);
        var estimate = resolver.resolve(entityNo, r.audiences(), r.scene());
        MbrReachTask t = newTask();
        t.setTaskNo(BizKey.next(BizKey.REACH));
        t.setEntityNo(entityNo);
        t.setDeliveryStatus("SCHEDULED");
        t.setScheduledAt(UtcTime.of(at));
        t.setScheduleZone(zone.getId());
        // 人群项冻结到预约那一刻的版本：到期重新选人时仍按当时的规则，之后改人群不影响这次任务
        t.setAudienceJson(json.writeValueAsString(r.audiences().stream()
                .map(i -> AudienceItem.SEGMENT.equals(i.type())
                        ? new AudienceItem(i.type(), segments.currentRef(entityNo, i.value())) : i)
                .toList()));
        t.setAudienceDesc(MemberReachServiceImpl.clip(r.audienceDesc() == null || r.audienceDesc().isBlank()
                ? MemberReachServiceImpl.fallbackDesc(r.audiences()) : r.audienceDesc()));
        t.setScene(r.scene());
        t.setTitle(r.title());
        t.setBody(r.body());
        t.setOperatorNo(operatorNo);
        t.setMatchedCount(estimate.matched());
        t.setSentAt(UtcTime.of(0L));
        t.setStatsUntil(UtcTime.of(0L));
        t.setRequestKey(requestKey);
        t.setRequestHash(hash);
        try {
            tasks.insert(t);
        } catch (DuplicateKeyException collision) {
            String winner = previous(entityNo, requestKey, hash);
            if (winner == null) throw collision;
            return winner;
        }
        return t.getTaskNo();
    }

    @Override
    public String sendNow(String entityNo, Message r, String operatorNo, String requestKey, Duration budget) {
        String hash = IdempotencyScope.requestHash(json.writeValueAsString(r), operatorNo);
        String replay = requestKey == null ? null : previous(entityNo, requestKey, hash);
        if (replay != null) return replay;
        String no = BizKey.next(BizKey.REACH);
        MbrReachTask t = newTask();
        t.setTaskNo(no);
        t.setEntityNo(entityNo);
        t.setAudienceJson(json.writeValueAsString(r.audiences()));
        t.setAudienceDesc(MemberReachServiceImpl.clip(r.audienceDesc() == null || r.audienceDesc().isBlank()
                ? MemberReachServiceImpl.fallbackDesc(r.audiences()) : r.audienceDesc()));
        t.setScene(r.scene());
        t.setTitle(r.title() == null ? "" : r.title());
        t.setBody(r.body());
        t.setOperatorNo(operatorNo);
        t.setRequestKey(requestKey);
        t.setRequestHash(requestKey == null ? null : hash);
        try {
            // 任务与名单同一个事务：受众有错时整体不留痕
            tx.executeWithoutResult(status -> {
                enlist(t, resolver.candidates(entityNo, r.audiences()));
                tasks.insert(t);
            });
        } catch (DuplicateKeyException collision) {
            String winner = requestKey == null ? null : previous(entityNo, requestKey, hash);
            if (winner == null) throw collision;
            return winner;
        }
        long deadline = System.nanoTime() + budget.toNanos();
        deliver(no, sent -> System.nanoTime() < deadline);
        return no;
    }

    /** 三个计数在正式库必填且没有默认值，建任务时从 0 起 */
    private static MbrReachTask newTask() {
        MbrReachTask t = new MbrReachTask();
        t.setSentCount(0);
        t.setPushedCount(0);
        t.setSkippedCount(0);
        return t;
    }

    private String previous(String entityNo, String key, String hash) {
        MbrReachTask row = tasks.selectOne(Wrappers.<MbrReachTask>lambdaQuery()
                .eq(MbrReachTask::getEntityNo, entityNo).eq(MbrReachTask::getRequestKey, key));
        if (row == null) return null;
        if (!hash.equals(row.getRequestHash())) throw BizException.of(ErrorCode.CONFLICT);
        return row.getTaskNo();
    }

    @Override
    public void cancel(String entityNo, String taskNo) {
        int changed = tasks.update(null, Wrappers.<MbrReachTask>lambdaUpdate()
                .eq(MbrReachTask::getEntityNo, entityNo).eq(MbrReachTask::getTaskNo, taskNo)
                .eq(MbrReachTask::getDeliveryStatus, "SCHEDULED")
                .gt(MbrReachTask::getScheduledAt, UtcTime.of(System.currentTimeMillis()))
                .set(MbrReachTask::getDeliveryStatus, "CANCELLED"));
        if (changed == 0) throw BizException.of(ErrorCode.BAD_REQUEST);
    }

    @Override
    public int dispatchDue(int maxRecipientsPerTask) {
        long now = System.currentTimeMillis();
        var due = tasks.selectList(Wrappers.<MbrReachTask>lambdaQuery().select(MbrReachTask::getTaskNo)
                .in(MbrReachTask::getDeliveryStatus, "SCHEDULED", "SENDING")
                // 没有预约时刻的是立即发送里没发完的
                .and(w -> w.le(MbrReachTask::getScheduledAt, UtcTime.of(now)).or().isNull(MbrReachTask::getScheduledAt))
                .orderByAsc(MbrReachTask::getScheduledAt));
        int processed = 0;
        for (var task : due) {
            String no = task.getTaskNo();
            tx.executeWithoutResult(status -> start(no));
            processed += deliver(no, sent -> sent < maxRecipientsPerTask);
        }
        return processed;
    }

    /** 逐人投递，一人一个事务，断在哪里都能接着发。{@code more} 按已处理人数决定还发不发 */
    private int deliver(String no, IntPredicate more) {
        int processed = 0;
        while (more.test(processed)) {
            Delivery delivery = tx.execute(status -> deliverNext(no));
            if (delivery == null) break;
            processed++;
            // 站内信已提交。外部推送尽力且最多尝试一次，恢复不会重推已完成会员。
            if (delivery.userNo() != null && push.pushToUser(delivery.userNo(), delivery.title(),
                    delivery.body(), delivery.link())) {
                tasks.update(null, Wrappers.<MbrReachTask>lambdaUpdate().eq(MbrReachTask::getTaskNo, no)
                        .setSql("pushed_count = pushed_count + 1"));
            }
        }
        return processed;
    }

    private MbrReachTask lock(String no) {
        return tasks.selectOne(Wrappers.<MbrReachTask>lambdaQuery().eq(MbrReachTask::getTaskNo, no).last("FOR UPDATE"));
    }

    private void start(String no) {
        MbrReachTask t = lock(no);
        if (!"SCHEDULED".equals(t.getDeliveryStatus())) return;
        var items = Arrays.asList(json.readValue(t.getAudienceJson(), AudienceItem[].class));
        enlist(t, resolver.scheduledCandidates(t.getEntityNo(), items));
        tasks.updateById(t);
    }

    /** 逐人落名单，任务转为发送中 */
    private void enlist(MbrReachTask t, Set<String> matched) {
        var members = List.copyOf(matched);
        for (int i = 0; i < members.size(); i += 500) {
            recipients.insertCandidates(t.getEntityNo(), t.getTaskNo(), t.getScene(),
                    members.subList(i, Math.min(i + 500, members.size())));
        }
        long now = System.currentTimeMillis();
        t.setSentAt(UtcTime.of(now));
        t.setStatsUntil(UtcTime.of(now + attribution.windowMillis()));
        t.setMatchedCount(members.size());
        t.setDeliveryStatus(members.isEmpty() ? "SENT" : "SENDING");
    }

    private record Delivery(String userNo, String title, String body, String link) {}

    private Delivery deliverNext(String no) {
        MbrReachTask t = lock(no);
        if (!"SENDING".equals(t.getDeliveryStatus())) return null;
        String member = recipients.next(no);
        var candidate = resolver.recipient(t.getEntityNo(), member, t.getScene());
        String skip = candidate.skip();
        String reachNo = null;
        String link = null;
        boolean hasDevice = false;
        if (skip == null) {
            reachNo = BizKey.next(BizKey.REACH);
            link = MemberReachServiceImpl.STORE_LINK.formatted(t.getEntityNo(), reachNo);
            if (inbox.deliverMarketing(candidate.userNo(), t.getTitle(), t.getBody(), link, reachNo)) {
                hasDevice = push.withDevice(List.of(candidate.userNo())).contains(candidate.userNo());
                recipients.sent(no, member, reachNo, hasDevice ? "PUSH" : "INBOX",
                        UtcTime.of(System.currentTimeMillis()));
            } else {
                skip = "INBOX_REJECTED";
            }
        }
        if (skip == null) {
            t.setSentCount(t.getSentCount() + 1);
        } else {
            t.setSkippedCount(t.getSkippedCount() + 1);
            var counts = new LinkedHashMap<String, Integer>();
            MemberReachServiceImpl.parseSkips(t.getSkipDetail()).forEach(s -> counts.put(s.reason(), s.count()));
            counts.merge(skip, 1, Integer::sum);
            t.setSkipDetail(counts.entrySet().stream().map(e -> e.getKey() + ":" + e.getValue()).collect(Collectors.joining(",")));
        }
        if (skip != null) recipients.skip(no, member, skip);
        if (t.getSentCount() + t.getSkippedCount() == t.getMatchedCount()) t.setDeliveryStatus("SENT");
        tasks.updateById(t);
        return new Delivery(hasDevice ? candidate.userNo() : null, t.getTitle(), t.getBody(), link);
    }
}
