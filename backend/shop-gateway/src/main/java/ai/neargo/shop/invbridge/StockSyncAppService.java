package ai.neargo.shop.invbridge;

import ai.neargo.shop.product.policy.SellRules;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.inventory.config.ConditionalOnInventoryService;
import ai.neargo.shop.store.entity.PrdGoods;
import ai.neargo.shop.store.entity.PrdSellableRule;
import ai.neargo.shop.store.entity.PrdSku;
import ai.neargo.shop.product.legacy.PrdStoreStockSync;
import ai.neargo.shop.product.service.InvManagedService;
import ai.neargo.shop.product.service.StockSyncService;
import ai.neargo.shop.spi.user.MerchantQueryPort;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 门店库存同步：开关、期初对齐、线上可售规则（TDD-商品纳入进销存开关 §4 / §7 / §18.4–18.5）。
 * 控制器只管鉴权与参数，这里是业务。
 *
 * <p>远程形态（TDD-进销存独立服务与多业态 §2.29 AC-73）：取数经 {@link StockFacts} 走服务；
 * 「以商城为准」要在本地开盘点改实存，只在账在本地时可用，远程回 403。
 */
@Service
@ConditionalOnInventoryService
public class StockSyncAppService {

    private final StockSyncService stockSync;
    private final InvManagedService invManaged;
    private final StockFacts facts;
    private final MerchantQueryPort merchants;
    private final InventoryWritebackService writeback;

    public StockSyncAppService(StockSyncService stockSync, InvManagedService invManaged, StockFacts facts, MerchantQueryPort merchants,
                               InventoryWritebackService writeback) {
        this.stockSync = stockSync;
        this.invManaged = invManaged;
        this.facts = facts;
        this.merchants = merchants;
        this.writeback = writeback;
    }

    /** 门店必须是这个主体的 —— 路径里的门店号是端上传的，不信 */
    public void requireStore(String entityNo, String storeNo) {
        if (storeNo == null || !merchants.storeNos(entityNo).contains(storeNo)) {
            throw BizException.of(ErrorCode.NOT_FOUND);
        }
    }

    // ------------------------------------------------------------------ 状态与开关

    /**
     * @param state NOT_ALIGNED 还没做期初对齐 / ALIGNED 已对齐未开启 / SYNCING 同步中
     */
    public record SyncState(String storeNo, String state, boolean enabled, Long alignedAt, String alignMode) {
    }

    public SyncState state(String storeNo) {
        PrdStoreStockSync s = stockSync.syncOf(storeNo);
        if (s == null || s.getAlignedAt() == null) {
            return new SyncState(storeNo, "NOT_ALIGNED", false, null, null);
        }
        boolean on = s.getEnabled() != null && s.getEnabled() == 1;
        return new SyncState(storeNo, on ? "SYNCING" : "ALIGNED", on, epochMs(s.getAlignedAt()), s.getAlignMode());
    }

    public SyncState setEnabled(String entityNo, String storeNo, boolean enabled, String operator) {
        if (!facts.writebackAllowed(entityNo)) {
            // 账在服务上且远程写回没开：打开同步会照服务的数抬高线上可卖（线上已卖的没进服务）→ 不让开
            if (enabled) {
                throw BizException.of(ErrorCode.FORBIDDEN);
            }
            return state(storeNo);   // 本来就没有店开着，没什么要关
        }
        if (enabled) {
            writeback.requireExclusiveSource(entityNo, storeNo);
        }
        stockSync.setEnabled(entityNo, storeNo, enabled, operator);
        if (enabled) {
            // 打开那一刻按当前规则对齐一次：从关着到开着这段时间里的单据不会再补发
            writeback.syncStore(entityNo, storeNo, "ENABLE:" + storeNo + ":" + System.currentTimeMillis(), false);
        }
        return state(storeNo);
    }

    // ------------------------------------------------------------------ 期初对齐

    /**
     * 对齐清单的一行。{@code mallStock} 是商城总量（含已锁定），与进销存的实存同口径。
     *
     * @param note ENTITY_MULTI_STORE 这件货在商城是「全店共用一个数」而主体有多家店 —— 先按店设一次库存才能同步；
     *             NO_ITEM 进销存里还没有这件货
     */
    public record AlignRow(String goodsNo, String title, String skuNo, String spec, Integer onHand, Integer reserved,
                           int mallStock, int mallLocked, Integer diff, String note) {
    }

    public List<AlignRow> alignment(String entityNo, String storeNo) {
        boolean multi = merchants.storeNos(entityNo).size() > 1;
        List<PrdGoods> goods = invManaged.managedGoods(entityNo);
        Map<String, PrdGoods> byNo = goods.stream().collect(Collectors.toMap(PrdGoods::getGoodsNo, g -> g, (a, b) -> a));
        List<AlignRow> out = new ArrayList<>();
        for (PrdSku s : invManaged.skusOf(byNo.keySet())) {
            PrdGoods g = byNo.get(s.getGoodsNo());
            StockSyncService.Sellable mall = stockSync.sellableOf(storeNo, s.getSkuNo());
            int mallStock = mall.sellable() + mall.locked();
            StockFacts.StockAt st = facts.stockAt(entityNo, storeNo, s.getSkuNo());
            String note = st == null ? "NO_ITEM"
                    : ("ENTITY".equals(mall.mode()) && multi ? "ENTITY_MULTI_STORE" : null);
            out.add(new AlignRow(g.getGoodsNo(), g.getTitle(), s.getSkuNo(), s.getSpec(),
                    st == null ? null : st.onHand(), st == null ? null : st.reserved(),
                    mallStock, mall.locked(), st == null ? null : st.onHand() - mallStock, note));
        }
        return out;
    }

    /**
     * 确认期初对齐。
     *
     * <ul>
     *   <li>{@code MALL} 以商城为准：库存服务还没有对应的口，403（{@link #requireAlignment}）</li>
     *   <li>{@code COUNT} 已实地盘点：实存本来就对，只记对齐时间</li>
     * </ul>
     * 两种都随后按规则写回一次（{@code ALIGN:…}）。<b>不自动打开同步</b> —— 打开是另一个动作，让店主看过结果再开。
     *
     * @return 调了几行实存（{@code COUNT} 不调，恒为 0）
     */
    public int confirmAlignment(String entityNo, String storeNo, String mode, String operator) {
        requireAlignment(entityNo, mode);
        writeback.requireExclusiveSource(entityNo, storeNo);
        stockSync.markAligned(entityNo, storeNo, mode, operator);
        writeback.syncStore(entityNo, storeNo, "ALIGN:" + storeNo + ":" + System.currentTimeMillis(), false);
        return 0;
    }

    /**
     * 「以商城为准」（{@code MALL}）要按商城数开盘点改库存服务上的实存，服务还没有这个口：不可用（403，§2.24 起即如此）。
     * 只有「已实地盘点」（{@code COUNT}）可用，而且要写回开着：对齐是为打开同步做准备，写回关着时开不了，也不记。
     */
    void requireAlignment(String entityNo, String mode) {
        if (PrdStoreStockSync.ALIGN_MALL.equals(mode) || !facts.writebackAllowed(entityNo)) {
            throw BizException.of(ErrorCode.FORBIDDEN);
        }
    }

    // ------------------------------------------------------------------ 规则

    public record RuleRow(String scopeType, String scopeRef, String ruleType, int param) {
    }

    public List<RuleRow> rules(String storeNo) {
        return stockSync.rules(storeNo).stream()
                .map(r -> new RuleRow(r.getScopeType(), r.getScopeRef(), r.getRuleType(),
                        r.getParam() == null ? 0 : r.getParam()))
                .toList();
    }

    /** 存规则并让受影响的商品在本店重算一次（本店没开同步则只存） */
    public RuleRow saveRule(String entityNo, String storeNo, String scopeType, String scopeRef, String ruleType,
                            int param, String operator) {
        PrdSellableRule r = stockSync.saveRule(storeNo, scopeType, scopeRef, ruleType, param, operator);
        List<String> affected = invManaged.managedGoods(entityNo).stream()
                .filter(g -> switch (r.getScopeType()) {
                    case SellRules.SCOPE_GOODS -> r.getScopeRef().equals(g.getGoodsNo());
                    case SellRules.SCOPE_CATEGORY -> r.getScopeRef().equals(g.getCategoryNo());
                    default -> true;
                })
                .map(PrdGoods::getGoodsNo).toList();
        writeback.syncGoods(entityNo, storeNo, affected, "RULE:" + r.getId() + ":" + System.currentTimeMillis());
        return new RuleRow(r.getScopeType(), r.getScopeRef(), r.getRuleType(), r.getParam());
    }

    private static Long epochMs(LocalDateTime t) {
        return t == null ? null : t.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli();
    }
}
