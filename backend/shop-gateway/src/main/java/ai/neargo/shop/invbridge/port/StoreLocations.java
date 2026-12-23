package ai.neargo.shop.invbridge.port;

import ai.neargo.inventory.client.InventoryReservationClient;
import ai.neargo.shop.inventory.config.ConditionalOnInventoryService;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 门店在库存服务上的库位。占库存、改库存、按 SKU 查物料这几个接口遇到没有库位的门店一律拒（服务不认得门店号，不敢替人建），
 * 只有后台查询会顺带建。门店是真是假商城知道，所以由商城在用到之前先查一次库存概况，把库位建出来。
 *
 * <p>建过就一直在，每个进程每家门店只查一次。
 */
@Component
@ConditionalOnInventoryService
public class StoreLocations {

    private final InventoryReservationClient client;
    private final Set<String> ready = ConcurrentHashMap.newKeySet();

    public StoreLocations(InventoryReservationClient client) {
        this.client = client;
    }

    /** 门店号为空 = 商家默认库位，服务自己会建。失败原样抛 {@code InventoryException}，由调用处翻译 */
    void ensure(String entityNo, String storeNo, String actor) {
        if (storeNo == null || storeNo.isBlank()) {
            return;
        }
        String key = entityNo + "|" + storeNo;
        if (!ready.contains(key)) {
            client.console(entityNo, actor).get("/stock/summary", Map.of("storeRef", storeNo), JsonNode.class);
            ready.add(key);
        }
    }
}
