package ai.neargo.shop.food.api.mp;

import ai.neargo.shop.auth.SecurityUtils;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.food.config.ConditionalOnFoodWebEnabled;
import ai.neargo.shop.food.config.FoodWebAutoConfiguration.PolicyEnabled;
import ai.neargo.shop.food.dto.CartAccess;
import ai.neargo.shop.food.dto.CartCommands;
import ai.neargo.shop.food.dto.CartResultVO;
import ai.neargo.shop.food.dto.CartVersionVO;
import ai.neargo.shop.food.service.CheckCartService;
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

/** Consumer identity comes from login; anonymous QR credentials retain their original guest session. */
@RestController
@Profile("api")
@ConditionalOnFoodWebEnabled
@Conditional(PolicyEnabled.class)
@Validated
public class MpCartController {
    private final CheckCartService service;
    public MpCartController(CheckCartService service) { this.service = service; }
    @PostMapping("/mp/x/food/cart/get")
    public CartResultVO customerGetCart(@Valid @RequestBody CartCommands.CustomerGet req,
            @RequestHeader(value = "X-Food-Session", required = false) @Size(max = 128) String token,
            HttpServletRequest request) {
        parameters(request);
        return service.customerGetCart(req.cartNo(), access(req.sessionNo(), token));
    }

    @PostMapping("/mp/x/food/cart/create")
    public CartResultVO customerCreateCart(@Valid @RequestBody CartCommands.CustomerCreate req,
            @RequestHeader("Idempotency-Key") @NotBlank @Size(max = 128) String key,
            @RequestHeader(value = "X-Food-Session", required = false) @Size(max = 128) String token,
            HttpServletRequest request) {
        parameters(request);
        return service.customerCreateCart(req.storeNo(), access(req.cart().sessionNo(), token), req.cart(), key);
    }

    @PostMapping("/mp/x/food/cart/replace-line")
    public CartVersionVO customerReplaceLine(@Valid @RequestBody CartCommands.CustomerReplaceLine req,
            @RequestHeader("Idempotency-Key") @NotBlank @Size(max = 128) String key,
            @RequestHeader(value = "X-Food-Session", required = false) @Size(max = 128) String token,
            HttpServletRequest request) {
        parameters(request);
        return service.customerReplaceLine(req.cartNo(), req.sourceLineRef(), access(req.sessionNo(), token),
                req.change(), key);
    }

    @PostMapping("/mp/x/food/cart/archive-line")
    public CartVersionVO customerArchiveLine(@Valid @RequestBody CartCommands.CustomerArchiveLine req,
            @RequestHeader("Idempotency-Key") @NotBlank @Size(max = 128) String key,
            @RequestHeader(value = "X-Food-Session", required = false) @Size(max = 128) String token,
            HttpServletRequest request) {
        parameters(request);
        return service.customerArchiveLine(req.cartNo(), req.sourceLineRef(), access(req.sessionNo(), token),
                req.change(), key);
    }

    private static CartAccess access(String session, String token) {
        String buyer = SecurityUtils.currentUser().filter(u -> u.isConsumer()).map(u -> u.userNo()).orElse(null);
        return new CartAccess(session, token, buyer);
    }
    /** 参数都在请求体里；查询串里带任何东西（比如伪造的买家号）一律拒绝。 */
    private static void parameters(HttpServletRequest request) {
        if (!request.getParameterMap().isEmpty()) throw BizException.of(ErrorCode.BAD_REQUEST);
    }
}
