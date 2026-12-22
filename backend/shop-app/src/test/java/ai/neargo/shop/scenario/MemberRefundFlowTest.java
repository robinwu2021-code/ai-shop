package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.member.entity.MbrMember;
import ai.neargo.shop.member.entity.MbrMemberStore;
import ai.neargo.shop.member.entity.MbrReachLog;
import ai.neargo.shop.member.mapper.MemberMappers.MemberStoreMapper;
import ai.neargo.shop.member.service.MemberLevelService;
import ai.neargo.shop.member.service.MemberReachService;
import ai.neargo.shop.member.service.MemberService;
import ai.neargo.shop.spi.member.MemberEventPort;
import ai.neargo.shop.spi.member.MemberEventPort.OrderRefunded;
import ai.neargo.shop.spi.member.MemberQueryPort.AudienceItem;
import ai.neargo.shop.user.service.PersonService;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

/**
 * 退款冲减会员消费。此前只有加没有减：退掉的单一直算在累计消费和单数里，
 * 于是分层偏高、「消费满多少」的人群里有退光了的人。
 */
@SpringBootTest
@ActiveProfiles("test")
class MemberRefundFlowTest {

    private static final long DAY = 86_400_000L;
    private static final String STORE = "ST-RFD";

    @Autowired private MemberEventPort events;
    @Autowired private MemberService members;
    @Autowired private MemberLevelService levels;
    @Autowired private MemberReachService reach;
    @Autowired private PersonService people;
    @Autowired private MemberStoreMapper stores;

    private static int seq = 3100;

    private record Buyer(String entity, String person, String user) {
    }

    private Buyer buyer() {
        String phone = "1371200" + (++seq);
        String user = "U-RFD-" + seq;
        String person = people.resolveOrCreateByPhone(phone).getPersonNo();
        people.bindOnLogin(user, phone);
        return new Buyer("M-RFD-" + seq, person, user);
    }

    private String pay(Buyer b, long amount, long at) {
        String order = "SUB-RFD-" + (++seq);
        events.onOrderPaid(new MemberEventPort.OrderPaid(order, b.user(), b.person(), b.entity(), STORE, amount, at));
        return order;
    }

    private boolean refund(Buyer b, String refundNo, String order, long amount, boolean all) {
        return events.onOrderRefunded(new OrderRefunded(refundNo, order, b.entity(), amount, all));
    }

    private MbrMember member(Buyer b) {
        return members.find(b.entity(), b.person()).orElseThrow();
    }

    private MbrMemberStore store(Buyer b) {
        String memberNo = member(b).getMemberNo();
        return DataScopeContext.executeWithoutScope(() -> stores.selectOne(Wrappers.<MbrMemberStore>lambdaQuery()
                .eq(MbrMemberStore::getMemberNo, memberNo).eq(MbrMemberStore::getStoreNo, STORE)));
    }

    @Test
    @DisplayName("AC1 AC3 部分退款：消费减掉退的，单数不变；同一笔退款再来一次不再减")
    void partialRefundReducesSpendOnce() {
        Buyer b = buyer();
        long now = System.currentTimeMillis();
        pay(b, 5_000, now - DAY);
        String order = pay(b, 3_000, now);

        assertThat(refund(b, "RF-A-" + seq, order, 1_000, false)).isTrue();
        assertThat(refund(b, "RF-A-" + seq, order, 1_000, false)).as("重复通知").isFalse();

        MbrMember m = member(b);
        assertThat(m.getTotalSpentMinor()).isEqualTo(7_000);
        assertThat(m.getD90SpentMinor()).isEqualTo(7_000);
        assertThat(m.getOrderCount()).isEqualTo(2);
        assertThat(m.getD90OrderCount()).isEqualTo(2);
        assertThat(m.getLastOrderAt()).as("他确实来过，最近下单时间不回退").isEqualTo(now);
        assertThat(store(b).getTotalSpentMinor()).as("门店那份同样减").isEqualTo(7_000);
        assertThat(store(b).getOrderCount()).isEqualTo(2);
    }

    @Test
    @DisplayName("AC2 分两次退完：单数减一，从常客回到新客；每晚重算之后结果不变")
    void fullRefundDropsTheOrderAndSurvivesNightlyRecompute() {
        Buyer b = buyer();
        long now = System.currentTimeMillis();
        pay(b, 5_000, now - DAY);
        String order = pay(b, 3_000, now);
        assertThat(member(b).getLevel()).as("前置：两单是常客").isEqualTo(MbrMember.LEVEL_REGULAR);

        refund(b, "RF-B1-" + seq, order, 1_000, false);
        refund(b, "RF-B2-" + seq, order, 2_000, true);

        assertThat(member(b).getTotalSpentMinor()).isEqualTo(5_000);
        assertThat(member(b).getOrderCount()).isEqualTo(1);
        assertThat(member(b).getD90OrderCount()).isEqualTo(1);
        assertThat(member(b).getLevel()).isEqualTo(MbrMember.LEVEL_NEW);

        levels.recompute(now + 1_000);
        assertThat(member(b).getD90OrderCount()).as("重算按台账数，作废的单要抵掉").isEqualTo(1);
        assertThat(member(b).getLevel()).isEqualTo(MbrMember.LEVEL_NEW);
        assertThat(store(b).getD90OrderCount()).isEqualTo(1);
        assertThat(store(b).getLevel()).isEqualTo(MbrMember.LEVEL_NEW);
    }

    @Test
    @DisplayName("AC3 没计进过会员的单、别家的单，退款不动任何数；冲减不出现在来源列表里")
    void unknownOrderIsIgnoredAndRefundIsNotASource() {
        Buyer b = buyer();
        String order = pay(b, 5_000, System.currentTimeMillis());
        Buyer other = buyer();
        pay(other, 4_000, System.currentTimeMillis());

        assertThat(refund(b, "RF-C1-" + seq, "SUB-NEVER-COUNTED", 1_000, true)).isFalse();
        assertThat(refund(other, "RF-C2-" + seq, order, 1_000, true)).as("单不是这家的").isFalse();
        assertThat(member(b).getTotalSpentMinor()).isEqualTo(5_000);
        assertThat(member(other).getTotalSpentMinor()).isEqualTo(4_000);

        refund(b, "RF-C3-" + seq, order, 1_000, false);
        assertThat(members.detail(b.entity(), member(b).getMemberNo()).orElseThrow().sources()).hasSize(1);
    }

    @Test
    @DisplayName("AC4 触达带来的成单跟着退款走：部分退减金额，整单退撤销成单")
    void reachResultFollowsRefund() {
        Buyer b = buyer();
        long now = System.currentTimeMillis();
        pay(b, 1_000, now - 30 * DAY);
        String task = reach.send(b.entity(), List.of(new AudienceItem(AudienceItem.ALL, "*")),
                MbrReachLog.SCENE_NOTICE, "上新了", "来看看", "OP").taskNo();
        String order = pay(b, 6_000, now + 60_000);
        assertThat(reach.task(b.entity(), task).orElseThrow().orderedAmountMinor()).isEqualTo(6_000);

        refund(b, "RF-D1-" + seq, order, 2_000, false);
        assertThat(reach.task(b.entity(), task).orElseThrow().orderedAmountMinor()).isEqualTo(4_000);

        refund(b, "RF-D2-" + seq, order, 4_000, true);
        assertThat(reach.task(b.entity(), task).orElseThrow().ordered()).isZero();
    }
}
