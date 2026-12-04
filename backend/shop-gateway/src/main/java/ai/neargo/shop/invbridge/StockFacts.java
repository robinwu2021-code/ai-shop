package ai.neargo.shop.invbridge;

import ai.neargo.inventory.client.InventoryHostApi;
import ai.neargo.shop.inventory.config.ConditionalOnInventoryService;
import ai.neargo.shop.inventory.integration.InventoryGateway;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 写回链取数（TDD-进销存独立服务与多业态 §2.29、§2.36）：某店某几件货现在多少，读库存服务 {@code GET /stock-at}（AC-70）。
 * 写回链只读这里，商品域的 {@code StockSyncService} 不变。
 */
@Component
@ConditionalOnInventoryService
public class StockFacts {

    /** 一次 GET 带的物料数上限：500 个 SKU 编号拼进查询串会超过容器默认的 8 KB 请求头 */
    private static final int CHUNK = 100;

    private final InventoryGateway inventory;
    /** {@code shop.inventory.remote-stock-sync.enabled}：能不能把服务的数写回商城线上可卖（{@code stock-authority=INVENTORY} 时可以打开，§2.30） */
    private final boolean writeback;

    @Autowired
    public StockFacts(InventoryGateway inventory,
                      @Value("${shop.inventory.remote-stock-sync.enabled:false}") boolean writeback) {
        this.inventory = inventory;
        this.writeback = writeback;
    }

    /** 测试用：写回打开 */
    StockFacts(InventoryGateway inventory) {
        this(inventory, true);
    }

    /**
     * 这家商家能不能做写回（§2.29 AC-73）：要开关打开。
     * <b>{@code stock-authority=INVENTORY} 时可以打开</b>（§2.30）：线上下单经服务预留，服务的可用数已减掉线上已卖。
     * {@code PLATFORM} 时保持关闭 —— 线上扣的是商城自己的库存、不进服务，照服务的数写回会把线上可卖抬高而超卖。
     * 开关默认关，由部署决定；顺序是先切 INVENTORY、再开写回。
     */
    public boolean writebackAllowed(String entityNo) {
        return writeback;
    }

    /** 查不到业主或物料返回 {@code null}（进销存里没有这件货） */
    public StockAt stockAt(String entityNo, String storeNo, String skuNo) {
        return stockAtBatch(entityNo, storeNo, List.of(skuNo)).get(skuNo);
    }

    public Map<String, StockAt> stockAtBatch(String entityNo, String storeNo, Collection<String> skuNos) {
        List<String> all = List.copyOf(skuNos);
        Map<String, StockAt> out = new LinkedHashMap<>();
        inventory.ownerRun(entityNo, InventoryGateway.SYSTEM_ACTOR, s -> {
            for (int i = 0; i < all.size(); i += CHUNK) {
                for (InventoryHostApi.StockAtRow r : s.stockAt(storeNo, all.subList(i, Math.min(i + CHUNK, all.size())))) {
                    out.put(r.itemRef(), toStockAt(r));
                }
            }
        });
        return out;
    }

    /**
     * 门店的出货库位。服务不对外给库位编号，恒为空 —— 于是共用货源校验（{@code requireExclusiveSource}）放行；
     * 服务的 {@code stock-at} 已按共用货源落到货源仓取数。服务补上库位编号后在这里接入，校验随之恢复。
     */
    public String stockLocationOf(String entityNo, String storeNo) {
        return null;
    }

    static StockAt toStockAt(InventoryHostApi.StockAtRow r) {
        return new StockAt(r.onHand(), r.reserved(), r.safety(), r.version());
    }

    /** 某店某 SKU 在出货库位上的数（服务 {@code stock-at} 的一行） */
    public record StockAt(int onHand, int reserved, int safety, long version) {
        public StockAt(int onHand, int reserved, int safety) {
            this(onHand, reserved, safety, 0);
        }

        /** 可用 = 实存 − 占用 − 安全库存，不小于 0 */
        public int available() {
            return Math.max(0, onHand - reserved - safety);
        }
    }
}
