package ai.neargo.shop.food.api.biz;

import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.auth.BizPerms;
import ai.neargo.shop.auth.SecurityUtils;
import ai.neargo.shop.food.api.FoodBizStoreScope;
import ai.neargo.shop.food.api.FoodRequestScopeValidator;
import ai.neargo.shop.food.config.ConditionalOnFoodWebEnabled;
import ai.neargo.shop.food.config.FoodWebAutoConfiguration.PolicyEnabled;
import ai.neargo.shop.food.dto.GetPolicyQuery;
import ai.neargo.shop.food.dto.OperationVO;
import ai.neargo.shop.food.dto.PolicyCommands;
import ai.neargo.shop.food.dto.StoreOperationPolicyResultVO;
import ai.neargo.shop.food.service.StoreOperationService;
import ai.neargo.shop.spi.user.StoreDirectoryPort;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.context.annotation.Conditional;
import org.springframework.context.annotation.Profile;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/** User scope is resolved by the platform; public parameters never define the merchant identity. */
@RestController
@Profile("api")
@ConditionalOnFoodWebEnabled
@Conditional(PolicyEnabled.class)
@Validated
public class BizStoreOperationPolicyController {
    private final StoreOperationService service;
    private final FoodBizStoreScope scope;

    public BizStoreOperationPolicyController(StoreOperationService service, StoreDirectoryPort stores,
            FoodRequestScopeValidator scope) {
        this.service = service; this.scope = new FoodBizStoreScope(stores, scope);
    }

    /** Returns configuration even while closed; reading policy is not acceptance of a dining order. */
    @PostMapping("/biz/x/food/store-policy/get")
    @PreAuthorize("@perm.canAnyBiz('" + BizPerms.STORE + "','" + BizPerms.ORDER_VIEW + "')")
    public StoreOperationPolicyResultVO getPolicy(@Valid @RequestBody PolicyCommands.Get req,
            HttpServletRequest request) {
        String storeNo = store(req.storeNo());
        BizContext context = scope.settings(storeNo, request);
        return service.getPolicy(context.merchantNo(), storeNo, new GetPolicyQuery(null));
    }

    /** 旧路径：Pocket 还在调，换完后删。 */
    @Deprecated
    @GetMapping("/biz/x/food/stores/{storeNo}/policy")
    @PreAuthorize("@perm.canAnyBiz('" + BizPerms.STORE + "','" + BizPerms.ORDER_VIEW + "')")
    public StoreOperationPolicyResultVO getPolicyByPath(@PathVariable("storeNo") @NotBlank @Size(max = 32) String storeNo,
            @Valid @ModelAttribute GetPolicyQuery query, HttpServletRequest request) {
        BizContext context = scope.settings(storeNo, request);
        return service.getPolicy(context.merchantNo(), storeNo, query);
    }

    /** Publishes under the platform actor and original client key; no caller-defined identity is accepted. */
    @PostMapping("/biz/x/food/store-policy/create")
    @PreAuthorize("@perm.canBiz('" + BizPerms.STORE + "')")
    public OperationVO createPolicy(@Valid @RequestBody PolicyCommands.Create req,
            @RequestHeader("Idempotency-Key") @NotBlank @Size(max = 128) String key, HttpServletRequest request) {
        String storeNo = store(req.storeNo());
        BizContext context = scope.settings(storeNo, request);
        return service.createPolicy(context.merchantNo(), storeNo, SecurityUtils.currentUserNo(), req.policy(), key);
    }

    /** 请求体没带门店就是当前门店。 */
    private static String store(String storeNo) {
        return storeNo == null || storeNo.isBlank() ? BizContext.current().currentStoreNo() : storeNo;
    }
}
