package ai.neargo.shop.member.service.impl;

import ai.neargo.shop.common.time.UtcTime;
import ai.neargo.shop.member.entity.MbrMember;
import ai.neargo.shop.member.mapper.MemberRows;
import ai.neargo.shop.member.entity.MbrReachLog;
import ai.neargo.shop.member.entity.MbrReachTask;
import ai.neargo.shop.member.mapper.MemberMappers.MemberMapper;
import ai.neargo.shop.member.mapper.MemberMappers.ReachLogMapper;
import ai.neargo.shop.member.mapper.MemberMappers.ReachTaskMapper;
import ai.neargo.shop.member.service.MemberReachService;
import ai.neargo.shop.member.service.ScheduledReachService;
import ai.neargo.shop.member.service.ScheduledReachService.Message;
import ai.neargo.shop.spi.member.MemberQueryPort.Audience;
import ai.neargo.shop.spi.member.MemberQueryPort.AudienceItem;
import ai.neargo.shop.spi.member.MemberQueryPort.AudienceResolution;
import ai.neargo.shop.spi.notify.UserPushPort;
import ai.neargo.shop.spi.user.PersonPort;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 给会员发消息。
 *
 * <p><b>频次口径全部读 {@code sys_setting}，代码里只有 key</b> ——
 * 运营发现某个场景太烦人要收紧，不该等一次发版。
 */
@Service
public class MemberReachServiceImpl implements MemberReachService {

    private static final org.slf4j.Logger log =
            org.slf4j.LoggerFactory.getLogger(MemberReachServiceImpl.class);

    /**
     * 推送点开后去哪：<b>这家店的首页，带着这一条的号</b>。
     * 此前写死 {@code /pages/index/index} —— 点开落在平台首页，既不知道是哪家店发的，
     * 也回写不了「来了」，效果页因此只能是一片零。
     */
    static final String STORE_LINK = "/pages/store/index?merchantNo=%s&reach=%s";
    private static final int DESC_MAX = 128;
    /** 一次请求最多占这么久；人多时剩下的由分钟任务接着发 */
    private static final Duration SEND_BUDGET = Duration.ofSeconds(10);

    private final ReachLogMapper reachMapper;
    private final ReachTaskMapper taskMapper;
    private final MemberMapper memberMapper;
    private final AudienceResolver resolver;
    private final UserPushPort pushPort;
    private final PersonPort personPort;
    private final ReachAttribution attribution;
    private final ScheduledReachService delivery;

    public MemberReachServiceImpl(ReachLogMapper reachMapper, ReachTaskMapper taskMapper,
                                  MemberMapper memberMapper, AudienceResolver resolver,
                                  UserPushPort pushPort, PersonPort personPort,
                                  ReachAttribution attribution, ScheduledReachService delivery) {
        this.reachMapper = reachMapper;
        this.taskMapper = taskMapper;
        this.memberMapper = memberMapper;
        this.resolver = resolver;
        this.pushPort = pushPort;
        this.personPort = personPort;
        this.attribution = attribution;
        this.delivery = delivery;
    }

    @Override
    public ReachPlan plan(String entityNo, List<AudienceItem> audiences, String scene) {
        AudienceResolution r = sift(entityNo, audiences, scene);
        return new ReachPlan(r.matched(), r.reachable().size(), withDevice(r).size(), skips(r));
    }

    @Override
    public ReachResult send(String entityNo, List<AudienceItem> audiences, String audienceDesc, String scene,
                            String title, String body, String operatorNo, String requestKey) {
        String taskNo = delivery.sendNow(entityNo, new Message(audiences, audienceDesc, scene, title, body),
                operatorNo, requestKey, SEND_BUDGET);
        MbrReachTask t = taskMapper.selectOne(Wrappers.<MbrReachTask>lambdaQuery()
                .eq(MbrReachTask::getEntityNo, entityNo).eq(MbrReachTask::getTaskNo, taskNo));
        log.info("[触达] {} 场景 {} 计划 {} 发出 {} 推送 {} 跳过 {}", entityNo, scene, t.getMatchedCount(),
                t.getSentCount(), t.getPushedCount(), t.getSkippedCount());
        return new ReachResult(taskNo, t.getSentCount(), t.getPushedCount(), t.getSkippedCount(),
                parseSkips(t.getSkipDetail()), t.getMatchedCount() - t.getSentCount() - t.getSkippedCount());
    }

    /** 这批能收到的人里，谁有推送设备（一次查完） */
    private java.util.Set<String> withDevice(AudienceResolution r) {
        return r.reachable().isEmpty() ? java.util.Set.of()
                : pushPort.withDevice(r.reachable().stream().map(Audience::userNo).distinct().toList());
    }

    /** 旧版 App 不传描述：拼出受众项本身，至少不是一片空白 */
    static String fallbackDesc(List<AudienceItem> items) {
        return items.stream().map(i -> AudienceItem.ALL.equals(i.type()) ? i.type() : i.type() + ":" + i.value())
                .collect(Collectors.joining(" · "));
    }

    static String clip(String s) {
        return s.length() <= DESC_MAX ? s : s.substring(0, DESC_MAX);
    }

    @Override
    public boolean opened(String reachNo, String userNo) {
        return attribution.onOpened(reachNo, userNo, System.currentTimeMillis());
    }

    @Override
    public List<ReachTaskVO> tasks(String entityNo, long page, long size) {
        List<MbrReachTask> rows = taskMapper.selectPage(new Page<>(Math.max(page, 1), size <= 0 ? 20 : Math.min(size, 100)),
                        Wrappers.<MbrReachTask>lambdaQuery()
                                .eq(MbrReachTask::getEntityNo, entityNo)
                                .last("ORDER BY COALESCE(scheduled_at, sent_at) DESC, id DESC"))
                .getRecords();
        Map<String, Stat> stats = stats(rows.stream().map(MbrReachTask::getTaskNo).toList());
        return rows.stream().map(t -> {
            Stat s = stats.getOrDefault(t.getTaskNo(), Stat.NONE);
            return vo(t, s, List.of(), Math.max(nz(t.getSentCount()) - s.opened(), 0));
        }).toList();
    }

    /** 效果现算：进店、下单、成交额都来自发送记录，批次头不存汇总 */
    private record Stat(int opened, int ordered, long amount) {
        static final Stat NONE = new Stat(0, 0, 0);
    }

    private Map<String, Stat> stats(List<String> taskNos) {
        if (taskNos.isEmpty()) {
            return Map.of();
        }
        return reachMapper.taskStats(taskNos).stream().collect(Collectors.toMap(
                m -> (String) m.get("taskNo"),
                m -> new Stat(((Number) m.get("opened")).intValue(), ((Number) m.get("ordered")).intValue(),
                        ((Number) m.get("amount")).longValue())));
    }

    @Override
    public Optional<ReachTaskVO> task(String entityNo, String taskNo) {
        MbrReachTask t = taskMapper.selectOne(Wrappers.<MbrReachTask>lambdaQuery()
                .eq(MbrReachTask::getEntityNo, entityNo)
                .eq(MbrReachTask::getTaskNo, taskNo));
        if (t == null) {
            return Optional.empty();
        }
        List<MbrReachLog> rows = reachMapper.selectList(Wrappers.<MbrReachLog>lambdaQuery()
                .eq(MbrReachLog::getEntityNo, entityNo)
                .eq(MbrReachLog::getTaskNo, taskNo)
                .isNotNull(MbrReachLog::getOrderedAt)
                .orderByDesc(MbrReachLog::getOrderedAmount)
                .last("limit " + ORDERED_MEMBERS_LIMIT));
        Map<String, MbrMember> members = rows.isEmpty() ? Map.of()
                : memberMapper.selectList(MemberRows.ofEntity(entityNo)
                        .in(MbrMember::getMemberNo, rows.stream().map(MbrReachLog::getMemberNo).toList()))
                .stream().collect(Collectors.toMap(MbrMember::getMemberNo, Function.identity(), (a, b) -> a));
        List<OrderedMember> ordered = rows.stream().map(r -> {
            MbrMember m = members.get(r.getMemberNo());
            java.util.Optional<PersonPort.PersonView> person = m == null || m.getPersonNo() == null
                    ? java.util.Optional.empty() : personPort.find(m.getPersonNo());
            return new OrderedMember(r.getMemberNo(), m == null ? null : m.getRemark(),
                    person.map(PersonPort.PersonView::phoneTail).orElse(null),
                    person.map(PersonPort.PersonView::phoneMasked).orElse(null),
                    r.getOrderedAmount() == null ? 0 : r.getOrderedAmount(),
                    UtcTime.millis(r.getOrderedAt()));
        }).toList();
        /*
         * 「没来的」按明细数，不按 发出 − 来了：推送失败的那几个人也有明细行（先记后推），
         * 「没来的存人群」存进去的是按明细筛的 —— 两个数要是同一把尺，按钮上的人数才对得上。
         */
        long notOpened = reachMapper.selectCount(Wrappers.<MbrReachLog>lambdaQuery()
                .eq(MbrReachLog::getEntityNo, entityNo)
                .eq(MbrReachLog::getTaskNo, taskNo)
                .eq(MbrReachLog::getOutcome, "SENT")
                .isNull(MbrReachLog::getOpenedAt));
        return Optional.of(vo(t, stats(List.of(taskNo)).getOrDefault(taskNo, Stat.NONE), ordered, (int) notOpened));
    }

    private static ReachTaskVO vo(MbrReachTask t, Stat stat, List<OrderedMember> ordered, int notOpened) {
        int sent = nz(t.getSentCount());
        int opened = stat.opened();
        return new ReachTaskVO(t.getTaskNo(), t.getScene(), t.getTitle(), t.getBody(), t.getAudienceDesc(),
                UtcTime.millis(t.getSentAt()), UtcTime.millis(t.getStatsUntil()),
                "SENT".equals(t.getDeliveryStatus()) && System.currentTimeMillis() > UtcTime.millis(t.getStatsUntil()),
                nz(t.getMatchedCount()), sent, nz(t.getPushedCount()), nz(t.getSkippedCount()),
                parseSkips(t.getSkipDetail()),
                opened, stat.ordered(), stat.amount(),
                ordered, notOpened, t.getDeliveryStatus(), UtcTime.millis(t.getScheduledAt()), t.getScheduleZone());
    }

    static List<ReachPlan.Skip> parseSkips(String detail) {
        if (detail == null || detail.isBlank()) {
            return List.of();
        }
        return java.util.Arrays.stream(detail.split(",")).map(p -> p.split(":"))
                .filter(p -> p.length == 2)
                .map(p -> new ReachPlan.Skip(p[0], Integer.parseInt(p[1].trim()))).toList();
    }

    private static int nz(Integer v) {
        return v == null ? 0 : v;
    }

    /**
     * 筛人。<b>plan 与 send 共用这一处</b>，且与发券、活动共用同一个 {@link AudienceResolver} ——
     * 两处各筛一遍，商家看到的「能发 25 人」与实际发出的数量会对不上。
     */
    private AudienceResolution sift(String entityNo, List<AudienceItem> audiences, String scene) {
        return resolver.resolve(entityNo, audiences, scene);
    }

    private static List<ReachPlan.Skip> skips(AudienceResolution r) {
        return r.skips().stream().map(s -> new ReachPlan.Skip(s.reason(), s.count())).toList();
    }
}
