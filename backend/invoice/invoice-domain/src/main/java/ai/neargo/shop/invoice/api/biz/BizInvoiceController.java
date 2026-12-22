package ai.neargo.shop.invoice.api.biz;

import ai.neargo.shop.auth.BizPerms;
import ai.neargo.shop.common.PageData;
import ai.neargo.shop.invoice.dto.InvoiceDtos.AllowanceReq;
import ai.neargo.shop.invoice.dto.InvoiceDtos.BuyerPreferenceReq;
import ai.neargo.shop.invoice.dto.InvoiceDtos.InvoiceQuery;
import ai.neargo.shop.invoice.dto.InvoiceDtos.InvoicePrintFactVO;
import ai.neargo.shop.invoice.dto.InvoiceDtos.InvoiceVO;
import ai.neargo.shop.invoice.dto.InvoiceDtos.ProviderCheckVO;
import ai.neargo.shop.invoice.dto.InvoiceDtos.UploadBacklogVO;
import ai.neargo.shop.invoice.dto.InvoiceDtos.IssueInvoiceReq;
import ai.neargo.shop.invoice.dto.InvoiceDtos.VoidInvoiceReq;
import ai.neargo.shop.invoice.service.InvoiceService;
import ai.neargo.shop.invoice.service.InvoiceTransmissionService;
import ai.neargo.shop.spi.invoice.InvoicePort.Buyer;
import ai.neargo.shop.spi.invoice.InvoicePort.Scope;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import org.springframework.context.annotation.Profile;
import java.util.List;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import ai.neargo.shop.invoice.dto.InvoiceDtos.ReissueReq;
import ai.neargo.shop.invoice.dto.InvoiceDtos.RevokeReq;

/**
 * B 端发票：按来源单开票、查询、作废、折让（TDD-发票模块 §2.1）。
 *
 * <p><b>为什么开票请求只收来源单号和买受人</b>：金额与明细由发票域向来源所有者读冻结事实，
 * 不让收银端决定发票开多少钱；主体与门店取自登录上下文，入参里不接受主体号。
 * 证明联打印与补印走打印中心 {@code /biz/print/requests}（来源类型 INVOICE），这里不重复一套。
 */
@Profile("api")
@RestController
@Validated
public class BizInvoiceController {
    private final InvoiceService invoices;
    private final InvoiceTransmissionService transmissions;

    public BizInvoiceController(InvoiceService invoices, InvoiceTransmissionService transmissions) {
        this.invoices = invoices;
        this.transmissions = transmissions;
    }

    /**
     * 业务动作已提交，{@code done} 是服务返回的结果；同步上传失败只记日志，任务留在库里由重试补发，
     * 不影响已完成的开立 / 作废。只有真做了同步上传（上传状态可能已变）才重读一次。
     */
    private InvoiceVO uploaded(Scope scope, InvoiceVO done, String type) {
        return transmissions.transmitAfterAction(scope, done.invoiceNo(), type)
                ? invoices.get(scope, done.invoiceNo()) : done;
    }

    @PreAuthorize("@perm.canBiz('" + BizPerms.INVOICE_ISSUE + "')")
    @PostMapping("/biz/invoices")
    public InvoiceVO issue(@Valid @RequestBody IssueInvoiceReq req) {
        var scope = BizInvoiceScope.current();
        var b = req.buyer();
        var buyer = b == null ? Buyer.consumer()
                : new Buyer(b.taxId(), b.name(), b.carrierType(), b.carrierId(), b.donateCode());
        var receipt = invoices.issue(scope, req.sourceType(), req.sourceNo(), buyer);
        transmissions.transmitAfterAction(scope, receipt.invoiceNo(), "ISSUE");
        return invoices.get(scope, receipt.invoiceNo());
    }

    /** 付款前记下买受人（载具 / 统编 / 捐赠）；主体打开自动开立时，付款成功即按它开票。 */
    @PreAuthorize("@perm.canBiz('" + BizPerms.INVOICE_ISSUE + "')")
    @PostMapping("/biz/invoices/buyer-preferences/update")
    public void updateBuyerPreference(@Valid @RequestBody BuyerPreferenceReq req) {
        var b = req.buyer();
        invoices.rememberBuyer(BizInvoiceScope.current(), req.sourceType(), req.sourceNo(),
                new Buyer(b.taxId(), b.name(), b.carrierType(), b.carrierId(), b.donateCode()));
    }

    /** @deprecated 用 {@code POST /biz/invoices/buyer-preferences/update}（TDD-零售接口方法合规） */
    @Deprecated
    @PreAuthorize("@perm.canBiz('" + BizPerms.INVOICE_ISSUE + "')")
    @PutMapping("/biz/invoices/buyer-preferences")
    public void rememberBuyer(@Valid @RequestBody BuyerPreferenceReq req) {
        updateBuyerPreference(req);
    }

    @PreAuthorize("@perm.canBiz('" + BizPerms.INVOICE_READ + "')")
    @GetMapping("/biz/invoices")
    public PageData<InvoiceVO> list(@Valid @ModelAttribute InvoiceQuery query) {
        return invoices.list(BizInvoiceScope.current(), query);
    }

    /** 本门店上传积压：待发、暂停、待人工、即将到期、已逾期（列表页顶部提示）。 */
    @PreAuthorize("@perm.canBiz('" + BizPerms.INVOICE_READ + "')")
    @GetMapping("/biz/invoices/upload-backlog")
    public UploadBacklogVO uploadBacklog() {
        return transmissions.backlog(BizInvoiceScope.current());
    }

    @PreAuthorize("@perm.canBiz('" + BizPerms.INVOICE_READ + "')")
    @GetMapping("/biz/invoices/{invoiceNo}")
    public InvoiceVO get(@PathVariable @Size(max = 64) String invoiceNo) {
        return invoices.get(BizInvoiceScope.current(), invoiceNo);
    }

    /** 本张发票可模拟打印的打印件（发票打印模拟页用其 factRef 生成 PDF，不出纸、不建正式打印任务）。 */
    @PreAuthorize("@perm.canBiz('" + BizPerms.INVOICE_READ + "')")
    @GetMapping("/biz/invoices/{invoiceNo}/print-facts")
    public List<InvoicePrintFactVO> printFacts(@PathVariable @Size(max = 64) String invoiceNo) {
        return invoices.printFacts(BizInvoiceScope.current(), invoiceNo);
    }

    @PreAuthorize("@perm.canBiz('" + BizPerms.INVOICE_VOID + "')")
    @PostMapping("/biz/invoices/{invoiceNo}/void")
    public InvoiceVO voidInvoice(@PathVariable @Size(max = 64) String invoiceNo,
            @Valid @RequestBody VoidInvoiceReq req) {
        var scope = BizInvoiceScope.current();
        return uploaded(scope, invoices.voidInvoice(scope, invoiceNo, req.reason()), "VOID");
    }

    /** 注销（TDD-发票-注销与同号重开）：开错了的票撤回，完成后可用原号码重开。与作废同属处置类权限。 */
    @PreAuthorize("@perm.canBiz('" + BizPerms.INVOICE_VOID + "')")
    @PostMapping("/biz/invoices/{invoiceNo}/revocation")
    public InvoiceVO revoke(@PathVariable @Size(max = 64) String invoiceNo,
            @Valid @RequestBody RevokeReq req) {
        return invoices.revoke(BizInvoiceScope.current(), invoiceNo, req.reason());
    }

    /** 同号重开：已注销的票用原号码重开一张；买受人不传沿用原票。返回新票。重开即开立，要开票权限。 */
    @PreAuthorize("@perm.canBiz('" + BizPerms.INVOICE_ISSUE + "')")
    @PostMapping("/biz/invoices/{invoiceNo}/reissue")
    public InvoiceVO reissue(@PathVariable @Size(max = 64) String invoiceNo,
            @Valid @RequestBody(required = false) ReissueReq req) {
        var b = req == null ? null : req.buyer();
        var buyer = b == null ? null : new Buyer(b.taxId(), b.name(), b.carrierType(), b.carrierId(), b.donateCode());
        var scope = BizInvoiceScope.current();
        return uploaded(scope, invoices.reissue(scope, invoiceNo, buyer), "REISSUE");
    }

    @PreAuthorize("@perm.canBiz('" + BizPerms.INVOICE_VOID + "')")
    @PostMapping("/biz/invoices/{invoiceNo}/allowances")
    public InvoiceVO allowance(@PathVariable @Size(max = 64) String invoiceNo,
            @Valid @RequestBody AllowanceReq req) {
        var scope = BizInvoiceScope.current();
        return uploaded(scope, invoices.allowance(scope, invoiceNo, req.amountMinor(), req.reason()), "ALLOWANCE");
    }

    @PreAuthorize("@perm.canBiz('" + BizPerms.INVOICE_VOID + "')")
    @PostMapping("/biz/invoices/{invoiceNo}/allowances/{allowanceNo}/void")
    public InvoiceVO voidAllowance(@PathVariable @Size(max = 64) String invoiceNo,
            @PathVariable @Size(max = 64) String allowanceNo, @Valid @RequestBody VoidInvoiceReq req) {
        var scope = BizInvoiceScope.current();
        return uploaded(scope, invoices.voidAllowance(scope, invoiceNo, allowanceNo, req.reason()),
                "ALLOWANCE_VOID");
    }

    /**
     * 向加值中心（鲸跃）查这张票的状态并对账：服务商已收到而本地未标送达的上传补记为已送达；
     * 不一致且无待补传时告警。会改上传任务状态，所以是 POST、要开票权限。
     */
    @PreAuthorize("@perm.canBiz('" + BizPerms.INVOICE_ISSUE + "')")
    @PostMapping("/biz/invoices/{invoiceNo}/provider-checks")
    public ProviderCheckVO checkWithProvider(@PathVariable @Size(max = 64) String invoiceNo) {
        return transmissions.checkWithProvider(BizInvoiceScope.current(), invoiceNo);
    }

    /**
     * 重传被服务商拒收、标为「待人工处理」的上传任务（开立 / 作废 / 折让）。报文不变，原样再发；
     * 用于修正了服务商侧问题（或确认是对方临时故障）之后。账号问题造成的暂停不走这里，核验账号即恢复。
     */
    @PreAuthorize("@perm.canBiz('" + BizPerms.INVOICE_ISSUE + "')")
    @PostMapping("/biz/invoices/{invoiceNo}/retransmissions")
    public InvoiceVO retransmit(@PathVariable @Size(max = 64) String invoiceNo) {
        var scope = BizInvoiceScope.current();
        transmissions.retry(scope, invoiceNo);   // 不是本店的票 retry 里直接 404
        return invoices.get(scope, invoiceNo);
    }
}
