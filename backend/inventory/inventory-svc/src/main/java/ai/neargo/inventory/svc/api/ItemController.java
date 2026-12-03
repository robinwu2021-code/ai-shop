package ai.neargo.inventory.svc.api;

import ai.neargo.inventory.domain.entity.InvItem;
import ai.neargo.inventory.domain.service.Caller;
import ai.neargo.inventory.domain.service.CommandService;
import ai.neargo.inventory.domain.service.HostCatalogService;
import ai.neargo.inventory.domain.service.HostCatalogService.ItemSpec;
import ai.neargo.inventory.domain.service.HostItemStateService;
import ai.neargo.inventory.guard.InventoryRequestContext;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** 物料：宿主按自己的物料号推送（TDD §2.6、§2.13）。 */
@RestController
public class ItemController {

    static final String UPSERT = "item.upsert";
    static final String STATE = "item.state";

    private final HostCatalogService catalog;
    private final HostItemStateService states;
    private final CommandService commands;

    public ItemController(HostCatalogService catalog, HostItemStateService states, CommandService commands) {
        this.catalog = catalog;
        this.states = states;
        this.commands = commands;
    }

    @PutMapping("/api/inventory/v1/items/by-ref/{externalRef}")
    public Upserted upsert(@PathVariable String externalRef, @RequestBody ItemSpec spec) {
        Caller caller = InventoryRequestContext.caller();
        return commands.execute(caller, UPSERT, new Request(externalRef, spec), Upserted.class,
                () -> new Upserted(catalog.upsert(caller, externalRef, spec)));
    }

    /** 在售 / 退役 / 启停 / 空则归档（§2.28）：物料不存在回 found=false，不报错 */
    @PostMapping("/api/inventory/v1/items/by-ref/{externalRef}/state")
    public HostItemStateService.Result state(@PathVariable String externalRef, @RequestBody StateReq req) {
        Caller caller = InventoryRequestContext.caller();
        return commands.execute(caller, STATE, new StateCommand(externalRef, req), HostItemStateService.Result.class,
                () -> states.apply(caller.ownerId(), externalRef, req.action(), req.succeededBy()));
    }

    @GetMapping("/api/inventory/v1/items")
    public List<Item> list() {
        return catalog.list(InventoryRequestContext.principal().ownerId()).stream().map(Item::of).toList();
    }

    record Request(String externalRef, ItemSpec spec) {
    }

    public record StateReq(HostItemStateService.Action action, String succeededBy) {
    }

    record StateCommand(String externalRef, StateReq req) {
    }

    public record Upserted(String itemId) {
    }

    public record Item(String itemId, String externalRef, String name, String baseUom, String trackingMode,
                       String gatePolicy, String gateRefType, String attributes, String status) {
        static Item of(InvItem i) {
            return new Item(i.getItemId(), i.getExternalRef(), i.getName(), i.getBaseUom(), i.getTrackingMode(),
                    i.getGatePolicy(), i.getGateRefType(), i.getAttributes(), i.getStatus());
        }
    }
}
