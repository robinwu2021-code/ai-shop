package ai.neargo.shop.portal.biz;

import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.auth.BizPerms;
import ai.neargo.shop.auth.SecurityUtils;
import ai.neargo.shop.storedvalue.dto.StoredValuePlanVOs.PlanListVO;
import ai.neargo.shop.storedvalue.dto.StoredValuePlanVOs.PlanVO;
import ai.neargo.shop.storedvalue.service.StoredValuePlanService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import org.springframework.context.annotation.Profile;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 本店储值方案：看、建、启停。建好后不能改内容，要改就停用再建。 */
@Validated
@Profile("api")
@RestController
public class BizStoredValuePlanController {

    private final StoredValuePlanService plans;

    public BizStoredValuePlanController(StoredValuePlanService plans) {
        this.plans = plans;
    }

    /** 本店全部方案，可办理的在前；顺带告诉端上充值、付款开没开 */
    @PreAuthorize("@perm.canBiz('" + BizPerms.SV_PLAN_READ + "')")
    @GetMapping("/biz/stored-value/plan/list")
    public PlanListVO list() {
        return plans.list(BizContext.requireMerchantNo(), BizContext.requireStoreNo());
    }

    @PreAuthorize("@perm.canBiz('" + BizPerms.SV_PLAN_READ + "')")
    @GetMapping("/biz/stored-value/plan/get")
    public PlanVO get(@RequestParam @NotBlank @Size(max = 32) String planNo) {
        return plans.get(BizContext.requireMerchantNo(), BizContext.requireStoreNo(), planNo);
    }

    @PreAuthorize("@perm.canBiz('" + BizPerms.SV_PLAN_MANAGE + "')")
    @PostMapping("/biz/stored-value/plan/create")
    public PlanVO create(@RequestBody @Valid CreateReq req) {
        return plans.create(new StoredValuePlanService.CreateCmd(BizContext.requireMerchantNo(),
                BizContext.requireStoreNo(), SecurityUtils.currentUserNo(), req.title(), req.principalMinor(),
                req.bonusMinor()));
    }

    @PreAuthorize("@perm.canBiz('" + BizPerms.SV_PLAN_MANAGE + "')")
    @PostMapping("/biz/stored-value/plan/status/update")
    public PlanVO updateStatus(@RequestBody @Valid StatusReq req) {
        return plans.changeStatus(BizContext.requireMerchantNo(), BizContext.requireStoreNo(), req.planNo(),
                req.active());
    }

    /** 金额是最小货币单位；上限只为挡住多打几个零 */
    public record CreateReq(@NotBlank @Size(max = 60) String title,
                            @NotNull @Positive @Max(MAX_AMOUNT) Long principalMinor,
                            @NotNull @PositiveOrZero @Max(MAX_AMOUNT) Long bonusMinor) {
        static final long MAX_AMOUNT = 1_000_000_000L;
    }

    public record StatusReq(@NotBlank @Size(max = 32) String planNo, @NotNull Boolean active) {
    }
}
