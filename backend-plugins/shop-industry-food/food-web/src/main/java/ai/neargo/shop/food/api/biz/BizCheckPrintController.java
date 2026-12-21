package ai.neargo.shop.food.api.biz;

import ai.neargo.shop.auth.BizPerms;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.food.api.FoodBizStoreScope;
import ai.neargo.shop.food.api.FoodRequestScopeValidator;
import ai.neargo.shop.food.config.ConditionalOnFoodWebEnabled;
import ai.neargo.shop.food.config.FoodWebAutoConfiguration.PolicyEnabled;
import ai.neargo.shop.food.dto.CheckCommands;
import ai.neargo.shop.food.dto.PrintFactVO;
import ai.neargo.shop.food.service.FoodPrintService;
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
 * 预结单（TDD-餐饮点餐事件与旁路 P2a）：冻结这桌正在收款的结帐单，回单据号；出纸由前端拿单据号调打印中心的打印请求
 * （{@code POST /biz/print/requests}，场景 PRE_BILL），补印走打印中心的补印。权限沿用打印中心的「提交打印」。
 * 打印中心没开或独立部署时没有实现，回「打印不可用」。
 */
@RestController
@Profile("api")
@ConditionalOnFoodWebEnabled
@Conditional(PolicyEnabled.class)
@Validated
public class BizCheckPrintController {
    private final ObjectProvider<FoodPrintService> prints;
    private final FoodBizStoreScope scope;

    public BizCheckPrintController(ObjectProvider<FoodPrintService> prints, StoreDirectoryPort stores,
            FoodRequestScopeValidator validator) {
        this.prints = prints;
        this.scope = new FoodBizStoreScope(stores, validator);
    }

    @PostMapping("/biz/x/food/check/print")
    @PreAuthorize("@perm.canBiz('" + BizPerms.PRINT_SUBMIT + "')")
    public PrintFactVO preBill(@Valid @RequestBody CheckCommands.Get req, HttpServletRequest request) {
        var service = prints.getIfAvailable();
        if (service == null) throw BizException.of(ErrorCode.PRINT_UNAVAILABLE);
        var context = scope.current(request);
        return service.preBill(context.merchantNo(), context.currentStoreNo(), req.checkNo());
    }
}
