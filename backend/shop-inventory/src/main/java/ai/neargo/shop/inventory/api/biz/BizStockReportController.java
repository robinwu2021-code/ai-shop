package ai.neargo.shop.inventory.api.biz;

import ai.neargo.shop.common.PageBounds;
import ai.neargo.shop.inventory.config.ConditionalOnInventoryService;
import ai.neargo.shop.auth.BizPerms;
import ai.neargo.inventory.api.console.InventoryVOs.DocumentVO;
import ai.neargo.inventory.api.console.InventoryVOs.MonthlyVO;
import ai.neargo.inventory.api.console.InventoryVOs.RankVO;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.util.List;
import ai.neargo.shop.inventory.integration.InventoryGateway;
import static ai.neargo.inventory.client.InventoryConsole.params;

/**
 * 商家端 · 单据列表与报表（s05 · s08）。
 *
 * <p><b>报表用 {@code biz:customer} 而不是 {@code biz:stock}</b>：
 * 那个码的语义是「顾客列表（含累计消费额）、经营数据 —— 客户资产」。
 * 店员有 {@code biz:stock}（改库存是他每天的活），但**不该看得到毛利与销量**。
 *
 * <p>毛利不在这里算：本域只出销量与**销货成本**，售价在销售域。
 */
@Profile("api")
@ConditionalOnInventoryService
@RestController
public class BizStockReportController {

    private static final int PAGE_MAX = 100;

    /** 库存服务调用入口：转给服务的 /console，返回结构相同（TDD §2.36） */
    private final InventoryGateway route;

    public BizStockReportController(InventoryGateway route) {
        this.route = route;
    }

    @PreAuthorize("@perm.canBiz('" + BizPerms.STOCK + "')")
    @GetMapping("/biz/inventory/documents")
    public List<DocumentVO> documents(@RequestParam(required = false) String kind,
                                      @RequestParam(required = false) String no,
                                      @RequestParam(defaultValue = "30") int size) {
        return route.console(c -> c.get("/documents", params("kind", kind, "no", no, "storeRef", route.store(),
                "size", PageBounds.size(size, PageBounds.LIST_MAX)), new tools.jackson.core.type.TypeReference<List<DocumentVO>>() { }));
    }

    @PreAuthorize("@perm.canBiz('" + BizPerms.CUSTOMER + "')")
    @GetMapping("/biz/inventory/report/monthly")
    public MonthlyVO monthly(@RequestParam String month) {
        return route.console(c -> c.get("/report/monthly", params("month", month, "storeRef", route.store()), MonthlyVO.class));
    }

    @PreAuthorize("@perm.canBiz('" + BizPerms.CUSTOMER + "')")
    @GetMapping("/biz/inventory/report/ranking")
    public List<RankVO> ranking(@RequestParam(defaultValue = "fast") String type,
                                @RequestParam(defaultValue = "30") int days,
                                @RequestParam(defaultValue = "10") int limit) {
        return route.console(c -> c.get("/report/ranking", params("type", type, "days", days,
                "limit", PageBounds.size(limit, PageBounds.LIST_MAX),
                "storeRef", route.store()), new tools.jackson.core.type.TypeReference<List<RankVO>>() { }));
    }

    /**
     * 导出 CSV。
     *
     * <p>审计**由 portal 层记**（{@code sys_audit_log} 在平台库，本域不认识它）——
     * 跨库写审计等于把平台的表拉进本域的事务。
     */
    @PreAuthorize("@perm.canBiz('" + BizPerms.CUSTOMER + "')")
    @GetMapping("/biz/inventory/export")
    public ResponseEntity<byte[]> export(@RequestParam(defaultValue = "ledger") String type) {
        String csv = route.console(c -> c.getText("/export", params("type", type, "storeRef", route.store())));
        byte[] body = (csv == null ? "" : csv).getBytes(StandardCharsets.UTF_8);

        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        "attachment; filename=\"inventory-" + type + ".csv\"")
                .contentType(new MediaType("text", "csv", StandardCharsets.UTF_8))
                .body(body);
    }

}
