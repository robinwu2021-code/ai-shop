package ai.neargo.shop.invbridge.port;

import ai.neargo.inventory.client.InventoryClient;
import ai.neargo.inventory.client.InventoryStockApi;
import ai.neargo.shop.inventory.config.ConditionalOnInventoryService;
import java.util.List;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * 新 SKU 的初始库存：物料在服务上建好之后落一张盘点单（TDD-新商家库存开账与商品补投 §2.4）。
 * 只在库存以服务为准时存在；以平台为准时初始库存已在建商品时写进门店库存。
 */
@Component
@ConditionalOnInventoryService
@ConditionalOnProperty(prefix = "shop.inventory", name = "stock-authority", havingValue = "INVENTORY")
public class NewSkuStock {

    private static final String ACTOR = "SYSTEM:goods";

    private final InventoryClient client;
    private final StoreLocations locations;

    public NewSkuStock(InventoryClient client, StoreLocations locations) {
        this.client = client;
        this.locations = locations;
    }

    /**
     * 这件货在这家店已经有过库存往来就不设：事件会重投，可能是上一次其实设成了，也可能晚于商家自己盘的那一次。
     * 失败原样抛出，由发件箱重投。
     */
    public void seed(String entityNo, String skuNo, String storeNo, int qty) {
        locations.ensure(entityNo, storeNo, ACTOR);
        boolean moved = client.owner(entityNo, null, ACTOR).stockAt(storeNo, List.of(skuNo)).stream()
                .anyMatch(row -> row.version() > 0);
        if (moved) {
            return;
        }
        client.reservations().setOnHand(entityNo, ACTOR,
                new InventoryStockApi.OnHand(null, skuNo, null, storeNo, qty, "OTHER", "GOODS_PAGE"));
    }
}
