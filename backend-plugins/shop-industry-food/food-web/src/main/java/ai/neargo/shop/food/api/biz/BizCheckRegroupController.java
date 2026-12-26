package ai.neargo.shop.food.api.biz;

import ai.neargo.shop.auth.BizPerms;
import ai.neargo.shop.auth.SecurityUtils;
import ai.neargo.shop.food.api.FoodBizStoreScope;
import ai.neargo.shop.food.api.FoodRequestScopeValidator;
import ai.neargo.shop.food.config.ConditionalOnFoodWebEnabled;
import ai.neargo.shop.food.config.FoodWebAutoConfiguration.PolicyEnabled;
import ai.neargo.shop.food.dto.CheckRegroupContracts.CheckMergeVO;
import ai.neargo.shop.food.dto.CheckRegroupContracts.LineSplitVO;
import ai.neargo.shop.food.dto.CheckRegroupContracts.MergeReq;
import ai.neargo.shop.food.dto.CheckRegroupContracts.SplitReq;
import ai.neargo.shop.food.service.CheckRegroupService;
import ai.neargo.shop.spi.user.StoreDirectoryPort;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.context.annotation.Conditional;
import org.springframework.context.annotation.Profile;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/** 两桌合并、按份拆给别桌（TDD-餐饮赠菜合并与按份拆 §3.4）。 */
@RestController
@Profile("api")
@ConditionalOnFoodWebEnabled
@Conditional(PolicyEnabled.class)
@Validated
public class BizCheckRegroupController {
    private final CheckRegroupService service;
    private final FoodBizStoreScope scope;

    public BizCheckRegroupController(CheckRegroupService service, StoreDirectoryPort stores,
            FoodRequestScopeValidator validator) {
        this.service = service;
        this.scope = new FoodBizStoreScope(stores, validator);
    }

    @PostMapping("/biz/x/food/check/merge")
    @PreAuthorize("@perm.canBiz('" + BizPerms.POS_DINE_MERGE + "')")
    public CheckMergeVO merge(@Valid @RequestBody MergeReq req,
            @RequestHeader("Idempotency-Key") @NotBlank @Size(max = 128) String key, HttpServletRequest request) {
        var context = scope.current(request);
        return service.merge(context.merchantNo(), context.currentStoreNo(), SecurityUtils.currentUserNo(), req, key);
    }

    @PostMapping("/biz/x/food/check/line/split")
    @PreAuthorize("@perm.canBiz('" + BizPerms.POS_DINE_MERGE + "')")
    public LineSplitVO split(@Valid @RequestBody SplitReq req,
            @RequestHeader("Idempotency-Key") @NotBlank @Size(max = 128) String key, HttpServletRequest request) {
        var context = scope.current(request);
        return service.split(context.merchantNo(), context.currentStoreNo(), SecurityUtils.currentUserNo(), req, key);
    }
}
