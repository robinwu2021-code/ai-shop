package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.member.dto.MemberVOs;
import ai.neargo.shop.member.dto.MemberVOs.MemberDetailVO;
import ai.neargo.shop.member.dto.MemberVOs.MemberSourceVO;
import ai.neargo.shop.member.dto.MemberVOs.TagVO;
import ai.neargo.shop.member.entity.MbrMember;
import ai.neargo.shop.member.service.MemberService;
import ai.neargo.shop.member.service.MemberTagService;
import ai.neargo.shop.promotion.entity.EntUsage;
import ai.neargo.shop.promotion.entity.PmtInvite;
import ai.neargo.shop.promotion.mapper.EntUsageMapper;
import ai.neargo.shop.promotion.mapper.PromotionMappers.InviteMapper;
import ai.neargo.shop.user.service.PersonService;
import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

/** 会员生日；新会员的来源记下分享人与活动，并自动打标签。 */
@SpringBootTest
@ActiveProfiles("test")
class MemberBirthdayAndSourceFlowTest {

    private static final String STORE = "ST-1";
    private static int seq = 7600;

    @Autowired private MemberService members;
    @Autowired private MemberTagService tags;
    @Autowired private PersonService persons;
    @Autowired private InviteMapper invites;
    @Autowired private EntUsageMapper usages;

    private String entity;
    private String userNo;
    private String personNo;

    @BeforeEach
    void setUp() {
        entity = "M-MBS-" + (++seq);
        userNo = "U-MBS-" + seq;
        String phone = "1360000" + seq;
        personNo = persons.resolveOrCreateByPhone(phone).getPersonNo();
        persons.bindOnLogin(userNo, phone);
    }

    private void paid(String orderNo) {
        members.onOrderPaid(orderNo, userNo, personNo, entity, STORE, 5_000, System.currentTimeMillis());
    }

    private MemberDetailVO detail() {
        return DataScopeContext.executeWithoutScope(() -> members.detail(entity,
                members.find(entity, personNo).orElseThrow().getMemberNo()).orElseThrow());
    }

    private void usedActivity(String activityNo, String title, String orderNo) {
        EntUsage used = new EntUsage();
        used.setUsageNo("US-" + orderNo);
        used.setUsageType(EntUsage.USE);
        used.setPromoType(EntUsage.ACTIVITY);
        used.setActivityNo(activityNo);
        used.setUserNo(userNo);
        used.setEntityNo(entity);
        used.setTitle(title);
        used.setSubOrderNo(orderNo);
        used.setStatus(EntUsage.COMMITTED);
        used.setOccurredAt(LocalDateTime.now());
        DataScopeContext.executeWithoutScope(() -> usages.insert(used));
    }

    @Test
    @DisplayName("本人填、改、清空生日；商家代填；不是这家会员的填不了")
    void birthdayIsKeptPerShopAndCanBeCleared() {
        paid("SUB-MBS-A" + seq);

        members.setBirthdayByUser(userNo, entity, "02-29");
        assertThat(detail().birthday()).isEqualTo("02-29");
        assertThat(members.myMemberships(userNo).getFirst().birthday()).isEqualTo("02-29");

        members.setBirthday(entity, detail().member().memberNo(), "12-01");
        assertThat(detail().birthday()).isEqualTo("12-01");

        members.setBirthdayByUser(userNo, entity, "");
        assertThat(detail().birthday()).isNull();
        assertThatThrownBy(() -> members.setBirthdayByUser(userNo, "M-MBS-OTHER", "12-01"))
                .isInstanceOf(BizException.class);
    }

    @ParameterizedTest
    @CsvSource({"02-29,true", "12-31,true", "04-30,true", "'',true", "02-30,false", "04-31,false", "13-01,false",
            "00-10,false", "2-9,false", "1990-02-09,false"})
    void onlyRealMonthDaysAreAccepted(String birthday, boolean accepted) {
        assertThat(birthday.matches(MemberVOs.BIRTHDAY)).isEqualTo(accepted);
    }

    @Test
    @DisplayName("朋友邀请来的：首次来源是分享，记下分享人和活动；下单那行不重复记")
    void invitedMemberKeepsTheInviterAndTheActivity() {
        String order = "SUB-MBS-B" + seq;
        PmtInvite invite = new PmtInvite();
        invite.setInviteNo("INV-MBS-" + seq);
        invite.setActivityNo("ACT-MBS-" + seq);
        invite.setInviterUserNo("U-MBS-FRIEND");
        invite.setInviteeUserNo(userNo);
        invite.setStatus(PmtInvite.QUALIFIED);
        invite.setIsNewUser(1);
        invite.setRewardOn(PmtInvite.REWARD_ON_FIRST_PAID);
        invite.setFirstPaidOrderNo(order);
        DataScopeContext.executeWithoutScope(() -> invites.insert(invite));

        paid(order);

        List<MemberSourceVO> sources = detail().sources();
        MemberSourceVO first = sources.stream().filter(MemberSourceVO::isFirst).findFirst().orElseThrow();
        assertThat(first.sourceType()).isEqualTo(MbrMember.SOURCE_SHARE);
        assertThat(first.inviterUserNo()).isEqualTo("U-MBS-FRIEND");
        assertThat(first.inviterRole()).isEqualTo("CUSTOMER");
        assertThat(first.activityNo()).isEqualTo("ACT-MBS-" + seq);
        assertThat(sources).filteredOn(s -> MbrMember.SOURCE_ORDER.equals(s.sourceType())).singleElement()
                .satisfies(s -> {
                    assertThat(s.isFirst()).isFalse();
                    assertThat(s.inviterUserNo()).isNull();
                });
    }

    @Test
    @DisplayName("首单用了活动：来源记活动号，自动打标签；事件重复到不重复；老会员再用别的活动不再打")
    void activityMemberIsTaggedOnce() {
        String order = "SUB-MBS-C" + seq;
        usedActivity("ACT-1-" + seq, "开业满减", order);

        paid(order);
        paid(order);

        assertThat(detail().sources()).singleElement().satisfies(s -> {
            assertThat(s.sourceType()).isEqualTo(MbrMember.SOURCE_ORDER);
            assertThat(s.isFirst()).isTrue();
            assertThat(s.activityNo()).isEqualTo("ACT-1-" + seq);
        });
        assertThat(detail().tags()).extracting(TagVO::name).singleElement().asString().contains("开业满减");

        String later = "SUB-MBS-D" + seq;
        usedActivity("ACT-2-" + seq, "周年庆", later);
        paid(later);
        assertThat(detail().tags()).hasSize(1);
    }

    @Test
    @DisplayName("商家标签已满：照常入会，只是不打标签")
    void fullTagListDoesNotBlockJoining() {
        for (int i = 0; i < 50; i++) {
            tags.create(entity, "标签" + i, "OP");
        }
        String order = "SUB-MBS-E" + seq;
        usedActivity("ACT-3-" + seq, "开业满减", order);

        paid(order);

        assertThat(detail().tags()).isEmpty();
    }
}
