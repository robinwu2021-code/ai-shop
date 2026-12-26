package ai.neargo.shop.trade.api.ops;

import ai.neargo.shop.auth.Perms;
import ai.neargo.shop.auth.SecurityUtils;
import ai.neargo.shop.common.PageBounds;
import ai.neargo.shop.common.PageData;
import ai.neargo.shop.trade.rfq.service.GroupRequestService;
import ai.neargo.shop.trade.rfq.dto.GroupRequestVOs.OpsQuoteVO;
import ai.neargo.shop.trade.rfq.dto.GroupRequestVOs.QuoteVO;
import ai.neargo.shop.trade.rfq.dto.GroupRequestVOs.RequestVO;
import ai.neargo.shop.spi.platform.AuditLogPort;
import org.springframework.context.annotation.Profile;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 平台端 · 求团需求单与报价治理（P-8.2）。
 *
 * <p>此前平台对报价**没有任何干预手段**：商家把价格写错一位数、或者接了单又不认，
 * 运营只能去改数据库。而 {@code /ops/quotes/{no}/breach} 在契约里声明着，
 * 状态列却连 {@code BREACH} 这个取值都没有——上下游都建好了，中间少一个枚举值。
 * 这种缺口比缺表难发现：它不会在任何「表建了没有」的检查里露头。
 */
@Profile("ops")
@RestController
@Validated
public class OpsQuoteController {

    private final GroupRequestService requestService;
    private final AuditLogPort auditLogPort;

    public OpsQuoteController(GroupRequestService requestService, AuditLogPort auditLogPort) {
        this.requestService = requestService;
        this.auditLogPort = auditLogPort;
    }

    /** @param status 为空给全部；传 {@code BREACH} 就是毁约档 */
    @GetMapping("/ops/quotes")
    @PreAuthorize("@perm.can('" + Perms.GROUP_DEMAND_READ + "')")
    public PageData<OpsQuoteVO> list(@RequestParam(required = false) String status,
                                  @RequestParam(required = false) String keyword,
                                  @RequestParam(defaultValue = "1") long page,
                                  @RequestParam(defaultValue = "50") long size) {
        // 运营端列表页按 {records,total} 渲染 —— 返回裸数组会被当成空页
        return PageData.ofAll(requestService.opsQuotes(status, keyword), page,
                PageBounds.size(size, PageBounds.LIST_MAX));
    }

    /** 平台改价（P-8.2.4）。留痕与商家改价同一条路径，公示同一份价格历史。 */
    @PostMapping("/ops/quotes/{quoteNo}/price")
    @PreAuthorize("@perm.can('" + Perms.GROUP_DEMAND_ASSIGN + "')")
    public QuoteVO price(@PathVariable String quoteNo, @RequestBody PriceReq req) {
        String operator = SecurityUtils.currentUserNo();
        QuoteVO vo = requestService.opsRevisePrice(quoteNo, req.unitPriceMinor(), req.reason(), operator);
        auditLogPort.record("QUOTE_PRICE", quoteNo,
                "改为 %d 分｜%s".formatted(req.unitPriceMinor(), req.reason()));
        return vo;
    }

    /**
     * 判定毁约（P-8.2.5）。写入商家信用档案，**不可撤销**。
     * {@code detail} 必填——没有事实的处置在申诉时站不住。
     */
    @PostMapping("/ops/quotes/{quoteNo}/breach")
    @PreAuthorize("@perm.can('" + Perms.GROUP_DEMAND_ASSIGN + "')")
    public QuoteVO breach(@PathVariable String quoteNo, @RequestBody BreachReq req) {
        String operator = SecurityUtils.currentUserNo();
        QuoteVO vo = requestService.markBreach(quoteNo, req.detail(), operator);
        auditLogPort.record("QUOTE_BREACH", quoteNo, req.detail());
        return vo;
    }

    public record PriceReq(long unitPriceMinor, String reason) {
    }

    public record BreachReq(String detail) {
    }

    /**
     * 需求单池（平台视角）。运营监控：哪个邻居在等什么货、报价进展。
     *
     * @param status 为空给全部；{@code COLLECTING}/{@code QUOTED}/{@code CLOSED}
     */
    @GetMapping("/ops/demands")
    @PreAuthorize("@perm.can('" + Perms.GROUP_DEMAND_READ + "')")
    public PageData<RequestVO> demands(@RequestParam(required = false) String status,
                                      @RequestParam(required = false) String keyword,
                                      @RequestParam(defaultValue = "1") long page,
                                      @RequestParam(defaultValue = "50") long size) {
        return PageData.ofAll(requestService.opsDemands(status, keyword), page,
                PageBounds.size(size, PageBounds.LIST_MAX));
    }

    /**
     * 运营人肉指派商家报价（P-8.2.2）。
     *
     * <p>初期靠运营撮合：需求单有了就通知相关商家，商家联系不上时由运营代理报价。
     * 信用约束（毁约 ≥3 次禁止报价）在 GroupRequestService.quote() 里执行，
     * 这里不另设 —— 不在一处就迟早分岔。
     *
     * @param demandNo 需求单号（路径）
     */
    @PostMapping("/ops/demands/{demandNo}/quotes")
    @PreAuthorize("@perm.can('" + Perms.GROUP_DEMAND_ASSIGN + "')")
    public QuoteVO assignQuote(@PathVariable String demandNo, @RequestBody AssignQuoteReq req) {
        String operator = SecurityUtils.currentUserNo();
        QuoteVO vo = requestService.quote(req.merchantNo(), demandNo,
                new GroupRequestService.QuoteCommand(req.price(), req.minQty(), req.note(), req.validDays()));
        auditLogPort.record("DEMAND_QUOTE_ASSIGN", demandNo,
                "为 " + req.merchantNo() + " 指派报价，单价 " + req.price());
        return vo;
    }

    public record AssignQuoteReq(String merchantNo, long price, int minQty,
                                 String note, int validDays) {
    }
}
