package ai.neargo.shop.inventory.api.biz;

import ai.neargo.shop.auth.BizPerms;
import ai.neargo.shop.inventory.config.ConditionalOnInventoryService;

import org.springframework.context.annotation.Profile;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import ai.neargo.shop.inventory.integration.InventoryGateway;
import static ai.neargo.inventory.client.InventoryConsole.params;

@RestController
@Profile("api")
@ConditionalOnInventoryService
public class BizInventoryValuationController {

    /** 库存服务调用入口：转给服务的 /console，返回结构相同（TDD §2.36） */
    private final InventoryGateway route;

    public BizInventoryValuationController(InventoryGateway route) {
        this.route = route;
    }

    @GetMapping("/biz/inventory/items/{item}/valuation")
    @PreAuthorize("@perm.canBiz('" + BizPerms.STOCK + "')")
    public ValuationPolicy get(@PathVariable String item) {
        return route.console(c -> c.get("/items/" + item + "/valuation", params(), ValuationPolicy.class));
    }

    @PostMapping("/biz/inventory/items/{item}/valuation")
    @PreAuthorize("@perm.canBiz('" + BizPerms.STOCK + "')")
    public ValuationPolicy configure(
            @PathVariable String item,
            @RequestBody ValuationPolicy req,
            @RequestHeader("Idempotency-Key") String key) {
        return route.console(c -> c.post("/items/" + item + "/valuation", params("key", key), req,
                ValuationPolicy.class));
    }

    /** 物料估值策略（服务 {@code /console/items/{item}/valuation} 的原样结构） */
    public record ValuationPolicy(long version, String currency, String costMethod, Long unitCostMinor,
                                  boolean batchTracked) {
    }
}
