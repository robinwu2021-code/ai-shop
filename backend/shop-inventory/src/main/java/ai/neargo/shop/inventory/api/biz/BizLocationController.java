package ai.neargo.shop.inventory.api.biz;

import ai.neargo.shop.inventory.config.ConditionalOnInventoryService;
import ai.neargo.shop.auth.BizPerms;
import ai.neargo.inventory.api.console.InventoryVOs;
import org.springframework.context.annotation.Profile;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDateTime;
import java.util.List;
import ai.neargo.shop.inventory.integration.InventoryGateway;
import static ai.neargo.inventory.client.InventoryConsole.params;

/**
 * 商家端 · 库位与仓（s09）。
 *
 * <p>读用 {@code biz:stock}，**建仓与改发货源用 {@code biz:store:admin}** ——
 * 建仓是门店级配置，与「改库存」是两拨人。
 */
@Profile("api")
@ConditionalOnInventoryService
@RestController
public class BizLocationController {

    /** 库存服务调用入口：转给服务的 /console，返回结构相同（TDD §2.36） */
    private final InventoryGateway route;

    public BizLocationController(InventoryGateway route) {
        this.route = route;
    }

    @PreAuthorize("@perm.canBiz('" + BizPerms.STOCK + "')")
    @GetMapping("/biz/inventory/locations")
    public List<LocationVO> list() {
        return route.console(c -> c.get("/locations", params(), new tools.jackson.core.type.TypeReference<List<LocationVO>>() { }));
    }

    @PreAuthorize("@perm.canBiz('" + BizPerms.STORE_ADMIN + "')")
    @PostMapping("/biz/inventory/locations")
    public InventoryVOs.DocNoVO createWarehouse(@RequestBody WarehouseReq req) {
        return route.console(c -> c.post("/locations", req, InventoryVOs.DocNoVO.class));
    }

    /** 设发货源。**链式指向在 Service 里被拦住** —— 环与「货从哪出」都从那里起。 */
    @PreAuthorize("@perm.canBiz('" + BizPerms.STORE_ADMIN + "')")
    @PutMapping("/biz/inventory/locations/{id}/source")
    public void setSource(@PathVariable String id, @RequestBody SourceReq req) {
        route.consoleRun(c -> c.put("/locations/" + id + "/source", req));
    }

    public record WarehouseReq(String name) {
    }

    public record SourceReq(String sourceLocationId) {
    }

    /** 库位（服务 {@code GET /console/locations} 的原样结构，字段与服务端库位一致） */
    public record LocationVO(Long id, String locationId, String ownerId, String name, String kind, String externalRef,
                             String sourceLocationId, Integer isDefault, String status, String regionRef,
                             LocalDateTime disabledAt, String holderRef, LocalDateTime createdAt, String createdBy,
                             LocalDateTime updatedAt, String updatedBy) {
    }

}
