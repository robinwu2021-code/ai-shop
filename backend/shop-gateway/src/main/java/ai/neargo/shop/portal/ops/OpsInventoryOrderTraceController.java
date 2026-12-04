package ai.neargo.shop.portal.ops;

import ai.neargo.shop.auth.Perms;
import ai.neargo.shop.inventory.config.ConditionalOnInventoryConsole;
import ai.neargo.inventory.domain.service.InventoryOrderTraceService;
import ai.neargo.shop.invbridge.InventoryTraceSyncProjection;
import ai.neargo.shop.inventory.route.InventoryConsoleRoute;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Profile;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.ObjectMapper;

/**
 * Read-only operations view joining inventory facts with their platform outbox delivery state.
 *
 * <p>运营只有订单号、没有商家号：内嵌形态读本地（连发件箱送达状态）；远程形态（TDD-进销存独立服务与多业态 §2.31）
 * 读服务的系统级 {@code /system/reservations/{ref}/trace}（本系统所有账本），结构相同、{@code syncEvents} 为空。
 */
@Profile("ops")
@RestController
@ConditionalOnInventoryConsole
public class OpsInventoryOrderTraceController {
    /** 远程形态为空 */
    private final ObjectProvider<InventoryTraceSyncProjection> trace;
    private final InventoryConsoleRoute route;
    private final ObjectMapper json;

    public OpsInventoryOrderTraceController(ObjectProvider<InventoryTraceSyncProjection> trace,
                                            InventoryConsoleRoute route, ObjectMapper json) {
        this.trace = trace;
        this.route = route;
        this.json = json;
    }

    @PreAuthorize("@perm.can('" + Perms.INVENTORY_STOCK_READ + "')")
    @GetMapping("/ops/inventory/order-trace")
    public InventoryOrderTraceService.InventoryOrderTrace orderTrace(@RequestParam String orderNo) {
        if (route.remoteOnly()) {
            return json.treeToValue(route.viaSystem(c -> c.orderTraceAcross(orderNo)),
                    InventoryOrderTraceService.InventoryOrderTrace.class);
        }
        return trace.getObject().trace(orderNo);
    }
}
