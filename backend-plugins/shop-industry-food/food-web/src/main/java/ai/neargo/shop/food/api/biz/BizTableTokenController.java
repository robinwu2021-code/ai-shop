package ai.neargo.shop.food.api.biz;

import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.auth.BizContextFilter;
import ai.neargo.shop.auth.BizPerms;
import ai.neargo.shop.auth.SecurityUtils;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.PageData;
import ai.neargo.shop.food.api.FoodRequestScopeValidator;
import ai.neargo.shop.food.config.ConditionalOnFoodWebEnabled;
import ai.neargo.shop.food.config.FoodWebAutoConfiguration.PolicyEnabled;
import ai.neargo.shop.food.dto.CartSessionGrantVO;
import ai.neargo.shop.food.dto.OperationResultVO;
import ai.neargo.shop.food.dto.SessionCommands;
import ai.neargo.shop.food.dto.SessionRejectionVO;
import ai.neargo.shop.food.dto.TableTokenVO;
import ai.neargo.shop.food.dto.WaitingSessionVO;
import ai.neargo.shop.food.service.DiningSessionService;
import ai.neargo.shop.spi.user.StoreDirectoryPort;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.List;
import org.springframework.context.annotation.Conditional;
import org.springframework.context.annotation.Profile;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/** Table configuration shares the platform store scope, trusted actor and original permission. */
@RestController
@Profile("api")
@ConditionalOnFoodWebEnabled
@Conditional(PolicyEnabled.class)
@Validated
public class BizTableTokenController {
    private final DiningSessionService service;
    private final StoreDirectoryPort stores;
    private final FoodRequestScopeValidator scope;
    /** 顾客扫码打开的 H5 页；空表示没配置，应答里就不带网址 */
    private final String tablePage;
    public BizTableTokenController(DiningSessionService service, StoreDirectoryPort stores,
            FoodRequestScopeValidator scope, String tablePage) {
        this.tablePage=tablePage;
        this.service=service;
        this.stores=stores;
        this.scope=scope;
    }

    @PostMapping("/biz/x/food/table-token/rotate")
    @PreAuthorize("@perm.canBiz('" + BizPerms.STORE + "')")
    public TableTokenVO rotateTableToken(@Valid @RequestBody SessionCommands.TableTokenRotate req,
            @RequestHeader("Idempotency-Key") @NotBlank @Size(max=128) String key, HttpServletRequest request) {
        var context=requireStore(BizContext.current().currentStoreNo(),request);
        return service.rotateTableToken(context.merchantNo(),context.currentStoreNo(),req.tableNo(),
                SecurityUtils.currentUserNo(),req.token(),key).withUrl(tablePage);
    }
    @PostMapping("/biz/x/food/table-token/revoke")
    @PreAuthorize("@perm.canBiz('" + BizPerms.STORE + "')")
    public OperationResultVO revokeTableToken(@Valid @RequestBody SessionCommands.TableTokenRevoke req,
            @RequestHeader("Idempotency-Key") @NotBlank @Size(max=128) String key, HttpServletRequest request) {
        var context=requireStore(BizContext.current().currentStoreNo(),request);
        return service.revokeTableToken(context.merchantNo(),context.currentStoreNo(),req.tableNo(),
                SecurityUtils.currentUserNo(),req.change(),key);
    }

    /** 店员确认入桌：把扫过码的会话挂到预点单上。 */
    @PostMapping("/biz/x/food/session/authorize")
    @PreAuthorize("@perm.canBiz('" + BizPerms.VERIFY + "')")
    public CartSessionGrantVO authorizeSession(@Valid @RequestBody SessionCommands.Authorize req,
            @RequestHeader("Idempotency-Key") @NotBlank @Size(max=128) String key, HttpServletRequest request) {
        var context=requireStore(BizContext.current().currentStoreNo(),request);
        return service.authorizeSession(context.merchantNo(),context.currentStoreNo(),req.checkNo(),
                SecurityUtils.currentUserNo(),req.grant(),key);
    }

    /** 谁扫了桌码在等放行；会话号与版本用于确认或拒绝。 */
    @PostMapping("/biz/x/food/session/waiting/list")
    @PreAuthorize("@perm.canBiz('" + BizPerms.ORDER_VIEW + "')")
    public PageData<WaitingSessionVO> waitingSessions(@Valid @RequestBody SessionCommands.WaitingList req,
            HttpServletRequest request) {
        var context=requireStore(BizContext.current().currentStoreNo(),request);
        return service.waitingSessions(context.merchantNo(),context.currentStoreNo(),req);
    }

    /** 店员拒绝入桌：这次扫码作废，顾客要重新扫。 */
    @PostMapping("/biz/x/food/session/reject")
    @PreAuthorize("@perm.canBiz('" + BizPerms.VERIFY + "')")
    public SessionRejectionVO rejectSession(@Valid @RequestBody SessionCommands.Reject req,
            @RequestHeader("Idempotency-Key") @NotBlank @Size(max=128) String key, HttpServletRequest request) {
        var context=requireStore(BizContext.current().currentStoreNo(),request);
        return service.rejectSession(context.merchantNo(),context.currentStoreNo(),SecurityUtils.currentUserNo(),
                req,key);
    }

    private BizContext requireStore(String storeNo, HttpServletRequest request) {
        BizContext context = BizContext.current();
        // Check path/header before directory lookup as well as against the directory's actual owner.
        scope.requireStoreTarget(context.merchantNo(), context.currentStoreNo(), context.merchantNo(), storeNo,
                request.getHeader(BizContextFilter.STORE_HEADER), context.storeNos());
        var card = stores.cards(List.of(storeNo)).get(storeNo);
        if (card == null) throw BizException.of(ErrorCode.NOT_FOUND);
        scope.requireStoreTarget(context.merchantNo(), context.currentStoreNo(), card.entityNo(), card.storeNo(),
                request.getHeader(BizContextFilter.STORE_HEADER), context.storeNos());
        return context;
    }
}
