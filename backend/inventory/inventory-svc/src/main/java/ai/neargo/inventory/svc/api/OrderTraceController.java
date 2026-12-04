package ai.neargo.inventory.svc.api;

import ai.neargo.inventory.domain.service.InventoryOrderTraceService;
import ai.neargo.inventory.domain.service.InventoryOrderTraceService.InventoryOrderTrace;
import ai.neargo.inventory.guard.InventoryRequestContext;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/**
 * 按订单号（预留单号）查库存轨迹（TDD-进销存独立服务与多业态 §2.31 AC-31.1 / AC-31.2）：预留 → 行 → 出库流水 → 退货收货，
 * 结构与商城内嵌 {@code InventoryOrderTraceService} 逐字段相同。只读，不要求预留能力包（没有预留就是空轨迹）。
 */
@RestController
public class OrderTraceController {

    private final InventoryOrderTraceService traces;

    public OrderTraceController(InventoryOrderTraceService traces) {
        this.traces = traces;
    }

    /** 一本账上这张单的轨迹（商家后台：商城先判过这张单是这个商家的） */
    @GetMapping("/api/inventory/v1/reservations/{ref}/trace")
    public InventoryOrderTrace trace(@PathVariable String ref) {
        return traces.trace(ref, InventoryRequestContext.caller().ownerId(), null);
    }

    /** 系统级：本调用系统所有账本上这张单的轨迹（运营端只有订单号） */
    @GetMapping("/api/inventory/v1/system/reservations/{ref}/trace")
    public InventoryOrderTrace traceAcross(@PathVariable String ref) {
        return traces.trace(ref, null, InventoryRequestContext.caller().systemCode());
    }
}
