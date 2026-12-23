package ai.neargo.shop.member.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.neargo.shop.member.dto.MemberVOs.GradeRuleVO;
import ai.neargo.shop.member.dto.MemberVOs.GradeThreshold;
import ai.neargo.shop.member.dto.MemberVOs.MemberQuery;
import ai.neargo.shop.member.dto.MemberVOs.MemberVO;
import ai.neargo.shop.member.entity.MbrLevelRule.Basis;
import ai.neargo.shop.member.entity.MbrMember;
import ai.neargo.shop.member.mapper.MemberMappers.MemberMapper;
import ai.neargo.shop.member.mapper.MemberMappers.MemberStoreMapper;
import ai.neargo.shop.member.mapper.MemberMappers.MemberTagMapper;
import ai.neargo.shop.member.mapper.MemberMappers.ReachLogMapper;
import ai.neargo.shop.member.service.MemberGradeService;
import ai.neargo.shop.member.service.MemberTagService;
import ai.neargo.shop.spi.user.MerchantQueryPort;
import ai.neargo.shop.spi.user.PersonPort;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** 收银查会员时看得到权益等级与折扣（TDD-Pocket只读数据补充 AC5） */
class MemberGradeOnMemberTest {

    private final MemberMapper members = mock(MemberMapper.class);
    private final MemberGradeService grades = mock(MemberGradeService.class);
    private final MemberQueries queries = new MemberQueries(members, mock(MemberStoreMapper.class),
            mock(MemberTagMapper.class), mock(ReachLogMapper.class), mock(PersonPort.class),
            mock(MerchantQueryPort.class), mock(MemberTagService.class), mock(MemberSources.class),
            mock(MemberTotals.class), grades);

    @BeforeEach
    void rule() {
        when(grades.active("MAIN", "E1")).thenReturn(Optional.of(new GradeRuleVO("LR-1", Basis.ORDER_COUNT,
                List.of(new GradeThreshold("SILVER", "银卡", 1, null), new GradeThreshold("GOLD", "金卡", 5, null, 9500)), 0)));
    }

    @Test
    void theListShowsEachMembersGradeAndWhatItPays() {
        found(member("M1", "GOLD", MbrMember.ACTIVE), member("M2", "SILVER", MbrMember.ACTIVE),
                member("M3", null, MbrMember.ACTIVE), member("M4", "GOLD", "BLOCKED"));

        assertThat(page()).extracting(MemberVO::gradeCode, MemberVO::gradeName, MemberVO::payableRateBp)
                .containsExactly(tuple("GOLD", "金卡", 9500), tuple("SILVER", "银卡", null), tuple(null, null, null),
                        tuple("GOLD", "金卡", null));
        verify(grades).active(any(), any());
    }

    @Test
    void theDetailShowsItToo() {
        when(members.selectOne(any())).thenReturn(member("M1", "GOLD", MbrMember.ACTIVE));
        assertThat(queries.detail("E1", "M1").orElseThrow().member().payableRateBp()).isEqualTo(9500);
    }

    /** 没有定级的商家不多查一次，返回里也不多出字段 */
    @Test
    void nothingChangesForShopsWithoutGrades() {
        found(member("M3", null, MbrMember.ACTIVE));
        assertThat(JsonMapper.builder().build().writeValueAsString(page().getFirst()))
                .doesNotContain("grade", "payableRateBp");
        verify(grades, never()).active(any(), any());
    }

    private List<MemberVO> page() {
        return queries.list("E1", new MemberQuery(null, null, null, null, null, List.of(), null, null, null, null,
                1, 20)).records();
    }

    private void found(MbrMember... rows) {
        when(members.selectPage(any(), any())).thenReturn(new Page<MbrMember>(1, 20).setRecords(List.of(rows)));
    }

    private static MbrMember member(String no, String grade, String status) {
        var member = new MbrMember();
        member.setTenantNo("MAIN");
        member.setEntityNo("E1");
        member.setMemberNo(no);
        member.setGradeCode(grade);
        member.setStatus(status);
        return member;
    }
}
