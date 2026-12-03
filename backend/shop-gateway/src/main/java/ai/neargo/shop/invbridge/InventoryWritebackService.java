package ai.neargo.shop.invbridge;

import ai.neargo.shop.inventory.config.ConditionalOnInventoryConsole;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.inventory.domain.service.InventoryAclService;
import ai.neargo.shop.spi.product.InventoryProductPort;
import ai.neargo.shop.product.service.InvManagedService;
import ai.neargo.shop.product.service.StockSyncService;
import ai.neargo.shop.spi.user.MerchantQueryPort;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Objects;

/**
 * 进销存 → 商城写回的编排（TDD-商品纳入进销存开关 §6 / §18.3）。
 *
 * <p>商品域（{@link StockSyncService}）管规则与改商城，进销存（{@link InventoryAclService}）管实存与占用，
 * 两边只在这里碰头。三个入口共用 {@link #syncOne}：单据过账、规则变更、每晚兜底 / 期初对齐。
 *
 * <h2>为什么要「等追平」</h2>
 * 线上下单是商城先锁、几秒后镜像才把占用记到进销存（{@code INV_MIRROR_RESERVE}）。这几秒里
 * 进销存的可用多算了一件，按它写回会把刚锁掉的那件又放出来 —— 超卖。所以这个 SKU 还有没投完的
 * RESERVE / ADJUST 镜像未确认成功时<b>抛出去让投递器稍后重投</b>。COMMIT / RELEASE / RESTORE 没追平只会让线上少放，不等。
 *
 * <p>远程形态（TDD-进销存独立服务与多业态 §2.29）：取数经 {@link StockFacts} 走服务；单据过账由
 * {@link InventoryFeedPullJob} 拉事件流进 {@link #onFeedDocument}。没有镜像，送达守卫不装（线上锁在商城自己的库存端口）。
 */
@Service
@ConditionalOnInventoryConsole
public class InventoryWritebackService {

    private static final Logger log = LoggerFactory.getLogger(InventoryWritebackService.class);
    private static final String OPERATOR = "STOCK_SYNC";

    private final StockSyncService stockSync;
    private final InvManagedService invManaged;
    private final InventoryProductPort products;
    private final StockFacts facts;
    private final MerchantQueryPort merchants;
    /** 内嵌才有（镜像送达守卫）；远程形态为空 */
    private final ObjectProvider<InventoryDeliveryGuard> deliveryGuard;
    private final StockReconcileService reconcile;

    public InventoryWritebackService(StockSyncService stockSync, InvManagedService invManaged,
                                     InventoryProductPort products,
                                     StockFacts facts, MerchantQueryPort merchants,
                                     ObjectProvider<InventoryDeliveryGuard> deliveryGuard,
                                     StockReconcileService reconcile) {
        this.stockSync = stockSync;
        this.invManaged = invManaged;
        this.products = products;
        this.facts = facts;
        this.merchants = merchants;
        this.deliveryGuard = deliveryGuard;
        this.reconcile = reconcile;
    }

    /** 镜像还没追平：抛给投递器，按它的退避稍后重投 */
    public static class MirrorNotCaughtUp extends RuntimeException {
        public MirrorNotCaughtUp(String skuNo) {
            super("镜像未追平，稍后重试：skuNo=" + skuNo);
        }
    }

    /**
     * 一张单据过账后（内嵌）：它动到的每个（门店, SKU）各算一次。门店按「出货库位 = 这一行的库位」认。
     * 只有内嵌的过账消费者调它 —— 单据行在本地库里。
     */
    public int onDocumentPosted(String docNo) {
        InventoryAclService acl = facts.embedded();
        int n = 0;
        for (InventoryAclService.PostedLine line : acl.postedLines(docNo)) {
            for (String storeNo : merchants.storeNos(line.entityNo())) {
                if (!stockSync.enabled(storeNo)
                        || !Objects.equals(acl.stockLocationOf(line.entityNo(), storeNo), line.locationId())) {
                    continue;
                }
                if (syncOne(line.entityNo(), storeNo, line.skuNo(), docNo) != null) {
                    n++;
                }
            }
        }
        return n;
    }

    /**
     * 服务事件流里的一张过账单（远程，§2.29 AC-71）：事件不带库位，本主体开了同步的每家店、事件里的每个 SKU 各算一次。
     * 多算的店只是按当前数重算一遍，结果不变；{@code sourceRef} = 事件号，重拉同一事件由写回明细去重。
     * 服务不可用等异常原样抛出，由拉取作业停下、不确认。
     */
    public int onFeedDocument(String entityNo, String eventId, Collection<String> skuNos) {
        int n = 0;
        for (String storeNo : merchants.storeNos(entityNo)) {
            if (!stockSync.enabled(storeNo)) {
                continue;
            }
            for (String skuNo : skuNos) {
                if (syncOne(entityNo, storeNo, skuNo, eventId) != null) {
                    n++;
                }
            }
        }
        return n;
    }

    /** 整店重算（期初对齐、每晚兜底）：本主体接入进销存的每个 SKU 一次 */
    public List<StockSyncService.Result> syncStore(String entityNo, String storeNo, String sourceRef,
                                                   boolean requireEnabled) {
        List<StockSyncService.Result> out = new ArrayList<>();
        if (requireEnabled && !stockSync.enabled(storeNo) || !facts.writebackAllowed(entityNo)) {
            return out;
        }
        List<String> goodsNos = products.managedGoods(entityNo).stream().map(InventoryProductPort.GoodsFact::goodsNo).toList();
        for (InventoryProductPort.SkuFact s : products.skusOfGoods(goodsNos)) {
            StockSyncService.Result r = syncOne(entityNo, storeNo, s.skuNo(), sourceRef, false);
            if (r != null) {
                out.add(r);
            }
        }
        return out;
    }

    /** 规则变了：受影响的这几件商品在这家店各算一次 */
    public void syncGoods(String entityNo, String storeNo, Collection<String> goodsNos, String sourceRef) {
        if (!stockSync.enabled(storeNo)) {
            return;
        }
        for (InventoryProductPort.SkuFact s : products.skusOfGoods(goodsNos)) {
            syncOne(entityNo, storeNo, s.skuNo(), sourceRef);
        }
    }

    /**
     * 店主当场定线上额度（§8 的「改库存」）：线上可卖 = min(额度, 可用)，实存不动。
     *
     * <p>不走 {@link #syncGoods} —— 写回对手动规则只压不抬，刚存下的额度要是比现在的可卖大，
     * 走那条路一个数都不会动（存 4 → 线上仍是 10）。这里按店主说的数写。
     *
     * @return 写成了返回 true；这件货在进销存里没有账则 false
     */
    public boolean quotaOne(String entityNo, String storeNo, String skuNo, int qty, String sourceRef) {
        if (!facts.writebackAllowed(entityNo) || invManaged.managedSkus(List.of(skuNo)).isEmpty()) {
            return false;
        }
        requireExclusiveSource(entityNo, storeNo);
        if (mirrorPending(skuNo)) {
            throw new MirrorNotCaughtUp(skuNo);
        }
        InventoryAclService.StockAt st = facts.stockAt(entityNo, storeNo, skuNo);
        if (st == null) {
            return false;
        }
        StockSyncService.Result r =
                stockSync.applyQuota(entityNo, storeNo, skuNo, qty, st.available(), sourceRef, OPERATOR);
        if (r.skipped() != null) {
            log.info("[stock-quota] 跳过 store={} sku={} src={} 原因={}", storeNo, skuNo, sourceRef, r.skipped());
            return false;
        }
        return true;
    }

    StockSyncService.Result syncOne(String entityNo, String storeNo, String skuNo, String sourceRef) {
        return syncOne(entityNo, storeNo, skuNo, sourceRef, true);
    }

    /**
     * @return 没写（门店没开 / 不接入 / 进销存里没有这件货）返回 {@code null}
     */
    StockSyncService.Result syncOne(String entityNo, String storeNo, String skuNo, String sourceRef,
                                    boolean requireEnabled) {
        StockSyncService.Result r = reconcile.sync(entityNo, storeNo, skuNo, sourceRef, requireEnabled, "AUTO_SYNC");
        if (r != null && r.skipped() != null && !"DONE_BEFORE".equals(r.skipped())) {
            log.info("[stock-sync] 跳过 store={} sku={} src={} 原因={}", storeNo, skuNo, sourceRef, r.skipped());
        }
        return r;
    }

    /**
     * Shared pools require a shared reservation boundary, not independent copies of the same quota.
     * 远程下服务不给库位编号（{@link StockFacts#stockLocationOf} 为空），这道校验只在内嵌生效。
     */
    public void requireExclusiveSource(String entityNo, String storeNo) {
        String source = facts.stockLocationOf(entityNo, storeNo);
        if (source == null) return;
        for (String other : merchants.storeNos(entityNo)) {
            if (!Objects.equals(storeNo, other) && Objects.equals(source, facts.stockLocationOf(entityNo, other))) {
                throw BizException.of(ErrorCode.STOCK_SHARED_SOURCE, storeNo, other);
            }
        }
    }

    /** 同时支持旧事件状态与统一 outbox 的 inventory-mirror 投递状态。 */
    boolean mirrorPending(String skuNo) {
        InventoryDeliveryGuard guard = deliveryGuard.getIfAvailable();
        return guard != null && guard.blocked(skuNo);
    }
}
