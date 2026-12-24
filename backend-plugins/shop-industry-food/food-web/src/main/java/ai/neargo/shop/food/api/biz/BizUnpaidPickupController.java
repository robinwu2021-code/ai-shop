package ai.neargo.shop.food.api.biz;

import ai.neargo.shop.auth.SecurityUtils;
import ai.neargo.shop.auth.BizPerms;
import ai.neargo.shop.common.PageData;
import ai.neargo.shop.food.config.ConditionalOnFoodWebEnabled;
import ai.neargo.shop.food.api.FoodBizStoreScope;
import ai.neargo.shop.food.dto.BatchCommands;
import ai.neargo.shop.food.dto.UnpaidPickupVO;
import ai.neargo.shop.food.service.UnpaidPickupService;
import ai.neargo.shop.food.api.FoodRequestScopeValidator;
import ai.neargo.shop.food.config.FoodWebAutoConfiguration.PolicyEnabled;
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

/** 店员后付外带里没收到钱的：查、作废（TDD-餐饮店员代下外带先付后付 §2.1）。 */
@RestController
@Profile("api")
@ConditionalOnFoodWebEnabled
@Conditional(PolicyEnabled.class)
@Validated
public class BizUnpaidPickupController {
    private final UnpaidPickupService service;
    private final FoodBizStoreScope scope;

    public BizUnpaidPickupController(UnpaidPickupService service, StoreDirectoryPort stores,
            FoodRequestScopeValidator validator) {
        this.service = service;
        this.scope = new FoodBizStoreScope(stores, validator);
    }

    @PostMapping("/biz/x/food/batch/unpaid-pickup/list")
    @PreAuthorize("@perm.canBiz('" + BizPerms.ORDER_VIEW + "')")
    public PageData<UnpaidPickupVO> list(@Valid @RequestBody BatchCommands.UnpaidPickups req,
            HttpServletRequest request) {
        var context = scope.body(req.storeNo(), request);
        return service.list(context.merchantNo(), context.currentStoreNo(), SecurityUtils.currentUserNo(),
                req.page() == null ? 1 : req.page(), req.size() == null ? 20 : req.size());
    }

    @PostMapping("/biz/x/food/batch/unpaid-pickup/cancel")
    @PreAuthorize("@perm.canBiz('" + BizPerms.AFTERSALE + "')")
    public UnpaidPickupVO.Cancelled cancel(@Valid @RequestBody BatchCommands.CancelUnpaidPickup req,
            @RequestHeader("Idempotency-Key") @NotBlank @Size(max = 128) String key, HttpServletRequest request) {
        var context = scope.current(request);
        return service.cancel(context.merchantNo(), context.currentStoreNo(), SecurityUtils.currentUserNo(),
                req.batchNo(), req.version(), req.reason(), key);
    }
}
