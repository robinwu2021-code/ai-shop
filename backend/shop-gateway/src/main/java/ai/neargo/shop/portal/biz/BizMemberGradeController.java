package ai.neargo.shop.portal.biz;

import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.auth.BizPerms;
import ai.neargo.shop.auth.SecurityUtils;
import ai.neargo.shop.member.dto.MemberVOs.GradeRuleVO;
import ai.neargo.shop.member.dto.MemberVOs.GradeThreshold;
import ai.neargo.shop.member.entity.MbrLevelRule.Basis;
import ai.neargo.shop.member.service.MemberGradeService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import org.springframework.context.annotation.Profile;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * 会员等级规则。看规则要会员权限；发布和停用会改动全部会员的等级，与会员经营口径一样要门店管理权限。
 */
@Profile("api")
@RestController
public class BizMemberGradeController {

    private final MemberGradeService grades;

    public BizMemberGradeController(MemberGradeService grades) {
        this.grades = grades;
    }

    /** 当前生效的规则；没有发布过、或已经停用，返回空 */
    @PreAuthorize("@perm.canBiz('" + BizPerms.CUSTOMER + "')")
    @GetMapping("/biz/member-grade/get")
    public GradeRuleVO get() {
        return grades.active(tenant(), BizContext.requireMerchantNo()).orElse(null);
    }

    @PreAuthorize("@perm.canBiz('" + BizPerms.STORE_ADMIN + "')")
    @PostMapping("/biz/member-grade/publish")
    public GradeRuleVO publish(@RequestBody @Valid PublishReq req) {
        return grades.publish(tenant(), BizContext.requireMerchantNo(), req.basis(), req.tiers(),
                req.expectedVersionNo(), SecurityUtils.requireUser().userNo());
    }

    @PreAuthorize("@perm.canBiz('" + BizPerms.STORE_ADMIN + "')")
    @PostMapping("/biz/member-grade/stop")
    public void stop(@RequestBody @Valid StopReq req) {
        grades.stop(tenant(), BizContext.requireMerchantNo(), req.expectedVersionNo());
    }

    private static String tenant() {
        return SecurityUtils.requireUser().tenantNo();
    }

    /**
     * @param tiers             从低到高
     * @param expectedVersionNo 改之前看到的版本号，第一次发布不传
     */
    public record PublishReq(@NotNull Basis basis, @NotEmpty @Size(max = 10) List<@NotNull @Valid GradeThreshold> tiers,
                             @Size(max = 32) String expectedVersionNo) {
    }

    public record StopReq(@NotBlank @Size(max = 32) String expectedVersionNo) {
    }
}
