package ai.neargo.shop.scenario;

import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.common.time.UtcTime;
import ai.neargo.shop.member.dto.MemberVOs.MemberQuery;
import ai.neargo.shop.member.entity.MbrReachLog;
import ai.neargo.shop.message.entity.MsgMessage;
import ai.neargo.shop.member.mapper.MemberMappers.ReachLogMapper;
import ai.neargo.shop.member.service.MemberReachService;
import ai.neargo.shop.member.service.ScheduledReachService;
import ai.neargo.shop.spi.member.MemberQueryPort.AudienceItem;
import org.springframework.jdbc.core.JdbcTemplate;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneId;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.member.service.MemberSegmentService;
import ai.neargo.shop.member.service.MemberService;
import ai.neargo.shop.user.service.PersonService;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.util.List;
import javax.sql.DataSource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 给会员发消息（P7）。
 *
 * <p><b>这是整条线上唯一会打扰真实用户的功能</b>，所以这组用例守的全是
 * 「宁可少发」的那一侧：频次闸拦住第二条、退订之后不再发、
 * <b>线索一律不发</b>（商家录进来的号，本人从没同意过接收任何东西）。
 *
 * <p>还有一条同样重要：**跳过要报数，不能静默**。商家选了 30 个人实发 8 个，
 * 只说「发送成功」的话，他会以为 30 个人都收到了。
 */
@SpringBootTest
@ActiveProfiles("test")
class MemberReachFlowTest {

    @Autowired
    private MemberReachService reachService;

    @Autowired
    private MemberService memberService;

    @Autowired
    private MemberSegmentService segmentService;

    @Autowired
    private PersonService personService;

    @Autowired
    private ReachLogMapper reachMapper;

    @Autowired
    private ai.neargo.shop.message.notify.PushTokenBinder tokenBinder;

    @Autowired
    private ai.neargo.shop.message.MessageService messageService;

    @Autowired
    private ai.neargo.shop.message.mapper.MessageMappers.MessageMapper messageMapper;

    @Autowired private ScheduledReachService scheduled;
    @Autowired private JdbcTemplate db;
    /** 会员表所在的库；单独成源时与主库不是同一个（{@code SHOP_TEST_MEMBER_DB=separate}） */
    private JdbcTemplate memberDb;

    @Autowired
    void memberData(@Qualifier(ModuleDataSources.MEMBER_MARKETING_DATA_SOURCE) DataSource data) {
        memberDb = new JdbcTemplate(data);
    }

    /** 同一个库里别的测试类会留下待发的任务，{@code dispatchDue} 会一起数进去 */
    @BeforeEach
    void dropTasksLeftByOtherTests() {
        memberDb.update("UPDATE mbr_reach_task SET delivery_status='CANCELLED' WHERE delivery_status IN ('SCHEDULED','SENDING')");
    }

    @Test
    void scheduledReachResumesWithCurrentMembershipAndOptOut() {
        String e = "M-RCH-S-" + (++seq);
        db.update("INSERT INTO mch_entity(entity_no,name,status,market,tenant_no,created_at,updated_at) "
                + "VALUES (?,'schedule','ACTIVE','CN','MAIN',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)", e);
        ZoneId zone = ZoneId.of("Asia/Shanghai");
        var local = LocalDateTime.now(zone).plusDays(1).withNano(0);
        var request = new ScheduledReachService.Request(List.of(new AudienceItem("ALL", "*")),
                "all", "NOTICE", "title", "body", local);
        String optOut = registeredMember(e, false);
        String no = scheduled.schedule(e, request, "OP", "first");
        assertThat(scheduled.schedule(e, request, "OP", "first")).isEqualTo(no);
        var changed = new ScheduledReachService.Request(request.audiences(), "all", "NOTICE", "other", "body", local);
        assertThatThrownBy(() -> scheduled.schedule(e, changed, "OP", "first")).isInstanceOf(BizException.class);
        String cancelled = scheduled.schedule(e, request, "OP", "second");
        assertThatThrownBy(() -> scheduled.cancel("other", cancelled)).isInstanceOf(BizException.class);
        scheduled.cancel(e, cancelled);
        assertThat(reachService.task(e, cancelled).orElseThrow().deliveryStatus()).isEqualTo("CANCELLED");
        var initial = reachService.task(e, no).orElseThrow();
        assertThat(initial.scheduledAt()).isEqualTo(local.atZone(zone).toInstant().toEpochMilli());
        assertThat(initial.matched()).isOne();
        assertThat(scheduled.dispatchDue(1)).isZero();
        String joined = registeredMember(e, false);
        memberService.setReachOptOut(e, optOut, true);
        memberDb.update("UPDATE mbr_reach_task SET scheduled_at='1970-01-01 00:00:00' WHERE task_no IN (?,?)", no, cancelled);
        assertThatThrownBy(() -> scheduled.cancel(e, no)).isInstanceOf(BizException.class);
        assertThat(scheduled.dispatchDue(1)).isOne();
        assertThat(reachService.task(e, no).orElseThrow().deliveryStatus()).isEqualTo("SENDING");
        assertThat(scheduled.dispatchDue(1)).isOne();
        assertThat(scheduled.dispatchDue(1)).isZero();
        var result = reachService.task(e, no).orElseThrow();
        assertThat(result.deliveryStatus()).isEqualTo("SENT");
        assertThat(result.matched()).isEqualTo(2);
        assertThat(result.sent()).isOne();
        assertThat(result.skips()).containsExactly(new MemberReachService.ReachPlan.Skip("OPT_OUT", 1));
        assertThat(memberDb.queryForObject("SELECT outcome FROM mbr_reach_log WHERE task_no=? AND member_no=?",
                String.class, no, optOut)).isEqualTo("OPT_OUT");
        String reachNo = memberDb.queryForObject("SELECT reach_no FROM mbr_reach_log WHERE task_no=? AND member_no=? "
                + "AND outcome='SENT' AND sent_at IS NOT NULL", String.class, no, joined);
        assertThat(db.queryForObject("SELECT COUNT(*) FROM notify_message WHERE dedup_key=?", Integer.class, reachNo))
                .isOne();
        assertThat(memberDb.queryForObject("SELECT COUNT(*) FROM mbr_reach_log WHERE task_no=? AND sent_at IS NULL "
                + "AND reach_no IS NULL", Integer.class, no)).as("跳过的人有行、没有发送时刻与触达号").isOne();
        assertThat(memberDb.queryForObject("SELECT COUNT(*) FROM mbr_reach_log WHERE task_no=?",
                Integer.class, cancelled)).isZero();
    }

    @Test
    @DisplayName("预约触达冻结人群版本：预约后改人群规则，到期仍按预约时的规则选人")
    void scheduledReachUsesSegmentVersionFrozenAtScheduling() {
        String e = "M-RCH-V-" + (++seq);
        db.update("INSERT INTO mch_entity(entity_no,name,status,market,tenant_no,created_at,updated_at) "
                + "VALUES (?,'schedule','ACTIVE','CN','MAIN',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)", e);
        String member = registeredMember(e, false);
        String name = "冻结人群" + seq;
        String seg = segmentService.save(e, null, name, null, new MemberQuery(null, null, null, null, null,
                List.of(), null, null, 1L, null, 1, 0)).segmentNo();
        var local = LocalDateTime.now(ZoneId.of("Asia/Shanghai")).plusDays(1).withNano(0);
        String no = scheduled.schedule(e, new ScheduledReachService.Request(
                List.of(new AudienceItem("SEGMENT", seg)), "seg", "NOTICE", "title", "body", local), "OP", "k1");
        assertThat(memberDb.queryForObject("SELECT audience_json FROM mbr_reach_task WHERE task_no=?", String.class, no))
                .as("存的是版本引用").contains(seg + "@1");

        segmentService.save(e, seg, name, null, new MemberQuery(null, null, null, null, null,
                List.of(), null, null, 900_000_000L, null, 1, 0));
        memberDb.update("UPDATE mbr_reach_task SET scheduled_at='1970-01-01 00:00:00' WHERE task_no=?", no);
        assertThat(scheduled.dispatchDue(5)).isOne();
        assertThat(reachService.task(e, no).orElseThrow().sent()).as("仍按预约时的规则选中他").isOne();
        assertThat(memberDb.queryForObject("SELECT COUNT(*) FROM mbr_reach_log WHERE task_no=? AND member_no=? "
                + "AND outcome='SENT'", Integer.class, no, member)).isOne();
    }

    private static int seq = 9100;

    /** 已注册、已入会、手机上装着 App（可触达） */
    private String registeredMember(String entityNo) {
        return registeredMember(entityNo, true);
    }

    private String registeredMember(String entityNo, boolean withDevice) {
        String phone = "1340000" + (++seq);
        String userNo = "U-RCH-" + seq;
        String personNo = personService.resolveOrCreateByPhone(phone).getPersonNo();
        personService.bindOnLogin(userNo, phone);
        if (withDevice) {
            tokenBinder.register("USER", userNo, "APP_ANDROID", "GETUI", "cid-rch-" + seq);
        }
        memberService.onOrderPaid("SUB-RCH-" + seq, userNo, personNo, entityNo, "ST-1",
                5_000, System.currentTimeMillis());
        return memberService.find(entityNo, personNo).orElseThrow().getMemberNo();
    }

    private String allSegment(String entityNo) {
        return segmentService.save(entityNo, null, "全部" + (++seq), null,
                new MemberQuery(null, null, null, null, null, List.of(),
                        null, null, null, null, 1, 0)).segmentNo();
    }

    @Test
    @DisplayName("★★★ 频次闸：同一场景发过一次之后，第二条当场被拦")
    void secondMessageWithinWindowIsBlocked() {
        String e = "M-RCH-" + (++seq);
        registeredMember(e);
        String seg = allSegment(e);

        var first = reachService.send(e, seg, MbrReachLog.SCENE_WAKEUP, "回来看看", "上新了", "OP");
        assertThat(first.sent()).isEqualTo(1);

        var plan = reachService.plan(e, seg, MbrReachLog.SCENE_WAKEUP);
        assertThat(plan.reachable()).as("14 天内不该再唤回同一个人").isZero();
        assertThat(plan.skips()).extracting(x -> x.reason()).containsExactly("TOO_SOON");
    }

    @Test
    @DisplayName("★★★ 没有推送设备的人照样收得到：进小程序消息列表，只是不推送（批 D）")
    void noDeviceStillReceivesInInbox() {
        String e = "M-RCH-" + (++seq);
        String miniOnly = registeredMember(e, false);   // 只在小程序里的买家：没有推送设备
        registeredMember(e, true);
        String seg = allSegment(e);

        var plan = reachService.plan(e, seg, MbrReachLog.SCENE_NOTICE);
        assertThat(plan.matched()).isEqualTo(2);
        assertThat(plan.reachable()).as("两个人都收得到").isEqualTo(2);
        assertThat(plan.pushable()).as("其中一个会亮屏").isEqualTo(1);
        assertThat(plan.skips()).isEmpty();

        var r = reachService.send(e, seg, MbrReachLog.SCENE_NOTICE, "上新了", "来看看", "OP");
        assertThat(r.sent()).isEqualTo(2);
        assertThat(r.pushed()).isEqualTo(1);

        String reachNo = reachMapper.selectOne(Wrappers.<MbrReachLog>lambdaQuery()
                .eq(MbrReachLog::getTaskNo, r.taskNo()).eq(MbrReachLog::getMemberNo, miniOnly)).getReachNo();
        MsgMessage m = messageMapper.selectOne(Wrappers.<MsgMessage>lambdaQuery()
                .eq(MsgMessage::getDedupKey, reachNo));
        assertThat(m).as("他的消息列表里有这一条").isNotNull();
        assertThat(m.getMsgType()).isEqualTo(MsgMessage.MARKETING);
        assertThat(m.getLink()).isEqualTo("/pages/store/index?merchantNo=" + e + "&reach=" + reachNo);
    }

    @Test
    @DisplayName("★★ 平台营销日上限满了的人不计入发出，也不推送 —— 那一天他已经被打扰够了")
    void dailyMarketingCapIsRespected() {
        String e = "M-RCH-" + (++seq);
        String memberNo = registeredMember(e, true);
        String userNo = "U-RCH-" + seq;
        /*
         * 塞满到被拒为止，不写死 5：日上限是平台设置（notify.quota），别的用例会改它 ——
         * 写死的话单独跑绿、全量红，报错还指在这一行而不是真因上。
         */
        int filled = 0;
        while (filled < 50 && messageService.inboxMarketing(userNo, "别家", "别家", null, "CAP-" + seq + "-" + filled)) {
            filled++;
        }
        assertThat(filled).as("上限之内先塞得进去").isPositive().isLessThan(50);
        String seg = allSegment(e);

        var r = reachService.send(e, seg, MbrReachLog.SCENE_NOTICE, "上新了", "来看看", "OP");
        assertThat(reachService.plan(e, seg, MbrReachLog.SCENE_NOTICE).reachable()).isZero();
        assertThat(r.sent()).isZero();
        assertThat(r.pushed()).isZero();
        assertThat(r.skipped()).isOne();
        assertThat(r.skips()).containsExactly(new MemberReachService.ReachPlan.Skip("DAILY_LIMIT", 1));
        assertThat(reachService.task(e, r.taskNo()).orElseThrow().skips()).isEqualTo(r.skips());
        MbrReachLog row = reachMapper.selectOne(Wrappers.<MbrReachLog>lambdaQuery()
                .eq(MbrReachLog::getTaskNo, r.taskNo()).eq(MbrReachLog::getMemberNo, memberNo));
        assertThat(row.getOutcome()).as("跳过的人留下原因").isEqualTo("DAILY_LIMIT");
        assertThat(row.getReachNo()).as("但没有触达号，不算发过").isNull();
        assertThat(UtcTime.millis(row.getSentAt())).isNull();
    }

    @Test
    @DisplayName("★ 同一条会员消息不会进两次消息列表（dedupKey = reachNo）")
    void inboxIsIdempotentPerReachNo() {
        String userNo = "U-RCH-DEDUP-" + (++seq);
        assertThat(messageService.inboxMarketing(userNo, "t", "b", null, "RC-DEDUP-" + seq)).isTrue();
        assertThat(messageService.inboxMarketing(userNo, "t", "b", null, "RC-DEDUP-" + seq)).isFalse();
    }

    @Test
    @DisplayName("★★ 频次闸按场景分档：唤回发过了，公告仍然发得出去")
    void gateIsPerScene() {
        String e = "M-RCH-" + (++seq);
        registeredMember(e);
        String seg = allSegment(e);

        reachService.send(e, seg, MbrReachLog.SCENE_WAKEUP, "回来看看", "上新了", "OP");

        // 一周三条公告让人烦，一周唤回三次让人拉黑 —— 两者不是一回事，不能共用一档
        assertThat(reachService.plan(e, seg, MbrReachLog.SCENE_NOTICE).reachable()).isEqualTo(1);
    }

    @Test
    @DisplayName("★★★ 线索一律不发 —— 商家录进来的号，本人从没同意过接收任何东西")
    void leadsAreNeverReached() {
        String e = "M-RCH-" + (++seq);
        String phone = "1340001" + (++seq);
        memberService.enroll(e, phone, "老熟人", List.of(), "ST-1", "OP");
        String seg = allSegment(e);

        var plan = reachService.plan(e, seg, MbrReachLog.SCENE_NOTICE);
        assertThat(plan.matched()).as("他在人群里").isEqualTo(1);
        assertThat(plan.reachable()).as("但一条也发不出去").isZero();
        assertThat(plan.skips()).extracting(x -> x.reason()).containsExactly("LEAD");
    }

    @Test
    @DisplayName("★★★ 退订之后不再发；跳过原因要能说出人话")
    void optOutIsRespected() {
        String e = "M-RCH-" + (++seq);
        String memberNo = registeredMember(e);
        String seg = allSegment(e);
        assertThat(reachService.plan(e, seg, MbrReachLog.SCENE_NOTICE).reachable()).isEqualTo(1);

        memberService.setReachOptOut(e, memberNo, true);

        var plan = reachService.plan(e, seg, MbrReachLog.SCENE_NOTICE);
        assertThat(plan.reachable()).isZero();
        assertThat(plan.skips()).extracting(x -> x.reason()).containsExactly("OPT_OUT");
    }

    @Test
    @DisplayName("★★★ 跳过要报数不静默：三个人里两个发不出去，界面上要看得见为什么")
    void skipsAreCountedByReason() {
        String e = "M-RCH-" + (++seq);
        registeredMember(e);                                   // 能发
        String optOut = registeredMember(e);
        memberService.setReachOptOut(e, optOut, true);          // 退订
        memberService.enroll(e, "1340002" + (++seq), null, List.of(), "ST-1", "OP");  // 线索
        String seg = allSegment(e);

        var plan = reachService.plan(e, seg, MbrReachLog.SCENE_NOTICE);
        assertThat(plan.matched()).isEqualTo(3);
        assertThat(plan.reachable()).isEqualTo(1);
        assertThat(plan.skips()).extracting(x -> x.reason())
                .containsExactlyInAnyOrder("OPT_OUT", "LEAD");
    }

    @Test
    @DisplayName("同一个防重键重发：返回原来那次，不会再发一遍；换了内容报冲突")
    void resendingWithSameKeyDeliversOnce() {
        String e = "M-RCH-" + (++seq);
        String memberNo = registeredMember(e, false);
        var one = List.of(new AudienceItem(AudienceItem.MEMBER, memberNo));

        var first = reachService.send(e, one, null, MbrReachLog.SCENE_NOTICE, "上新了", "来看看", "OP", "k1");
        var again = reachService.send(e, one, null, MbrReachLog.SCENE_NOTICE, "上新了", "来看看", "OP", "k1");

        assertThat(first.sent()).isOne();
        assertThat(first.pending()).isZero();
        assertThat(again).isEqualTo(first);
        assertThat(reachService.tasks(e, 1, 20)).hasSize(1);
        assertThatThrownBy(() -> reachService.send(e, one, null, MbrReachLog.SCENE_NOTICE, "别的", "来看看", "OP", "k1"))
                .isInstanceOf(BizException.class).hasMessage(ErrorCode.CONFLICT.name());
    }

    @Test
    @DisplayName("只发给一个会员：别人收不到；别家的会员号命中不了")
    void singleMemberAudience() {
        String e = "M-RCH-" + (++seq);
        String target = registeredMember(e, false);
        registeredMember(e, false);

        var r = reachService.send(e, List.of(new AudienceItem(AudienceItem.MEMBER, target)),
                MbrReachLog.SCENE_NOTICE, "上新了", "来看看", "OP");

        assertThat(r.sent()).isOne();
        assertThat(reachMapper.selectList(Wrappers.<MbrReachLog>lambdaQuery().eq(MbrReachLog::getTaskNo, r.taskNo())))
                .extracting(MbrReachLog::getMemberNo).containsExactly(target);
        assertThat(reachService.plan("M-OTHER-" + seq, List.of(new AudienceItem(AudienceItem.MEMBER, target)),
                MbrReachLog.SCENE_NOTICE).matched()).isZero();
    }

    @Test
    @DisplayName("一次请求发不完：剩下的由分钟任务接着发，不重发也不漏发")
    void unfinishedSendIsResumedByTheMinuteJob() {
        String e = "M-RCH-" + (++seq);
        registeredMember(e, false);
        registeredMember(e, false);
        var message = new ScheduledReachService.Message(List.of(new AudienceItem(AudienceItem.ALL, "*")), null,
                MbrReachLog.SCENE_NOTICE, "上新了", "来看看");

        String no = scheduled.sendNow(e, message, "OP", "slow", Duration.ZERO);
        assertThat(reachService.send(e, message.audiences(), null, message.scene(), message.title(), message.body(),
                "OP", "slow").pending()).as("请求里一个都没来得及发").isEqualTo(2);

        scheduled.dispatchDue(1);
        assertThat(reachService.task(e, no).orElseThrow().deliveryStatus()).isEqualTo("SENDING");
        scheduled.dispatchDue(5);
        var done = reachService.task(e, no).orElseThrow();
        assertThat(done.deliveryStatus()).isEqualTo("SENT");
        assertThat(done.sent()).isEqualTo(2);
    }

    @Test
    @DisplayName("★★ 发出去的每一条都留痕：频次闸靠它，效果也靠它")
    void everySendLeavesATrail() {
        String e = "M-RCH-" + (++seq);
        String memberNo = registeredMember(e);
        String seg = allSegment(e);

        var r = reachService.send(e, seg, MbrReachLog.SCENE_COUPON, "给你一张券", "满 30 减 5", "OP");

        List<MbrReachLog> rows = reachMapper.selectList(Wrappers.<MbrReachLog>lambdaQuery()
                .eq(MbrReachLog::getTaskNo, r.taskNo()));
        assertThat(rows).hasSize(1);
        assertThat(rows.get(0).getMemberNo()).isEqualTo(memberNo);
        assertThat(rows.get(0).getScene()).isEqualTo(MbrReachLog.SCENE_COUPON);
        assertThat(rows.get(0).getOrderedAt())
                .as("效果只认「收到后 7 天内下过单」，发的时候当然是空的").isNull();
    }
}
