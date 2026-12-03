package ai.neargo.inventory.svc.api;

import ai.neargo.inventory.domain.service.HostStockFactsService;
import ai.neargo.inventory.domain.service.HostStockFactsService.StockAtRow;
import ai.neargo.inventory.guard.InventoryRequestContext;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** 按门店问几件货现在多少（TDD-进销存独立服务与多业态 §2.29 AC-70）：宿主写线上可售额度用。 */
@RestController
public class StockAtController {

    private final HostStockFactsService facts;

    public StockAtController(HostStockFactsService facts) {
        this.facts = facts;
    }

    @GetMapping("/api/inventory/v1/stock-at")
    public List<StockAtRow> stockAt(@RequestParam(required = false) String storeRef,
                                    @RequestParam List<String> itemRefs) {
        return facts.stockAt(InventoryRequestContext.principal().ownerId(), storeRef, itemRefs);
    }
}
