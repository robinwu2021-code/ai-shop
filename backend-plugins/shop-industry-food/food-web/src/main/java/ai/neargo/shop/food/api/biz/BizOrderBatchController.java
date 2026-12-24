package ai.neargo.shop.food.api.biz;

import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.auth.BizPerms;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.food.dto.BatchCommands;
import ai.neargo.shop.auth.SecurityUtils;
import ai.neargo.shop.food.api.FoodBizStoreScope;
import ai.neargo.shop.food.api.FoodRequestScopeValidator;
import ai.neargo.shop.food.config.ConditionalOnFoodWebEnabled;
import ai.neargo.shop.food.config.FoodWebAutoConfiguration.PolicyEnabled;
import ai.neargo.shop.food.dto.DiningOrderBatchVO;
import ai.neargo.shop.food.dto.CreateStaffDiningOrderReq;
import ai.neargo.shop.food.dto.DiningPlaceAuthority;
import ai.neargo.shop.spi.merchant.StaffOperatorPort;
import jakarta.validation.Valid;
import java.util.function.Supplier;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import ai.neargo.shop.food.service.DiningOrderService;
import ai.neargo.shop.spi.user.StoreDirectoryPort;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.context.annotation.Conditional;
import org.springframework.context.annotation.Profile;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/** Original current-store scope remains mandatory for every staff read. */
@RestController
@Profile("api")
@ConditionalOnFoodWebEnabled
@Conditional(PolicyEnabled.class)
@Validated
public class BizOrderBatchController {
    private final DiningOrderService service;
    private final FoodBizStoreScope scope;
    private final Supplier<StaffOperatorPort> operators;
    public BizOrderBatchController(DiningOrderService service, StoreDirectoryPort stores,
            FoodRequestScopeValidator validator, Supplier<StaffOperatorPort> operators) {
        this.service = service; this.scope = new FoodBizStoreScope(stores, validator); this.operators = operators;
    }

    /** 报价里有没有人工折扣，要到服务里读了报价才知道；这里只说清操作人能不能给 */
    private DiningPlaceAuthority authority(BizContext context, String grantNo) {
        if (context.can(BizPerms.ORDER_REPRICE))
            return DiningPlaceAuthority.reprice(GrantRequesters.staffNoOrNull(context, operators));
        return grantNo == null ? DiningPlaceAuthority.NONE
                : new DiningPlaceAuthority(false, grantNo, GrantRequesters.staffNo(context, operators));
    }

    /**
     * Staff scope comes from the current authenticated store; the body cannot choose an employee.
     * 报价带了人工折扣时：有改价权限的直接下；没有的要带店长授权单 {@code grantNo}，否则回 70006。
     */
    @PostMapping("/biz/x/food/batch/place")
    @PreAuthorize("@perm.canBiz('" + BizPerms.VERIFY + "')")
    public DiningOrderBatchVO place(@Valid @RequestBody BatchCommands.Place body,
            @RequestHeader("Idempotency-Key") @NotBlank @Size(max = 128) String key,
            HttpServletRequest request) {
        var context = scope.body(body.storeNo(), request);
        return service.staffPlace(context.merchantNo(), context.currentStoreNo(), SecurityUtils.currentUserNo(),
                body.order(), key, authority(context, body.grantNo()));
    }

    /** 旧路径：Pocket 还在调，换完后删。 */
    @Deprecated
    @PostMapping("/biz/x/food/stores/{storeNo}/batches")
    @PreAuthorize("@perm.canBiz('" + BizPerms.VERIFY + "')")
    public DiningOrderBatchVO placeByPath(@PathVariable @NotBlank @Size(max = 32) String storeNo,
            @Valid @RequestBody CreateStaffDiningOrderReq body,
            @RequestHeader("Idempotency-Key") @NotBlank @Size(max = 128) String key,
            HttpServletRequest request) {
        var context = scope.path(storeNo, request);
        return service.staffPlace(context.merchantNo(), storeNo, SecurityUtils.currentUserNo(), body, key,
                authority(context, null));
    }
    /** The server records staff intent and preserves unknown results until the original owner resolves them. */
    @PostMapping("/biz/x/food/batch/cancel")
    @PreAuthorize("@perm.canBiz('" + BizPerms.VERIFY + "')")
    public DiningOrderBatchVO cancel(@Valid @RequestBody BatchCommands.Cancel body,
            @RequestHeader("Idempotency-Key") @NotBlank @Size(max = 128) String key,
            HttpServletRequest request) {
        if (!request.getParameterMap().isEmpty()) throw BizException.of(ErrorCode.BAD_REQUEST);
        var context = scope.current(request);
        return service.staffCancel(context.merchantNo(), context.currentStoreNo(), SecurityUtils.currentUserNo(),
                body.batchNo(), body.change(), key);
    }

    @PostMapping("/biz/x/food/batch/get")
    @PreAuthorize("@perm.canBiz('" + BizPerms.ORDER_VIEW + "')")
    public DiningOrderBatchVO get(@Valid @RequestBody BatchCommands.Get body, HttpServletRequest request) {
        return getByPath(body.batchNo(), request);
    }

    /** 旧路径：Pocket 还在调，换完后删。 */
    @Deprecated
    @GetMapping("/biz/x/food/batches/{batchNo}")
    @PreAuthorize("@perm.canBiz('" + BizPerms.ORDER_VIEW + "')")
    public DiningOrderBatchVO getByPath(@PathVariable @NotBlank @Size(max = 32) String batchNo,
            HttpServletRequest request) {
        var context = scope.current(request);
        return service.staffGet(context.merchantNo(), context.currentStoreNo(), SecurityUtils.currentUserNo(), batchNo);
    }
}
