package ai.neargo.shop.food.api.mp;

import ai.neargo.shop.auth.SecurityUtils;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.PageData;
import ai.neargo.shop.food.config.ConditionalOnFoodWebEnabled;
import ai.neargo.shop.food.config.FoodWebAutoConfiguration.PolicyEnabled;
import ai.neargo.shop.food.dto.BatchCommands;
import ai.neargo.shop.food.dto.CartAccess;
import ai.neargo.shop.food.dto.CustomerBatchVO;
import ai.neargo.shop.food.dto.DiningOrderBatchVO;
import ai.neargo.shop.food.service.DiningBatchQueryService;
import ai.neargo.shop.food.service.DiningOrderService;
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

/** Client supplies the displayed quote and source revision, never a payer identity or amount. */
@RestController
@Profile("api")
@ConditionalOnFoodWebEnabled
@Conditional(PolicyEnabled.class)
@Validated
public class MpOrderBatchController {
    private final DiningOrderService service;
    private final DiningBatchQueryService queries;
    public MpOrderBatchController(DiningOrderService service, DiningBatchQueryService queries) {
        this.service = service;
        this.queries = queries;
    }
    @PostMapping("/mp/x/food/batch/place")
    public DiningOrderBatchVO place(@Valid @RequestBody BatchCommands.CustomerPlace body,
            @RequestHeader("Idempotency-Key") @NotBlank @Size(max = 128) String key,
            @RequestHeader(value = "X-Food-Session", required = false) @Size(max = 128) String token,
            HttpServletRequest request) {
        parameters(request);
        return service.customerPlace(body.storeNo(), access(body.sessionNo(), token), body.order(), key);
    }

    @PostMapping("/mp/x/food/batch/get")
    public DiningOrderBatchVO get(@Valid @RequestBody BatchCommands.CustomerGet body,
            @RequestHeader(value = "X-Food-Session", required = false) @Size(max = 128) String token,
            HttpServletRequest request) {
        parameters(request);
        return service.customerGet(access(body.sessionNo(), token), body.batchNo());
    }

    /** 撤掉自己没付的先付堂食单：零售订单、结帐单、批次、限量一起收，购物车解锁。已付的拒，已撤的原样返回。 */
    @PostMapping("/mp/x/food/batch/cancel")
    public DiningOrderBatchVO cancel(@Valid @RequestBody BatchCommands.CustomerCancel body,
            HttpServletRequest request) {
        parameters(request);
        var access = access(null, null);
        if (access.buyerNo() == null) throw BizException.of(ErrorCode.FORBIDDEN);
        return service.customerCancel(access, body.batchNo());
    }

    /** 我的先付单：跨门店，新的在前。 */
    @PostMapping("/mp/x/food/batch/list-mine")
    public PageData<CustomerBatchVO> listMine(@Valid @RequestBody BatchCommands.CustomerList body,
            HttpServletRequest request) {
        parameters(request);
        var access = access(null, null);
        if (access.buyerNo() == null) throw BizException.of(ErrorCode.FORBIDDEN);
        return queries.listMine(access.buyerNo(), body.page() == null ? 1 : body.page(),
                body.size() == null ? 20 : body.size());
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
