package ai.neargo.shop.portal.pub;

import ai.neargo.shop.auth.RequestMetaContext;
import ai.neargo.shop.common.ApiResult;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.Messages;
import ai.neargo.shop.common.ratelimit.RateLimiter;
import ai.neargo.shop.common.ratelimit.RateRule;
import ai.neargo.shop.paybridge.StandeeOrderService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.Duration;
import org.springframework.context.annotation.Profile;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * 立牌付款建单（订单领域第 4 期）：near-pay 付款页在同一个域名下请求，没有登录，按 IP 和按码限流。
 * 付款页按 HTTP 状态区分「码失效」（404）和「单已结束」（410），所以这里发真状态码。
 */
@Profile("api")
@RestController
public class StandeeOrderController {

    /** 店里的顾客常在同一个 Wi-Fi 后面，按 IP 的上限不能太小 */
    static final RateRule PER_IP = RateRule.of("standee-order-ip", Duration.ofMinutes(1), 30);
    static final RateRule PER_CODE = RateRule.of("standee-order-code", Duration.ofMinutes(1), 120);

    private final StandeeOrderService standees;
    private final RateLimiter limiter;

    public StandeeOrderController(StandeeOrderService standees, RateLimiter limiter) {
        this.standees = standees;
        this.limiter = limiter;
    }

    /** @param requestNo 付款页生成，同一次付款重试不变 */
    public record OrderReq(@NotNull Long amountMinor, @NotNull @Pattern(regexp = "[A-Za-z0-9_-]{8,64}") String requestNo,
                           @Size(max = 100) String note) {
    }

    public record CodeOrderReq(@NotNull @Pattern(regexp = "[A-Za-z0-9_-]{1,128}") String code,
                               @NotNull Long amountMinor,
                               @NotNull @Pattern(regexp = "[A-Za-z0-9_-]{8,64}") String requestNo,
                               @Size(max = 100) String note) {
    }

    /** 新版 H5 将立牌码放进请求体。两种入口共用相同的限流与幂等范围。 */
    @PostMapping("/public/standee/order")
    public ResponseEntity<StandeeOrderService.Issued> orderByCode(@Valid @RequestBody CodeOrderReq req,
                                                                  HttpServletRequest http) {
        return order(req.code(), new OrderReq(req.amountMinor(), req.requestNo(), req.note()), http);
    }

    @PostMapping("/public/standee/{code}/orders")
    public ResponseEntity<StandeeOrderService.Issued> order(@PathVariable String code, @Valid @RequestBody OrderReq req,
                                                            HttpServletRequest http) {
        var meta = RequestMetaContext.current();
        String ip = meta == null ? http.getRemoteAddr() : meta.ip();
        if (!limiter.tryAcquire("standee:ip:" + ip, PER_IP).allowed()
                || !limiter.tryAcquire("standee:code:" + code, PER_CODE).allowed()) {
            throw BizException.of(ErrorCode.TOO_MANY_REQUESTS);
        }
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(standees.order(code, http.getServerName(), req.amountMinor(), req.requestNo(), req.note()));
    }

    @ExceptionHandler(BizException.class)
    ResponseEntity<ApiResult<Void>> rejected(BizException e) {
        int status = switch (e.errorCode()) {
            case NOT_FOUND -> 404;
            case PAY_CHECKOUT_EXPIRED -> 410;
            case TOO_MANY_REQUESTS -> 429;
            default -> 400;
        };
        return ResponseEntity.status(status)
                .body(ApiResult.error(e.errorCode().code(), Messages.get(e.errorCode().msgKey(), e.args())));
    }
}
