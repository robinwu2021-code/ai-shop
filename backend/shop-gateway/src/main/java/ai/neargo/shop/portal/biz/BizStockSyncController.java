package ai.neargo.shop.portal.biz;

import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.auth.BizPerms;
import ai.neargo.shop.auth.SecurityUtils;
import ai.neargo.shop.inventory.config.ConditionalOnInventoryService;
import ai.neargo.shop.invbridge.StockSyncAppService;
import ai.neargo.shop.invbridge.InventoryOverviewQuery;
import ai.neargo.shop.invbridge.StockReconcileService;
import ai.neargo.shop.invbridge.StockAlignmentService;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.context.annotation.Profile;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 商家端 · 门店库存同步（TDD-商品纳入进销存开关 §18）：开关、期初对齐、线上可售规则。
 *
 * <p>读用 {@code biz:stock}。对齐的预览与确认用 {@code biz:stock:align}：店长盘点后自己就能对齐，
 * 理货员只有 {@code biz:stock}，不行。打开同步、定线上放多少货、单品对账仍是店主级的 {@code biz:store:admin}。
 *
 * <p>内嵌与远程形态都装配（TDD-进销存独立服务与多业态 §2.29 AC-73）：取数经 {@code StockFacts}；
 * 远程下「以商城为准」对齐回 403（要在本地开盘点）。
 */
@Profile("api")
@ConditionalOnInventoryService
@RestController
public class BizStockSyncController {

    private final StockSyncAppService service;
    private final InventoryOverviewQuery overview;
    private final StockReconcileService reconcile;
    private final StockAlignmentService alignment;

    public BizStockSyncController(StockSyncAppService service, InventoryOverviewQuery overview,
                                  StockReconcileService reconcile, StockAlignmentService alignment) {
        this.service = service;
        this.overview = overview;
        this.reconcile = reconcile;
        this.alignment = alignment;
    }

    /** 门店属于本主体（不是就 404），且这个人被授权到了这家店（不是就 403）—— 与线下卖出同一道闸 */
    private String entity(String storeNo) {
        String entityNo = BizContext.requireMerchantNo();
        service.requireStore(entityNo, storeNo);
        BizContext.requireStoreAccess(storeNo);
        return entityNo;
    }

    @PreAuthorize("@perm.canBiz('" + BizPerms.STOCK + "')")
    @GetMapping("/biz/store/{storeNo}/stock-sync")
    public StockSyncAppService.SyncState state(@PathVariable String storeNo) {
        entity(storeNo);
        return service.state(storeNo);
    }

    @PreAuthorize("@perm.canBiz('" + BizPerms.STORE_ADMIN + "')")
    @PutMapping("/biz/store/{storeNo}/stock-sync")
    public StockSyncAppService.SyncState setEnabled(@PathVariable String storeNo, @RequestBody EnabledReq req) {
        return service.setEnabled(entity(storeNo), storeNo, Boolean.TRUE.equals(req.enabled()),
                SecurityUtils.currentUserNo());
    }

    @PreAuthorize("@perm.canBiz('" + BizPerms.STOCK + "')")
    @GetMapping("/biz/store/{storeNo}/stock-alignment")
    public List<StockSyncAppService.AlignRow> alignment(@PathVariable String storeNo) {
        return service.alignment(entity(storeNo), storeNo);
    }

    @PreAuthorize("@perm.canBiz('" + BizPerms.STOCK_ALIGN + "')")
    @PostMapping("/biz/store/{storeNo}/stock-alignment/confirm")
    public AlignResult confirm(@PathVariable String storeNo, @RequestBody AlignReq req) {
        return new AlignResult(service.confirmAlignment(entity(storeNo), storeNo, req.mode(),
                SecurityUtils.currentUserNo()));
    }

    @PreAuthorize("@perm.canBiz('" + BizPerms.STOCK_ALIGN + "')")
    @PostMapping("/biz/store/{storeNo}/stock-alignment/preview")
    public StockAlignmentService.BatchView previewAlignment(@PathVariable String storeNo,
                                                             @RequestBody AlignPreviewReq req) {
        return alignment.preview(entity(storeNo), storeNo, req.mode(), SecurityUtils.currentUserNo());
    }

    @PreAuthorize("@perm.canBiz('" + BizPerms.STOCK_ALIGN + "')")
    @PostMapping("/biz/store/{storeNo}/stock-alignment/batch/{batchNo}/confirm")
    public StockAlignmentService.BatchView confirmAlignmentBatch(@PathVariable String storeNo,
                                                                  @PathVariable String batchNo,
                                                                  @RequestBody AlignBatchConfirmReq req) {
        return alignment.confirm(entity(storeNo), storeNo, batchNo, req.operationNo(), req.snapshotVersion(),
                SecurityUtils.currentUserNo());
    }

    @PreAuthorize("@perm.canBiz('" + BizPerms.STOCK + "')")
    @GetMapping("/biz/store/{storeNo}/stock-alignment/batch/{batchNo}")
    public StockAlignmentService.BatchView alignmentResult(@PathVariable String storeNo, @PathVariable String batchNo) {
        return alignment.result(entity(storeNo), storeNo, batchNo);
    }

    @PreAuthorize("@perm.canBiz('" + BizPerms.STOCK + "')")
    @GetMapping("/biz/store/{storeNo}/sell-rules")
    public List<StockSyncAppService.RuleRow> rules(@PathVariable String storeNo) {
        entity(storeNo);
        return service.rules(storeNo);
    }

    @PreAuthorize("@perm.canBiz('" + BizPerms.STORE_ADMIN + "')")
    @PutMapping("/biz/store/{storeNo}/sell-rules")
    public StockSyncAppService.RuleRow saveRule(@PathVariable String storeNo, @RequestBody RuleReq req) {
        return service.saveRule(entity(storeNo), storeNo, req.scopeType(), req.scopeRef(), req.ruleType(),
                req.param() == null ? 0 : req.param(), SecurityUtils.currentUserNo());
    }

    @PreAuthorize("@perm.canBiz('" + BizPerms.STOCK + "')")
    @GetMapping("/biz/store/{storeNo}/stock-overview")
    public InventoryOverviewQuery.Overview overview(@PathVariable String storeNo, @RequestParam String skuNo) {
        return overview.get(entity(storeNo), storeNo, skuNo);
    }

    @PreAuthorize("@perm.canBiz('" + BizPerms.STOCK + "')")
    @PostMapping("/biz/store/{storeNo}/stock-overview/batch")
    public List<InventoryOverviewQuery.Overview> overviewBatch(@PathVariable String storeNo,
                                                               @RequestBody OverviewBatchReq req) {
        return overview.batch(entity(storeNo), storeNo, req.skuNos());
    }

    @PreAuthorize("@perm.canBiz('" + BizPerms.STORE_ADMIN + "')")
    @PostMapping("/biz/store/{storeNo}/stock-reconcile")
    public StockReconcileService.OperationResult reconcile(@PathVariable String storeNo,
                                                            @RequestBody ReconcileReq req) {
        return reconcile.reconcile(entity(storeNo), storeNo, req.skuNo(), req.reason(), req.operationNo());
    }

    @PreAuthorize("@perm.canBiz('" + BizPerms.STOCK + "')")
    @GetMapping("/biz/store/{storeNo}/stock-reconcile/{operationNo}")
    public StockReconcileService.OperationResult reconcileResult(@PathVariable String storeNo,
                                                                  @PathVariable String operationNo) {
        return reconcile.result(entity(storeNo), storeNo, operationNo);
    }

    @PreAuthorize("@perm.canBiz('" + BizPerms.STOCK + "')")
    @GetMapping("/biz/store/{storeNo}/stock-reconcile/records")
    public List<StockReconcileService.OperationRecord> reconcileRecords(@PathVariable String storeNo,
            @RequestParam(required = false) String skuNo, @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return reconcile.records(entity(storeNo), storeNo, skuNo, page, size);
    }

    public record OverviewBatchReq(List<String> skuNos) { }

    public record ReconcileReq(String skuNo, String reason, String operationNo) { }

    public record EnabledReq(Boolean enabled) {
    }

    public record AlignReq(String mode) {
    }

    public record AlignPreviewReq(String mode) { }

    public record AlignBatchConfirmReq(String operationNo, String snapshotVersion) { }

    /** @param adjusted 以商城为准时调了几行实存 */
    public record AlignResult(int adjusted) {
    }

    public record RuleReq(String scopeType, String scopeRef, String ruleType, Integer param) {
    }
}
