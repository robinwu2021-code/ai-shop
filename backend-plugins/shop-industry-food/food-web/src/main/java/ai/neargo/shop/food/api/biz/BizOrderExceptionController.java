package ai.neargo.shop.food.api.biz;

import ai.neargo.shop.auth.BizPerms;
import ai.neargo.shop.auth.SecurityUtils;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.PageData;
import ai.neargo.shop.food.api.FoodBizStoreScope;
import ai.neargo.shop.food.api.FoodRequestScopeValidator;
import ai.neargo.shop.food.config.ConditionalOnFoodWebEnabled;
import ai.neargo.shop.food.config.FoodWebAutoConfiguration.PolicyEnabled;
import ai.neargo.shop.food.dto.OrderExceptionContracts.ExceptionVO;
import ai.neargo.shop.food.dto.OrderExceptionContracts.HandleReq;
import ai.neargo.shop.food.dto.OrderExceptionContracts.ListReq;
import ai.neargo.shop.food.service.OrderExceptionService;
import ai.neargo.shop.spi.user.StoreDirectoryPort;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Conditional;
import org.springframework.context.annotation.Profile;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * 点单异常：没进厨房的批次、缺货停做却没退成钱的菜（TDD-餐饮异常处理与补做收尾 §2.6）。
 * 门店取自登录上下文。只在嵌入部署有实现，独立部署回依赖不可用。
 */
@RestController
@Profile("api")
@ConditionalOnFoodWebEnabled
@Conditional(PolicyEnabled.class)
@Validated
public class BizOrderExceptionController {
    private final ObjectProvider<OrderExceptionService> exceptions;
    private final FoodBizStoreScope scope;

    public BizOrderExceptionController(ObjectProvider<OrderExceptionService> exceptions, StoreDirectoryPort stores,
            FoodRequestScopeValidator validator) {
        this.exceptions = exceptions;
        this.scope = new FoodBizStoreScope(stores, validator);
    }

    @PostMapping("/biz/x/food/order-exception/list")
    @PreAuthorize("@perm.canBiz('" + BizPerms.ORDER_VIEW + "')")
    public PageData<ExceptionVO> list(@Valid @RequestBody ListReq req, HttpServletRequest request) {
        var c = scope.current(request);
        return service().list(c.merchantNo(), c.currentStoreNo(), req);
    }

    /** 权限与建退菜相同：其中一种处理就是建退菜。 */
    @PostMapping("/biz/x/food/order-exception/resolve")
    @PreAuthorize("@perm.canAnyBiz('" + BizPerms.AFTERSALE + "','" + BizPerms.VERIFY + "')")
    public ExceptionVO handle(@Valid @RequestBody HandleReq req, HttpServletRequest request) {
        var c = scope.current(request);
        return service().handle(c.merchantNo(), c.currentStoreNo(), SecurityUtils.currentUserNo(), req);
    }

    private OrderExceptionService service() {
        var service = exceptions.getIfAvailable();
        if (service == null) throw BizException.of(ErrorCode.RESOURCE_DEPENDENCY_UNAVAILABLE);
        return service;
    }
}
