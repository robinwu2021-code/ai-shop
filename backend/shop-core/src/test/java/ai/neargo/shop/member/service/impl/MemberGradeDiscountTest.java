package ai.neargo.shop.member.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.neargo.shop.member.dto.MemberVOs.GradeThreshold;
import ai.neargo.shop.member.entity.MbrLevelRule;
import ai.neargo.shop.member.entity.MbrLevelRule.Basis;
import ai.neargo.shop.member.entity.MbrMember;
import ai.neargo.shop.member.mapper.MemberGradeMapper;
import ai.neargo.shop.member.mapper.MemberMappers.MemberMapper;
import ai.neargo.shop.member.port.MemberQueryPortImpl;
import ai.neargo.shop.spi.member.MemberQueryPort.GradeDiscount;
import ai.neargo.shop.spi.user.PersonPort;
import jakarta.validation.Validation;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.json.JsonMapper;

/** 等级折扣写在 {@code benefits_json}、随规则版本走（TDD-试算与报价统一 §6.10） */
class MemberGradeDiscountTest {
    private final MemberGradeMapper rules = mock(MemberGradeMapper.class);
    private final MemberGradeServiceImpl grades = new MemberGradeServiceImpl(rules, JsonMapper.builder().build());

    private MbrLevelRule published(GradeThreshold... tiers) {
        grades.publish("MAIN", "E1", Basis.ORDER_COUNT, List.of(tiers), null, "OP");
        var saved = ArgumentCaptor.forClass(MbrLevelRule.class);
        verify(rules).insert(saved.capture());
        when(rules.active(any(), any(), any())).thenReturn(saved.getValue());
        return saved.getValue();
    }

    @Test
    void discountsAreKeptWithTheRuleVersion() {
        var rule = published(new GradeThreshold("SILVER", "银卡", 1, null), new GradeThreshold("GOLD", "金卡", 5, null, 9500),
                new GradeThreshold("TOP", "钻石", 9, null, 10_000));
        assertThat(rule.getBenefitsJson()).isEqualTo("{\"GOLD\":{\"payableRateBp\":9500}}");
        assertThat(rule.getLevelsJson()).doesNotContain("payableRateBp");
        assertThat(grades.active("MAIN", "E1").orElseThrow().tiers()).extracting(GradeThreshold::payableRateBp)
                .containsExactly(null, 9500, null);
        assertThat(grades.discount("MAIN", "E1", "GOLD")).contains(new GradeDiscount("GOLD", "金卡", 9500, rule.getVersionNo()));
        assertThat(grades.discount("MAIN", "E1", "SILVER")).isEmpty();
        assertThat(grades.discount("MAIN", "E1", "TOP")).as("10000 就是不打折").isEmpty();
        assertThat(grades.discount("MAIN", "E1", null)).isEmpty();
    }

    /** 以前发布的规则：权益是 {@code {}} 或空，等级照读，不打折 */
    @Test
    void rulesPublishedBeforeHaveNoDiscount() {
        var rule = new MbrLevelRule();
        rule.setVersionNo("LR-1");
        rule.setBasis(Basis.ORDER_COUNT.name());
        rule.setEffectiveFrom(LocalDateTime.now());
        rule.setLevelsJson("[{\"code\":\"GOLD\",\"name\":\"金卡\",\"minOrders\":5,\"minSpentMinor\":null}]");
        when(rules.active(any(), any(), any())).thenReturn(rule);
        for (String benefits : new String[] {"{}", null}) {
            rule.setBenefitsJson(benefits);
            assertThat(grades.active("MAIN", "E1").orElseThrow().tiers())
                    .containsExactly(new GradeThreshold("GOLD", "金卡", 5, null));
            assertThat(grades.discount("MAIN", "E1", "GOLD")).isEmpty();
        }
    }

    /** 按顾客认人：会员此刻的等级，去问当前规则；没有会员号的账号、不是会员的都是空 */
    @Test
    void theShoppersCurrentGradeDecides() {
        published(new GradeThreshold("GOLD", "金卡", 5, null, 9500));
        var people = mock(PersonPort.class);
        when(people.findByUser("U1")).thenReturn(Optional.of(new PersonPort.PersonView("P1", null, "U1", null)));
        var members = mock(MemberMapper.class);
        var port = new MemberQueryPortImpl(null, members, people, null);
        port.setGradeService(grades);
        assertThat(port.gradeDiscount("MAIN", "E1", "U1")).as("不是会员").isEmpty();
        var member = new MbrMember();
        when(members.selectOne(any())).thenReturn(member);
        assertThat(port.gradeDiscount("MAIN", "E1", "U1")).as("没定级").isEmpty();
        member.setGradeCode("GOLD");
        assertThat(port.gradeDiscount("MAIN", "E1", "U1")).map(GradeDiscount::payableRateBp).contains(9500);
        assertThat(port.gradeDiscount("MAIN", "E1", "U2")).as("没有会员号的账号").isEmpty();
    }

    @Test
    void theRateIsBetweenOneAndFullPrice() {
        try (var factory = Validation.buildDefaultValidatorFactory()) {
            var validator = factory.getValidator();
            for (Integer bp : new Integer[] {0, 10_001}) {
                assertThat(validator.validate(new GradeThreshold("GOLD", "金卡", 5, null, bp))).as("%s", bp).hasSize(1);
            }
            for (Integer bp : new Integer[] {null, 1, 10_000}) {
                assertThat(validator.validate(new GradeThreshold("GOLD", "金卡", 5, null, bp))).as("%s", bp).isEmpty();
            }
        }
    }
}
