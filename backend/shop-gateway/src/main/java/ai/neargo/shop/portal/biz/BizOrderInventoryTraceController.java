package ai.neargo.shop.portal.biz;

import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.auth.BizPerms;
import ai.neargo.shop.auth.SecurityUtils;
import ai.neargo.shop.inventory.config.ConditionalOnInventoryConsole;
import ai.neargo.inventory.domain.service.InventoryOrderTraceService;
import ai.neargo.shop.invbridge.InventoryTraceSyncProjection;
import ai.neargo.shop.inventory.route.InventoryConsoleRoute;
import ai.neargo.shop.trade.dto.OrderVO;
import ai.neargo.shop.trade.service.MerchantOrderService;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Profile;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.ObjectMapper;

/**
 * Merchant-safe read projection for the inventory chain attached to one authorized sub-order.
 *
 * <p>账在服务上的商家（已翻 / 远程形态，TDD-进销存独立服务与多业态 §2.31）读服务 {@code /reservations/{ref}/trace}，
 * 限这个商家的账、结构相同；服务那边没有商城的发件箱，{@code syncEvents} 为空。
 */
@Profile("api")
@RestController
@ConditionalOnInventoryConsole
public class BizOrderInventoryTraceController {
    private final MerchantOrderService orders;
    /** 远程形态为空 */
    private final ObjectProvider<InventoryTraceSyncProjection> inventory;
    private final InventoryConsoleRoute route;
    private final ObjectMapper json;

    public BizOrderInventoryTraceController(MerchantOrderService orders,
                                            ObjectProvider<InventoryTraceSyncProjection> inventory,
                                            InventoryConsoleRoute route, ObjectMapper json) {
        this.orders = orders;
        this.inventory = inventory;
        this.route = route;
        this.json = json;
    }

    @PreAuthorize("@perm.canBiz('" + BizPerms.ORDER_VIEW + "')")
    @GetMapping("/biz/order/{subOrderNo}/inventory-trace")
    public InventoryOrderTraceService.InventoryOrderTrace trace(@PathVariable String subOrderNo) {
        var context = BizContext.current();
        if (context.courierOnlyOrderView()) throw new org.springframework.security.access.AccessDeniedException("ORDER_VIEW_REQUIRED");
        String merchantNo = context.requireMerchantNo();
        OrderVO order = orders.detail(merchantNo, context.currentStoreNo(), subOrderNo);
        if (route.remoteFor(merchantNo)) {
            String actor = SecurityUtils.currentUserNoOrNull();
            return json.treeToValue(route.viaSystem(c -> c.owner(merchantNo, null, actor == null ? "SYSTEM" : actor)
                    .orderTrace(order.payOrderNo())), InventoryOrderTraceService.InventoryOrderTrace.class);
        }
        return inventory.getObject().trace(order.payOrderNo());
    }
}
