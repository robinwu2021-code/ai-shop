package ai.neargo.shop.food.api.mp;

import ai.neargo.shop.auth.SecurityUtils;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.food.api.stream.FoodTableStreamTransport;
import ai.neargo.shop.food.config.ConditionalOnFoodWebEnabled;
import ai.neargo.shop.food.config.FoodWebAutoConfiguration.PolicyEnabled;
import ai.neargo.shop.food.dto.CartAccess;
import ai.neargo.shop.food.dto.TableBillVO;
import ai.neargo.shop.food.dto.TableContracts.SessionReq;
import ai.neargo.shop.food.dto.TableContracts.TableViewVO;
import ai.neargo.shop.food.service.FoodTableViewService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import org.springframework.context.annotation.Conditional;
import org.springframework.context.annotation.Profile;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * 顾客的桌面（TDD-餐饮点餐事件与旁路 P3）：推送连接只推「来刷新」，收到后拉桌面摘要，再按需拉车、批次、结帐单。
 *
 * <p>推送连接也用 POST：要带会话凭证头，浏览器原生的 {@code EventSource} 带不了头，前端本来就得用 fetch 流
 * 或小程序的分块请求来接，这两种都能发 POST，合餐饮「POST 加固定路径」的约定。
 */
@RestController
@Profile("api")
@ConditionalOnFoodWebEnabled
@Conditional(PolicyEnabled.class)
@Validated
public class MpTableController {
    private final FoodTableViewService views;
    private final FoodTableStreamTransport streams;

    public MpTableController(FoodTableViewService views, FoodTableStreamTransport streams) {
        this.views = views;
        this.streams = streams;
    }

    @PostMapping("/mp/x/food/table/view")
    public TableViewVO view(@Valid @RequestBody SessionReq req,
            @RequestHeader(value = "X-Food-Session", required = false) @Size(max = 128) String token,
            HttpServletRequest request) {
        parameters(request);
        return views.customerView(access(req.sessionNo(), token));
    }

    /** 先吃后付的整桌帐单（TDD-餐饮整桌帐单）：金额与店员结帐一致，收款前是预估。 */
    @PostMapping("/mp/x/food/table/bill/get")
    public TableBillVO bill(@Valid @RequestBody SessionReq req,
            @RequestHeader(value = "X-Food-Session", required = false) @Size(max = 128) String token,
            HttpServletRequest request) {
        parameters(request);
        return views.customerBill(access(req.sessionNo(), token));
    }

    @PostMapping(value = "/mp/x/food/table/stream", produces = "text/event-stream")
    public SseEmitter stream(@Valid @RequestBody SessionReq req,
            @RequestHeader(value = "X-Food-Session", required = false) @Size(max = 128) String token,
            HttpServletRequest request) {
        parameters(request);
        return streams.customer(access(req.sessionNo(), token));
    }

    private static CartAccess access(String session, String token) {
        String buyer = SecurityUtils.currentUser().filter(u -> u.isConsumer()).map(u -> u.userNo()).orElse(null);
        return new CartAccess(session, token, buyer);
    }

    /** 参数都在请求体里；查询串里带任何东西一律拒绝。 */
    private static void parameters(HttpServletRequest request) {
        if (!request.getParameterMap().isEmpty()) throw BizException.of(ErrorCode.BAD_REQUEST);
    }
}
