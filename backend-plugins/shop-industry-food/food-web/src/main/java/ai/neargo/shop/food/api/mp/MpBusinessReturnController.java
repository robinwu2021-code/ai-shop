package ai.neargo.shop.food.api.mp;

import ai.neargo.shop.auth.SecurityUtils;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.food.config.ConditionalOnFoodWebEnabled;
import ai.neargo.shop.food.config.FoodWebAutoConfiguration.PolicyEnabled;
import ai.neargo.shop.food.dto.BusinessReturnContracts.CustomerApplyReq;
import ai.neargo.shop.food.dto.BusinessReturnContracts.CustomerReturnReq;
import ai.neargo.shop.food.dto.BusinessReturnContracts.CustomerReturnVO;
import ai.neargo.shop.food.dto.CartAccess;
import ai.neargo.shop.food.service.BusinessReturnService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.context.annotation.Conditional;
import org.springframework.context.annotation.Profile;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/** 顾客凭扫码会话申请退自己桌的菜：只登记申请，批准与退款由店员做。不登录也能用；查询串里带任何东西一律拒绝。 */
@RestController
@Profile("api")
@ConditionalOnFoodWebEnabled
@Conditional(PolicyEnabled.class)
@Validated
public class MpBusinessReturnController {
    private final BusinessReturnService service;

    public MpBusinessReturnController(BusinessReturnService service) {
        this.service = service;
    }

    @PostMapping("/mp/x/food/return/apply")
    public CustomerReturnVO apply(@Valid @RequestBody CustomerApplyReq body,
            @RequestHeader("Idempotency-Key") @NotBlank @Size(max = 128) String key,
            @RequestHeader(value = "X-Food-Session", required = false) @Size(max = 128) String token,
            HttpServletRequest request) {
        return service.customerApply(access(body.sessionNo(), token, request), body, key);
    }

    @PostMapping("/mp/x/food/return/get")
    public CustomerReturnVO get(@Valid @RequestBody CustomerReturnReq body,
            @RequestHeader(value = "X-Food-Session", required = false) @Size(max = 128) String token,
            HttpServletRequest request) {
        return service.customerGet(access(body.sessionNo(), token, request), body.returnNo());
    }

    /** 店里还没处理前可以撤 */
    @PostMapping("/mp/x/food/return/cancel")
    public CustomerReturnVO cancel(@Valid @RequestBody CustomerReturnReq body,
            @RequestHeader("Idempotency-Key") @NotBlank @Size(max = 128) String key,
            @RequestHeader(value = "X-Food-Session", required = false) @Size(max = 128) String token,
            HttpServletRequest request) {
        return service.customerCancel(access(body.sessionNo(), token, request), body.returnNo(), key);
    }

    private static CartAccess access(String session, String token, HttpServletRequest request) {
        if (!request.getParameterMap().isEmpty()) throw BizException.of(ErrorCode.BAD_REQUEST);
        String buyer = SecurityUtils.currentUser().filter(u -> u.isConsumer()).map(u -> u.userNo()).orElse(null);
        return new CartAccess(session, token, buyer);
    }
}
