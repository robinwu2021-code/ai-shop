package ai.neargo.shop.inventory.api.biz;

import ai.neargo.shop.inventory.integration.InventoryGateway;
import ai.neargo.shop.auth.BizPerms;
import ai.neargo.shop.inventory.config.ConditionalOnInventoryService;
import ai.neargo.inventory.api.console.InventoryVOs;

import org.springframework.context.annotation.Profile;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import static ai.neargo.inventory.client.InventoryConsole.params;

/**
 * 商家端 · 单据（s03 盘点 · s04 进货 · s05 单据 · s06 报损 · s07 调拨）。
 *
 * <p>按**资源**拆而不按屏拆：一屏可能用到两个资源，一个资源也可能出现在两屏 —— 按屏拆的话，改一次交互就要动控制器的边界。
 *
 * <p><b>没有创建销售出库的入口</b>：它只能由预留 {@code commit} 产生。 这里放行的话，商家能凭空造一笔销量，而动销榜、毛利、月报全按它算。
 *
 * <p><b>按单号操作的端点都要过门店级判权</b>：单号只按业主（主体）查，
 * 只管 A 店的店员拿到 B 店自有库位上的单号，就能改草稿、过账、作废、看盘点快照。
 * 商城把当前员工的门店范围（{@code scopeStores}）带给服务，由服务按库位判；新建单据按当前门店（{@code storeRef}）落库位。
 */
@Profile("api")
@ConditionalOnInventoryService
@RestController
public class BizStockDocController {

    /** 库存服务调用入口：每个端点转给服务的 /console/docs，返回结构相同（TDD §2.36） */
    private final InventoryGateway route;

    public BizStockDocController(InventoryGateway route) {
        this.route = route;
    }

    // ── 入库 ──────────────────────────────────────────────────────────
    @PreAuthorize("@perm.canBiz('" + BizPerms.STOCK + "')")
    @PostMapping("/biz/inventory/inbounds")
    public InventoryVOs.DocNoVO createInbound(@RequestBody InboundReq req) {
        return route.console(c -> c.post("/docs/inbounds", params("storeRef", route.store()), req, InventoryVOs.DocNoVO.class));
    }

    @PreAuthorize("@perm.canBiz('" + BizPerms.STOCK + "')")
    @PutMapping("/biz/inventory/inbounds/{no}")
    public void updateInbound(@PathVariable String no, @RequestBody InboundReq req) {
        route.consoleRun(c -> c.putTo("/docs/inbounds/" + no, params("storeRef", route.store(), "scopeStores", route.scopeStores()), req));
    }

    /** 过账。**请求体里不带数量** —— 数量在草稿里已经存好了，再带一次就有了「以哪份为准」的问题。 */
    @PreAuthorize("@perm.canBiz('" + BizPerms.STOCK + "')")
    @PostMapping("/biz/inventory/inbounds/{no}/post")
    public void postInbound(@PathVariable String no) {
        route.consoleRun(c -> c.postTo("/docs/inbounds/" + no + "/post", params("scopeStores", route.scopeStores()), null));
    }

    @PreAuthorize("@perm.canBiz('" + BizPerms.STOCK + "')")
    @PostMapping("/biz/inventory/inbounds/{no}/void")
    public void voidInbound(@PathVariable String no) {
        route.consoleRun(c -> c.postTo("/docs/inbounds/" + no + "/void", params("scopeStores", route.scopeStores()), null));
    }

    // ── 出库（报损 / 领用；SALE 被 Service 挡住） ──────────────────────
    @PreAuthorize("@perm.canBiz('" + BizPerms.STOCK + "')")
    @PostMapping("/biz/inventory/outbounds")
    public InventoryVOs.DocNoVO createOutbound(@RequestBody OutboundReq req) {
        return route.console(c -> c.post("/docs/outbounds", params("storeRef", route.store()), req, InventoryVOs.DocNoVO.class));
    }

    @PreAuthorize("@perm.canBiz('" + BizPerms.STOCK + "')")
    @PostMapping("/biz/inventory/outbounds/{no}/post")
    public void postOutbound(@PathVariable String no) {
        route.consoleRun(c -> c.postTo("/docs/outbounds/" + no + "/post", params("scopeStores", route.scopeStores()), null));
    }

    @PreAuthorize("@perm.canBiz('" + BizPerms.STOCK + "')")
    @PostMapping("/biz/inventory/outbounds/{no}/void")
    public void voidOutbound(@PathVariable String no) {
        route.consoleRun(c -> c.postTo("/docs/outbounds/" + no + "/void", params("scopeStores", route.scopeStores()), null));
    }

    // ── 盘点 ──────────────────────────────────────────────────────────
    @PreAuthorize("@perm.canBiz('" + BizPerms.STOCK + "')")
    @PostMapping("/biz/inventory/counts")
    public InventoryVOs.DocNoVO openCount(@RequestBody CountOpenReq req) {
        return route.console(c -> c.post("/docs/counts", params("storeRef", route.store()), req, InventoryVOs.DocNoVO.class));
    }

    /** 读回一张盘点单。<b>{@code bookQty} 是开单那一刻的快照</b>，端上直接用它算差异 —— 拿当前余额顶替的话，盘的过程中卖掉的量会被算成盘亏。 */
    @PreAuthorize("@perm.canBiz('" + BizPerms.STOCK + "')")
    @GetMapping("/biz/inventory/counts/{no}")
    public InventoryVOs.CountVO count(@PathVariable String no) {
        return route.console(c -> c.get("/docs/counts/" + no, params("scopeStores", route.scopeStores()), InventoryVOs.CountVO.class));
    }

    @PreAuthorize("@perm.canBiz('" + BizPerms.STOCK + "')")
    @PutMapping("/biz/inventory/counts/{no}/lines")
    public void fillCount(
            @PathVariable String no, @RequestBody List<CountFilledReq> lines) {
        route.consoleRun(c -> c.putTo("/docs/counts/" + no + "/lines", params("scopeStores", route.scopeStores()), lines));
    }

    @PreAuthorize("@perm.canBiz('" + BizPerms.STOCK + "')")
    @PostMapping("/biz/inventory/counts/{no}/post")
    public void postCount(@PathVariable String no) {
        route.consoleRun(c -> c.postTo("/docs/counts/" + no + "/post", params("scopeStores", route.scopeStores()), null));
    }

    // ── 调拨 ──────────────────────────────────────────────────────────
    @PreAuthorize("@perm.canBiz('" + BizPerms.STOCK + "')")
    @PostMapping("/biz/inventory/transfers")
    public InventoryVOs.DocNoVO createTransfer(@RequestBody TransferReq req) {
        return route.console(c -> c.post("/docs/transfers", params("scopeStores", route.scopeStores()), req, InventoryVOs.DocNoVO.class));
    }

    /** 读回一张调拨单。**草稿态没有行**（行在发出的那张出库单上），不是空单 */
    @PreAuthorize("@perm.canBiz('" + BizPerms.STOCK + "')")
    @GetMapping("/biz/inventory/transfers/{no}")
    public InventoryVOs.TransferVO transfer(@PathVariable String no) {
        return route.console(c -> c.get("/docs/transfers/" + no, params("scopeStores", route.scopeStores()), InventoryVOs.TransferVO.class));
    }

    @PreAuthorize("@perm.canBiz('" + BizPerms.STOCK + "')")
    @PostMapping("/biz/inventory/transfers/{no}/ship")
    public void ship(@PathVariable String no, @RequestBody(required = false) ShipReq req) {
        route.consoleRun(c -> c.postTo("/docs/transfers/" + no + "/ship", params("scopeStores", route.scopeStores()), req));
    }

    @PreAuthorize("@perm.canBiz('" + BizPerms.STOCK + "')")
    @PostMapping("/biz/inventory/transfers/{no}/receive")
    public void receive(@PathVariable String no) {
        route.consoleRun(c -> c.postTo("/docs/transfers/" + no + "/receive", params("scopeStores", route.scopeStores()), null));
    }

    /**
     * 作废一张<b>还没发出</b>的调拨单 —— 「建错了怎么办」的答案。
     *
     * <p>此前调拨没有任何撤销路径：单据列表的作废按钮只放行出入库单， 而调拨详情页也没有口子，于是建错一张就永远挂在那儿（2026-09-02 生产上
     * 有三张这样的草稿）。已发出的不给作废，见库存服务的调拨作废规则。
     */
    /**
     * 作废一张<b>还在盘的</b>盘点单 —— 「开错了怎么办」的答案。
     *
     * <p>自从「一个库位同时只许开一张」那道闸立起来，开错的那张就从 「不管它」变成了<b>挡路的</b>：不处理掉，这个库位再也盘不了。 已过账的不给作废（库存服务的盘点作废规则）。
     */
    @PreAuthorize("@perm.canBiz('" + BizPerms.STOCK + "')")
    @PostMapping("/biz/inventory/counts/{no}/void")
    public void voidCount(@PathVariable String no) {
        route.consoleRun(c -> c.postTo("/docs/counts/" + no + "/void", params("scopeStores", route.scopeStores()), null));
    }

    @PreAuthorize("@perm.canBiz('" + BizPerms.STOCK + "')")
    @PostMapping("/biz/inventory/transfers/{no}/void")
    public void voidTransfer(@PathVariable String no) {
        route.consoleRun(c -> c.postTo("/docs/transfers/" + no + "/void", params("scopeStores", route.scopeStores()), null));
    }

    // ── 请求体 ────────────────────────────────────────────────────────
    public record LineReq(
            String itemId,
            int qty,
            String uom,
            Long unitCostMinor,
            String batchNo,
            LocalDate expireAt) {
        public LineReq(String itemId, int qty, String uom, Long unitCostMinor) {
            this(itemId, qty, uom, unitCostMinor, null, null);
        }
    }

    /**
     * @param carrierName <b>端上带下来的名字快照</b>。承运方档案在主库， 进销存读不了它 —— 让端上把选中那条的名字一起发过来， 比在服务层做一次跨库查询干净得多。
     */
    public record ShipReq(String carrierNo, String carrierName, String trackingNo) {}

    public record InboundReq(
            String sourceType,
            String supplierNo,
            String supplierName,
            LocalDateTime occurredAt,
            String remark,
            List<LineReq> lines) {}

    /**
     * @param targetType 去向类型（{@code SUPPLIER}），空 = 没有去向（报损）
     * @param targetNo 去向对象编号。<b>名字不收</b> —— 由服务端查了写快照， 端上传的话，改个名字就能让历史单据说谎
     */
    public record OutboundReq(
            String purpose,
            String reasonCode,
            LocalDateTime occurredAt,
            String remark,
            String targetType,
            String targetNo,
            List<LineReq> lines) {}

    public record CountOpenReq(List<String> itemIds) {}

    /** 盘点录数的一行 */
    public record CountFilledReq(String itemId, int countedQty, String reasonCode) {}

    public record TransferReq(String fromLocationId, String toLocationId, List<LineReq> lines) {}

}
