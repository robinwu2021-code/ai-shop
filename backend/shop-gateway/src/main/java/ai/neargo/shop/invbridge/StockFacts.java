package ai.neargo.shop.invbridge;

import ai.neargo.inventory.api.InventoryException;
import ai.neargo.inventory.client.InventoryClient;
import ai.neargo.inventory.client.InventoryHostApi;
import ai.neargo.inventory.domain.service.InventoryAclService;
import ai.neargo.inventory.domain.service.InventoryAclService.StockAt;
import ai.neargo.shop.inventory.config.ConditionalOnInventoryConsole;
import ai.neargo.shop.inventory.embed.InventoryErrors;
import ai.neargo.shop.inventory.route.InventoryConsoleRoute;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 写回链取数（TDD-进销存独立服务与多业态 §2.29）：某店某几件货现在多少。
 *
 * <p>按商家的账在哪儿选实现（{@link InventoryConsoleRoute#remoteFor}，每次现查）：
 * 内嵌 = 本地 {@link InventoryAclService}；已翻到服务 / 远程形态 = 服务 {@code GET /stock-at}（AC-70，与内嵌同义）。
 * 写回链只读这里，商品域的 {@code StockSyncService} 不变。
 */
@Component
@ConditionalOnInventoryConsole
public class StockFacts {

    /** 一次 GET 带的物料数上限：500 个 SKU 编号拼进查询串会超过容器默认的 8 KB 请求头 */
    private static final int CHUNK = 100;

    private final InventoryConsoleRoute route;
    /** 远程形态为空 */
    private final ObjectProvider<InventoryAclService> acl;
    private final ObjectProvider<InventoryClient> client;
    /** {@code shop.inventory.remote-stock-sync.enabled}：账在服务上的商家能不能把服务的数写回商城线上可卖（远程 + INVENTORY 时可以打开，§2.30） */
    private final boolean remoteWriteback;

    @Autowired
    public StockFacts(InventoryConsoleRoute route, ObjectProvider<InventoryAclService> acl,
                      ObjectProvider<InventoryClient> client,
                      @Value("${shop.inventory.remote-stock-sync.enabled:false}") boolean remoteWriteback) {
        this.route = route;
        this.acl = acl;
        this.client = client;
        this.remoteWriteback = remoteWriteback;
    }

    StockFacts(InventoryConsoleRoute route, ObjectProvider<InventoryAclService> acl,
               ObjectProvider<InventoryClient> client) {
        this(route, acl, client, true);
    }

    /**
     * 这家商家能不能做写回（§2.29 AC-73）。账在本地恒可；账在服务上要开关打开。
     * <b>远程 + {@code stock-authority=INVENTORY} 时可以打开</b>（§2.30）：线上下单经服务预留，服务的可用数已减掉线上已卖。
     * 远程 + {@code PLATFORM} 时保持关闭 —— 线上扣的是商城自己的库存、不进服务，照服务的数写回会把线上可卖抬高而超卖。
     * 开关默认关，由部署决定；顺序是先切 INVENTORY、再开写回。
     */
    public boolean writebackAllowed(String entityNo) {
        return remoteWriteback || local(entityNo) != null;
    }

    /** 内嵌 ACL（只在内嵌形态调用：远程形态没有这个 bean，取不到即抛） */
    public InventoryAclService embedded() {
        return acl.getObject();
    }

    /** 这家商家的账在本地时返回内嵌 ACL，否则为空（只在内嵌才有的事实：单据行、库位、物料号） */
    public InventoryAclService local(String entityNo) {
        return route.remoteFor(entityNo) ? null : acl.getObject();
    }

    public StockAt stockAt(String entityNo, String storeNo, String skuNo) {
        InventoryAclService local = local(entityNo);
        return local != null ? local.stockAt(entityNo, storeNo, skuNo)
                : remote(entityNo, storeNo, List.of(skuNo)).get(skuNo);
    }

    public Map<String, StockAt> stockAtBatch(String entityNo, String storeNo, Collection<String> skuNos) {
        InventoryAclService local = local(entityNo);
        return local != null ? local.stockAtBatch(entityNo, storeNo, skuNos)
                : remote(entityNo, storeNo, List.copyOf(skuNos));
    }

    /**
     * 门店的出货库位。服务不对外给库位编号，远程为空 —— 于是共用货源校验（{@code requireExclusiveSource}）
     * 只在内嵌做；远程下服务的 {@code stock-at} 已按共用货源落到货源仓取数。
     */
    public String stockLocationOf(String entityNo, String storeNo) {
        InventoryAclService local = local(entityNo);
        return local == null ? null : local.stockLocationOf(entityNo, storeNo);
    }

    private Map<String, StockAt> remote(String entityNo, String storeNo, List<String> skuNos) {
        Map<String, StockAt> out = new LinkedHashMap<>();
        try {
            InventoryClient.Session s = client.getObject().owner(entityNo, null, "SYSTEM");
            for (int i = 0; i < skuNos.size(); i += CHUNK) {
                for (InventoryHostApi.StockAtRow r : s.stockAt(storeNo, skuNos.subList(i, Math.min(i + CHUNK, skuNos.size())))) {
                    out.put(r.itemRef(), toStockAt(r));
                }
            }
        } catch (InventoryException e) {
            throw InventoryErrors.toShop(e);
        }
        return out;
    }

    static StockAt toStockAt(InventoryHostApi.StockAtRow r) {
        return new StockAt(r.onHand(), r.reserved(), r.safety(), r.version());
    }
}
