package ai.neargo.shop.food.api.biz;

import ai.neargo.shop.auth.BizPerms;
import ai.neargo.shop.auth.SecurityUtils;
import ai.neargo.shop.food.api.FoodBizStoreScope;
import ai.neargo.shop.food.api.FoodRequestScopeValidator;
import ai.neargo.shop.food.config.ConditionalOnFoodWebEnabled;
import ai.neargo.shop.food.config.FoodWebAutoConfiguration.PolicyEnabled;
import ai.neargo.shop.food.dto.CheckTenderVO;
import ai.neargo.shop.food.dto.CollectTenderReq;
import ai.neargo.shop.food.dto.TenderReceiptVO;
import ai.neargo.shop.food.service.DiningTenderService;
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
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/** Whole-check in-person settlement: viewing the total is read-only, collecting needs the core receive permission. */
@RestController
@Profile("api")
@ConditionalOnFoodWebEnabled
@Conditional(PolicyEnabled.class)
@Validated
public class BizTenderController {
    private final DiningTenderService service;
    private final FoodBizStoreScope scope;

    public BizTenderController(DiningTenderService service, StoreDirectoryPort stores, FoodRequestScopeValidator validator) {
        this.service = service;
        this.scope = new FoodBizStoreScope(stores, validator);
    }

    @GetMapping("/biz/x/food/checks/{checkNo}/tender")
    @PreAuthorize("@perm.canBiz('" + BizPerms.ORDER_VIEW + "')")
    public CheckTenderVO tender(@PathVariable @NotBlank @Size(max = 32) String checkNo, HttpServletRequest request) {
        var context = scope.current(request);
        return service.staffTender(context.merchantNo(), context.currentStoreNo(), SecurityUtils.currentUserNo(), checkNo);
    }

    @PostMapping("/biz/x/food/checks/{checkNo}/orders/{orderNo}:collect")
    @PreAuthorize("@perm.canBiz('" + BizPerms.RECEIVE + "')")
    public TenderReceiptVO collect(@PathVariable @NotBlank @Size(max = 32) String checkNo,
            @PathVariable @NotBlank @Size(max = 32) String orderNo, @Valid @RequestBody CollectTenderReq body,
            @RequestHeader("Idempotency-Key") @NotBlank @Size(max = 128) String key, HttpServletRequest request) {
        var context = scope.current(request);
        return service.staffCollect(context.merchantNo(), context.currentStoreNo(), SecurityUtils.currentUserNo(),
                checkNo, orderNo, body, key);
    }
}
