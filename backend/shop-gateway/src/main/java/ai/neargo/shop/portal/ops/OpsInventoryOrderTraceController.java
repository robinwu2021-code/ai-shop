package ai.neargo.shop.portal.ops;

import ai.neargo.shop.auth.Perms;
import ai.neargo.shop.inventory.config.ConditionalOnInventoryService;
import ai.neargo.shop.inventory.integration.InventoryGateway;
import org.springframework.context.annotation.Profile;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

/**
 * Read-only operations view joining inventory facts with their platform outbox delivery state.
 *
 * <p>运营只有订单号、没有商家号：读库存服务的系统级 {@code /system/reservations/{ref}/trace}
 * （本系统所有账本，TDD-进销存独立服务与多业态 §2.31、§2.36），结构原样转出、{@code syncEvents} 为空。
 */
@Profile("ops")
@RestController
@ConditionalOnInventoryService
public class OpsInventoryOrderTraceController {
    /** 远程形态为空 */
    private final InventoryGateway route;

    public OpsInventoryOrderTraceController(InventoryGateway route) {
        this.route = route;
    }

    @PreAuthorize("@perm.can('" + Perms.INVENTORY_STOCK_READ + "')")
    @GetMapping("/ops/inventory/order-trace")
    public JsonNode orderTrace(@RequestParam String orderNo) {
        return route.system(c -> c.orderTraceAcross(orderNo));
    }
}
