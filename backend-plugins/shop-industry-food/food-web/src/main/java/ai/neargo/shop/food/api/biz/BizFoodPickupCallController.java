package ai.neargo.shop.food.api.biz;

import ai.neargo.shop.auth.BizPerms;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.food.api.FoodBizStoreScope;
import ai.neargo.shop.food.api.FoodRequestScopeValidator;
import ai.neargo.shop.food.config.ConditionalOnFoodWebEnabled;
import ai.neargo.shop.food.config.FoodWebAutoConfiguration.PolicyEnabled;
import ai.neargo.shop.food.dto.BatchCommands;
import ai.neargo.shop.food.dto.PickupCallVO;
import ai.neargo.shop.food.service.FoodPickupCallService;
import ai.neargo.shop.spi.user.StoreDirectoryPort;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Conditional;
import org.springframework.context.annotation.Profile;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/**
 * 店员叫外带顾客来取（TDD-餐饮外带叫号与播报改用收件箱）。门店取自登录上下文。
 * 只有嵌入部署有收件箱；独立部署没有实现，回依赖不可用。
 */
@RestController
@Profile("api")
@ConditionalOnFoodWebEnabled
@Conditional(PolicyEnabled.class)
@Validated
public class BizFoodPickupCallController {
    private final ObjectProvider<FoodPickupCallService> calls;
    private final FoodBizStoreScope scope;

    public BizFoodPickupCallController(ObjectProvider<FoodPickupCallService> calls, StoreDirectoryPort stores,
            FoodRequestScopeValidator validator) {
        this.calls = calls;
        this.scope = new FoodBizStoreScope(stores, validator);
    }

    @PostMapping("/biz/x/food/batch/pickup-call/send")
    @PreAuthorize("@perm.canBiz('" + BizPerms.RECEIVE + "')")
    public PickupCallVO call(@Valid @RequestBody BatchCommands.Get req,
            @RequestHeader("Idempotency-Key") @NotBlank @Size(max = 128) String key, HttpServletRequest request) {
        var service = calls.getIfAvailable();
        if (service == null) throw BizException.of(ErrorCode.RESOURCE_DEPENDENCY_UNAVAILABLE);
        var c = scope.current(request);
        return service.call(c.merchantNo(), c.currentStoreNo(), req.batchNo(), key);
    }
}
