package ai.neargo.shop.food.api.biz;

import ai.neargo.shop.auth.BizPerms;
import ai.neargo.shop.food.api.FoodBizStoreScope;
import ai.neargo.shop.food.api.FoodRequestScopeValidator;
import ai.neargo.shop.food.api.stream.FoodTableStreamTransport;
import ai.neargo.shop.food.config.ConditionalOnFoodWebEnabled;
import ai.neargo.shop.food.config.FoodWebAutoConfiguration.PolicyEnabled;
import ai.neargo.shop.spi.user.StoreDirectoryPort;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.context.annotation.Conditional;
import org.springframework.context.annotation.Profile;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * POS 的桌面推送（TDD-餐饮点餐事件与旁路 P3）：本店所有桌的变化，信号里带预点单与桌，POS 自己决定刷哪张桌。
 * 门店取自登录上下文，不收参数；用 POST 与顾客端一致（前端用 fetch 流接）。
 */
@RestController
@Profile("api")
@ConditionalOnFoodWebEnabled
@Conditional(PolicyEnabled.class)
@Validated
public class BizCheckStreamController {
    private final FoodTableStreamTransport streams;
    private final FoodBizStoreScope scope;

    public BizCheckStreamController(FoodTableStreamTransport streams, StoreDirectoryPort stores,
            FoodRequestScopeValidator validator) {
        this.streams = streams;
        this.scope = new FoodBizStoreScope(stores, validator);
    }

    @PostMapping(value = "/biz/x/food/check/stream", produces = "text/event-stream")
    @PreAuthorize("@perm.canBiz('" + BizPerms.ORDER_VIEW + "')")
    public SseEmitter stream(HttpServletRequest request) {
        var context = scope.current(request);
        return streams.store(context.merchantNo(), context.currentStoreNo());
    }
}
