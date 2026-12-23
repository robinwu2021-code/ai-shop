package ai.neargo.shop.food.api.ops;

import ai.neargo.shop.auth.Perms;
import ai.neargo.shop.auth.SecurityUtils;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.food.config.ConditionalOnFoodWebEnabled;
import ai.neargo.shop.food.dto.FoodStuckContracts.CloseReq;
import ai.neargo.shop.food.dto.FoodStuckContracts.PendingReq;
import ai.neargo.shop.food.dto.FoodStuckContracts.RetryReq;
import ai.neargo.shop.food.dto.FoodStuckContracts.StuckVO;
import ai.neargo.shop.food.service.FoodStuckOrderService;
import ai.neargo.shop.spi.platform.AuditLogPort;
import ai.neargo.shop.spi.user.StoreDirectoryPort;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Profile;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** 平台支援：看一家店卡住的单，人工重试或结束，每次都留平台审计（TDD-餐饮异常处理与补做收尾 §2.6）。 */
@RestController
@Profile("ops")
@ConditionalOnFoodWebEnabled
@Validated
public class OpsFoodStuckOrderController {
    private final ObjectProvider<FoodStuckOrderService> service;
    private final StoreDirectoryPort stores;
    private final ObjectProvider<AuditLogPort> audit;

    public OpsFoodStuckOrderController(ObjectProvider<FoodStuckOrderService> service, StoreDirectoryPort stores,
            ObjectProvider<AuditLogPort> audit) {
        this.service = service;
        this.stores = stores;
        this.audit = audit;
    }

    @PostMapping("/ops/x/food/support/pending")
    @PreAuthorize("@perm.can('" + Perms.MERCHANT_READ + "')")
    public List<StuckVO> pending(@Valid @RequestBody PendingReq req) {
        OpsStoreScope.require(stores, req.entityNo(), req.storeNo());
        return service().pending(req.entityNo(), req.storeNo());
    }

    @PostMapping("/ops/x/food/support/retry")
    @PreAuthorize("@perm.can('" + Perms.ORDER_MODIFY + "')")
    public StuckVO retry(@Valid @RequestBody RetryReq req) {
        OpsStoreScope.require(stores, req.entityNo(), req.storeNo());
        var result = service().retry(req.entityNo(), req.storeNo(), SecurityUtils.currentUserNo(), req.kind(),
                req.sourceNo());
        record("FOOD_SUPPORT_RETRY", req.sourceNo(), req.kind() + " → " + result.status(), false);
        return result;
    }

    @PostMapping("/ops/x/food/support/close")
    @PreAuthorize("@perm.can('" + Perms.ORDER_MODIFY + "')")
    public StuckVO close(@Valid @RequestBody CloseReq req) {
        OpsStoreScope.require(stores, req.entityNo(), req.storeNo());
        var result = service().close(req.entityNo(), req.storeNo(), SecurityUtils.currentUserNo(), req.kind(),
                req.sourceNo(), req.reason());
        record("FOOD_SUPPORT_CLOSE", req.sourceNo(), req.kind() + "：" + req.reason(), true);
        return result;
    }

    private void record(String action, String target, String detail, boolean critical) {
        audit.ifAvailable(log -> log.record(action, target, detail, critical));
    }

    private FoodStuckOrderService service() {
        var found = service.getIfAvailable();
        if (found == null) throw BizException.of(ErrorCode.RESOURCE_DEPENDENCY_UNAVAILABLE);
        return found;
    }
}
