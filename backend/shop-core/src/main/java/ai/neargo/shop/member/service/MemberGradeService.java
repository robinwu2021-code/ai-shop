package ai.neargo.shop.member.service;

import ai.neargo.shop.member.dto.MemberVOs.GradeRuleVO;
import ai.neargo.shop.member.dto.MemberVOs.GradeThreshold;
import ai.neargo.shop.member.entity.MbrLevelRule.Basis;
import ai.neargo.shop.spi.member.MemberQueryPort.GradeDiscount;
import java.util.List;
import java.util.Optional;

/**
 * 权益等级（如金卡、银卡）：商家自己定规则，按累计单数或累计消费定级。
 * 与新客、熟客这些经营分层是两回事，那边口径由平台统一（{@link MemberLevelService}）。
 */
public interface MemberGradeService {

    /** 当前生效的规则；没发布过或已停用为空 */
    Optional<GradeRuleVO> active(String tenantNo, String entityNo);

    /** 当前规则里这一级打几折；没有规则、没有这一级、这一级不打折都是空 */
    Optional<GradeDiscount> discount(String tenantNo, String entityNo, String gradeCode);

    /**
     * 发布一整份规则，立即生效并给全部会员重新定级。
     *
     * @param tiers             从低到高
     * @param expectedVersionNo 改之前看到的版本号，第一次发布为空；对不上说明别人刚改过，报冲突
     */
    GradeRuleVO publish(String tenantNo, String entityNo, Basis basis, List<GradeThreshold> tiers,
                        String expectedVersionNo, String operatorNo);

    /** 停用，会员不再有等级。以前的版本留着 */
    void stop(String tenantNo, String entityNo, String expectedVersionNo);

    /**
     * 按当前规则重新定级；没有规则时什么都不做。
     *
     * @param memberNo 空 = 主体下全部会员
     */
    void regrade(String tenantNo, String entityNo, String memberNo);
}
