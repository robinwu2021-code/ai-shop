package ai.neargo.shop.portal.biz;

import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.auth.BizPerms;
import ai.neargo.shop.inventory.config.ConditionalOnInventoryService;
import ai.neargo.shop.inventory.integration.InventoryGateway;
import ai.neargo.shop.trade.dto.OrderVO;
import ai.neargo.shop.trade.service.MerchantOrderService;
import org.springframework.context.annotation.Profile;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

/**
 * Merchant-safe read projection for the inventory chain attached to one authorized sub-order.
 *
 * <p>读库存服务 {@code /reservations/{ref}/trace}（TDD-进销存独立服务与多业态 §2.31、§2.36），限这个商家的账，
 * 服务返回的结构原样转给端上；服务那边没有商城的发件箱，{@code syncEvents} 为空。
 */
@Profile("api")
@RestController
@ConditionalOnInventoryService
public class BizOrderInventoryTraceController {
    private final MerchantOrderService orders;
    /** 远程形态为空 */
    private final InventoryGateway route;

    public BizOrderInventoryTraceController(MerchantOrderService orders, InventoryGateway route) {
        this.orders = orders;
        this.route = route;
    }

    @PreAuthorize("@perm.canBiz('" + BizPerms.ORDER_VIEW + "')")
    @GetMapping("/biz/order/{subOrderNo}/inventory-trace")
    public JsonNode trace(@PathVariable String subOrderNo) {
        var context = BizContext.current();
        if (context.courierOnlyOrderView()) throw new org.springframework.security.access.AccessDeniedException("ORDER_VIEW_REQUIRED");
        String merchantNo = context.requireMerchantNo();
        OrderVO order = orders.detail(merchantNo, context.currentStoreNo(), subOrderNo);
        // 服务返回的轨迹原样转给端上（结构由服务 §2.31 定义）
        return route.owner(merchantNo, InventoryGateway.currentActor(), s -> s.orderTrace(order.payOrderNo()));
    }
}
