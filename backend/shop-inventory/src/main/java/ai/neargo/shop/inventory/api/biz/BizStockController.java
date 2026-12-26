package ai.neargo.shop.inventory.api.biz;

import ai.neargo.shop.common.PageBounds;
import ai.neargo.shop.inventory.config.ConditionalOnInventoryService;
import ai.neargo.shop.auth.BizPerms;
import ai.neargo.inventory.api.console.InventoryVOs.BalanceVO;
import ai.neargo.inventory.api.console.InventoryVOs.CrossStoreVO;
import ai.neargo.inventory.api.console.InventoryVOs.ItemDetailVO;
import ai.neargo.inventory.api.console.InventoryVOs.LedgerPageVO;
import ai.neargo.inventory.api.console.InventoryVOs.SummaryVO;
import ai.neargo.shop.inventory.integration.InventoryGateway;
import tools.jackson.core.type.TypeReference;
import org.springframework.context.annotation.Profile;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

import static ai.neargo.inventory.client.InventoryConsole.params;

/**
 * 商家端 · 库存（s01 库存 · s02 明细）。
 *
 * <p><b>这一层是防腐层的一半</b>：把平台的 {@code entityNo} / {@code storeNo} 翻成本域的
 * {@code ownerId} / {@code locationId}，再往下调。领域服务只认后者 ——
 * <b>独立交付时整个 {@code api/biz} 不部署</b>，客户走的是 Open API。
 *
 * <p>没有「改库存」这个端点：{@code POST /adjust} 底下**是一张单件盘点单**。
 * 所有余额变动都必须有单据，这条不因为「只改一件」而放宽。
 */
@Profile("api")
@ConditionalOnInventoryService
@RestController
public class BizStockController {

    /** 一页最多给多少行。列表是给人扫的，给到 500 行只会让端上自己再截一次。 */

    /** 切流（M8）：已翻到库存服务的商家，每个端点转给服务的 /console/stock，返回结构相同 */
    private final InventoryGateway route;

    public BizStockController(InventoryGateway route) {
        this.route = route;
    }

    @PreAuthorize("@perm.canBiz('" + BizPerms.STOCK + "')")
    @GetMapping("/biz/inventory/summary")
    public SummaryVO summary() {
        return route.console(c -> c.get("/stock/summary", params("storeRef", route.store()), SummaryVO.class));
    }

    /**
     * 余额。<b>{@code locationId} 可指定别的库位</b>，不传就是当前门店那个。
     *
     * <p>加这个参数是因为调拨：调出方可以是另一个库位，而挑货弹层此前一律读
     * 当前门店的余额 —— 商家看到「可用 30」，点下去 {@code INV_INSUFFICIENT}。
     * 数字来自一个库位，扣减发生在另一个库位，两边从来没对过。
     */
    @PreAuthorize("@perm.canBiz('" + BizPerms.STOCK + "')")
    @GetMapping("/biz/inventory/balances")
    public List<BalanceVO> balances(@RequestParam(required = false) String filter,
                                    @RequestParam(required = false) String locationId,
                                    @RequestParam(defaultValue = "50") int size) {
        return route.console(c -> c.get("/stock/balances", params("filter", filter,
                "locationId", locationId, "storeRef", route.store(),
                "size", PageBounds.size(size, PageBounds.LIST_MAX)), new TypeReference<List<BalanceVO>>() { }));
    }

    /**
     * 跨店总览 —— 一件货一行，把它在**全部库位**的分布收在一起。
     *
     * <p><b>不带 locationId</b>：这一条问的就是「全部库位」，而 {@link #balances}
     * 问的是「某一个库位」。多门店商家在那一条里看到的是同一件货重复 N 行，
     * 「哪家店断了」得自己在脑子里合并。
     *
     * <p>默认只给<b>至少一个库位缺货的</b>：这一屏的用途是补货，
     * 全给的话 209 件里有 200 件是「都还有」，那 9 件反而看不见了。
     */
    @PreAuthorize("@perm.canBiz('" + BizPerms.STOCK + "')")
    @GetMapping("/biz/inventory/cross-store")
    public List<CrossStoreVO> crossStore(@RequestParam(required = false) String filter,
                                         @RequestParam(defaultValue = "50") int size) {
        return route.console(c -> c.get("/stock/cross-store", params("filter", filter,
                "size", PageBounds.size(size, PageBounds.LIST_MAX)),
                new TypeReference<List<CrossStoreVO>>() { }));
    }

    /**
     * 可挑的货 —— 开单时选货用。**与 balances 是两个问题**：
     * 那一条问「我有多少」（读余额），这一条问「哪件货」（读物料）。
     *
     * <p>余额行按需建，一件从没进过货的物料没有那一行；从余额出发的话它不存在，
     * 商家<b>没法给它记第一笔进货</b>。2026-08-28 线上就有一件：207 物料、206 行余额。
     */
    @PreAuthorize("@perm.canBiz('" + BizPerms.STOCK + "')")
    @GetMapping("/biz/inventory/pickable")
    public List<BalanceVO> pickable(@RequestParam(required = false) String q,
                                    @RequestParam(defaultValue = "200") int size) {
        return route.console(c -> c.get("/stock/pickable", params("q", q, "storeRef", route.store(),
                "size", PageBounds.size(size, PageBounds.LIST_MAX)), new TypeReference<List<BalanceVO>>() { }));
    }

    /**
     * 扫码找货。<b>三段里的前两段在这里，第三段在端上</b>：
     *
     * <ul>
     *   <li>命中 → 回那件货，端上直接加进单子</li>
     *   <li>没命中 → <b>回 {@code null}，不是 404</b>。「这个码还没绑过」是这个功能的常态
     *       （线上 {@code prd_sku.barcode} 是 0/396），端上据此让商家选一件货绑上</li>
     * </ul>
     *
     * <p><b>标准库那一段（「标准库里是《XX》」）不在这里</b>：它要读 {@code prd_spu_std}，
     * 而那是平台的表，进销存是独立库、读不到。要做的话落点在 {@code shop-app} 的桥接层，
     * 与健康度、对差同一处 —— 这一轮不做。
     */
    @PreAuthorize("@perm.canBiz('" + BizPerms.STOCK + "')")
    @GetMapping("/biz/inventory/items/by-barcode")
    public BalanceVO byBarcode(@RequestParam String code) {
        return route.console(c -> c.get("/stock/items/by-barcode",
                params("code", code, "storeRef", route.store()), BalanceVO.class));
    }

    /**
     * 按**平台 SKU** 反查这件货在进销存的账 —— 商品域与本域之间唯一的一条可见通路。
     *
     * <p><b>为什么要有它。</b>商家在商品页看到的「库存 1000」是平台侧的数
     *（{@code prd_sku.stock} / {@code prd_store_sku}），而进销存这本账是另一个数。
     * 两处都叫「库存」，界面上却没有任何地方说明它们的关系 —— 商家没法回答
     * 「哪个是对的」。这条接口让商品页能把两个数摆在一起。
     *
     * <p><b>没有账时回 {@code null} 而不是 404</b>：一件刚建的 SKU 在投影跑到之前
     * 本来就没有物料，那是常态不是错误。端上据此显示「还没建账」，
     * 而 404 会被通用错误处理弹成一句「加载失败」。
     *
     * <p>刻意<b>不</b>走 {@code itemIdOf}（那一条不存在时会顺手投影一条）——
     * 一个只读的查询接口不该有副作用：商家点开看一眼就凭空多出一件物料，
     * 而那件物料的来源在任何单据上都查不到。
     */
    @PreAuthorize("@perm.canBiz('" + BizPerms.STOCK + "')")
    @GetMapping("/biz/inventory/item-by-sku")
    public ItemDetailVO itemBySku(@RequestParam String skuNo) {
        return route.console(c -> c.get("/stock/item-by-sku", params("skuNo", skuNo), ItemDetailVO.class));
    }

    @PreAuthorize("@perm.canBiz('" + BizPerms.STOCK + "')")
    @GetMapping("/biz/inventory/items/{itemId}")
    public ItemDetailVO item(@PathVariable String itemId) {
        return route.console(c -> c.get("/stock/items/" + itemId, params(), ItemDetailVO.class));
    }

    @PreAuthorize("@perm.canBiz('" + BizPerms.STOCK + "')")
    @GetMapping("/biz/inventory/ledger")
    public LedgerPageVO ledger(@RequestParam(required = false) String itemId,
                               @RequestParam(required = false) String docNo,
                               @RequestParam(required = false) Long cursor,
                               @RequestParam(defaultValue = "20") int size) {
        return route.console(c -> c.get("/stock/ledger", params("itemId", itemId, "docNo", docNo,
                "cursor", cursor, "storeRef", route.store(),
                "size", PageBounds.size(size, PageBounds.LIST_MAX)), LedgerPageVO.class));
    }

    /** 单件「改数」。界面上是一个按钮，底下是**开单 → 录一行 → 过账**。 */
    @PreAuthorize("@perm.canBiz('" + BizPerms.STOCK + "')")
    @PostMapping("/biz/inventory/adjust")
    public void adjust(@RequestBody AdjustReq req) {
        route.consoleRun(c -> c.post("/stock/adjust", new RemoteAdjust(req.itemId(), req.countedQty(), req.reasonCode(),
                route.store())));
    }

    public record AdjustReq(String itemId, int countedQty, String reasonCode) {
    }

    /** 转给服务时多带当前门店号 */
    record RemoteAdjust(String itemId, int countedQty, String reasonCode, String storeRef) {
    }

    /**
     * 设安全库存阈值 —— <b>缺货预警的那条线</b>。
     *
     * <p>此前这两列（{@code inv_item.safety_stock} / {@code inv_stock_balance.safety_stock}）
     * 建了、判据写了、界面标红也接了，<b>就是没有任何地方能改它</b>。
     * 默认全 0 = 不预警，于是「缺货」这一档实际只在 {@code available <= 0} 时才亮 ——
     * 预警功能整个是哑的，而库存页第一栏与工作台那张卡的第二个数都指着它。
     *
     * <p>写操作一律 POST（12-22 规范）；转给库存服务的仍是它自己的 PUT，那是服务之间的契约。
     *
     * <p><b>{@code itemId} 在 body 不在路径</b>：本模块整个是复数资源名，而
     * {@code /items/{id}/…} 会撞上 ADR-007 那条「资源段用单数」的闸门，
     * 破例就要往 {@code known-plural-paths.txt} 里再加一行。
     * 同模块的另一个单件写口 {@code /biz/inventory/adjust} 早就是这么做的 ——
     * <b>跟着它走，比给一条豁免记录更省事，也更一致</b>。
     */
    @PreAuthorize("@perm.canBiz('" + BizPerms.STOCK + "')")
    @PostMapping("/biz/inventory/safety-stock/update")
    public void updateSafetyStock(@RequestBody SafetyStockReq req) {
        route.consoleRun(c -> c.put("/stock/safety-stock", req));
    }

    /** @deprecated 用 {@code POST /biz/inventory/safety-stock/update}（TDD-零售接口方法合规） */
    @Deprecated
    @PreAuthorize("@perm.canBiz('" + BizPerms.STOCK + "')")
    @PutMapping("/biz/inventory/safety-stock")
    public void safetyStock(@RequestBody SafetyStockReq req) {
        updateSafetyStock(req);
    }

    /**
     * @param locationId 空 = 设物料默认值（绝大多数商家只用得到这一级）；
     *                   非空 = 只设该库位
     * @param qty        {@code null} <b>只在设库位覆盖时合法</b>，含义是撤掉覆盖、跟随默认。
     *                   用 {@code Integer} 而不是 {@code int}：后者会把「撤掉」
     *                   静默变成「设成 0」，而 0 是「这个库位不预警」—— 两件事
     */
    public record SafetyStockReq(String itemId, String locationId, Integer qty) {
    }

}
