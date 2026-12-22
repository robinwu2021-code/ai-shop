package ai.neargo.shop.invoice.api.biz;

import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.auth.BizPerms;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.invoice.dto.InvoiceDtos.NumberRangeReq;
import ai.neargo.shop.invoice.dto.InvoiceDtos.NumberRangeVO;
import ai.neargo.shop.invoice.dto.InvoiceDtos.ProviderRangeReq;
import ai.neargo.shop.invoice.dto.InvoiceDtos.ProviderOptionsVO;
import ai.neargo.shop.invoice.dto.InvoiceDtos.ProviderTrackUploadReq;
import ai.neargo.shop.invoice.dto.InvoiceDtos.ProviderTrackUploadVO;
import ai.neargo.shop.invoice.dto.InvoiceDtos.ProviderTracksVO;
import ai.neargo.shop.invoice.dto.InvoiceDtos.ProviderVerificationVO;
import ai.neargo.shop.invoice.dto.InvoiceDtos.RegimeProfileReq;
import ai.neargo.shop.invoice.dto.InvoiceDtos.RegimeProfileVO;
import ai.neargo.shop.invoice.service.InvoiceSetupService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import org.springframework.context.annotation.Profile;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * B 端发票设置：开通税制、登记字轨号段。主体级配置，仅持 {@code biz:invoice:setup} 的人可改。
 *
 * <p>QR 加密密钥与加值中心账号密码只能写不能读：响应里只回「是否已配置」，本身进 secret 模块。
 * 加值中心（鲸跃、汎宇）模式下号段由服务商配给：先核验账号，再按期取回号段；汎宇另可查配号方式、已下载字轨并上传下期字轨。
 */
@Profile("api")
@RestController
@Validated
public class BizInvoiceSetupController {

    private final InvoiceSetupService setup;

    public BizInvoiceSetupController(InvoiceSetupService setup) {
        this.setup = setup;
    }

    /** 店员可看（发票设置优化 S8）。 */
    @PreAuthorize("@perm.canBiz('" + BizPerms.INVOICE_READ + "')")
    @GetMapping("/biz/invoice-setup/profile")
    public RegimeProfileVO profile() {
        return setup.profile(BizInvoiceScope.current()).orElse(null);
    }

    @PreAuthorize("@perm.canBiz('" + BizPerms.INVOICE_SETUP + "')")
    @PostMapping("/biz/invoice-setup/profile/update")
    public RegimeProfileVO updateProfile(@Valid @RequestBody RegimeProfileReq req) {
        return setup.saveProfile(BizInvoiceScope.current(), req);
    }

    /** @deprecated 用 {@code POST /biz/invoice-setup/profile/update}（TDD-零售接口方法合规） */
    @Deprecated
    @PreAuthorize("@perm.canBiz('" + BizPerms.INVOICE_SETUP + "')")
    @PutMapping("/biz/invoice-setup/profile")
    public RegimeProfileVO saveProfile(@Valid @RequestBody RegimeProfileReq req) {
        return updateProfile(req);
    }

    /** 某市场商家可选的开票供应商（默认的排第一）；不传市场取系统默认市场。 */
    @PreAuthorize("@perm.canBiz('" + BizPerms.INVOICE_READ + "')")
    @GetMapping("/biz/invoice-setup/providers")
    public ProviderOptionsVO providers(@RequestParam(required = false) @Size(max = 16) String regimeCode) {
        return setup.providerOptions(regimeCode);
    }

    @PreAuthorize("@perm.canBiz('" + BizPerms.INVOICE_SETUP + "')")
    @GetMapping("/biz/invoice-setup/ranges")
    public List<NumberRangeVO> ranges(@RequestParam(required = false) String periodCode,
            @RequestParam(required = false) @Size(max = 32) String storeNo) {
        // 台湾发票 P1 S13：缺省只列当前门店能用的号段（本店专用 + 主体共用）；ALL = 全部门店
        var scope = BizInvoiceScope.current();
        return setup.ranges(scope, periodCode, listStore(scope.storeNo(), storeNo));
    }

    @PreAuthorize("@perm.canBiz('" + BizPerms.INVOICE_SETUP + "')")
    @PostMapping("/biz/invoice-setup/ranges")
    public NumberRangeVO addRange(@Valid @RequestBody NumberRangeReq req,
            @RequestHeader(value = "Idempotency-Key", required = false) @Size(max = 128) String idempotencyKey) {
        var scope = BizInvoiceScope.current();
        requireStoreAccess(req.storeNo());
        return setup.addRange(scope, req, idempotencyKey);
    }

    @PreAuthorize("@perm.canBiz('" + BizPerms.INVOICE_SETUP + "')")
    @PostMapping("/biz/invoice-setup/provider-verification")
    public ProviderVerificationVO verifyProvider() {
        return setup.verifyProvider(BizInvoiceScope.current());
    }

    /** 服务商侧某期配号方式与已下载字轨（汎宇 Z33 / Z31）；不传期别取当期。 */
    @PreAuthorize("@perm.canBiz('" + BizPerms.INVOICE_SETUP + "')")
    @GetMapping("/biz/invoice-setup/provider-tracks")
    public ProviderTracksVO providerTracks(@RequestParam(required = false) @Pattern(regexp = "\\d{5}") String periodCode,
            @RequestParam(required = false) @Size(max = 64) String accountNo) {
        return setup.providerTracks(BizInvoiceScope.current(), periodCode, accountNo);
    }

    /** 向服务商上传下一期字轨（汎宇 Z32）。 */
    @PreAuthorize("@perm.canBiz('" + BizPerms.INVOICE_SETUP + "')")
    @PostMapping("/biz/invoice-setup/provider-tracks")
    public ProviderTrackUploadVO uploadProviderTracks(@Valid @RequestBody ProviderTrackUploadReq req) {
        return setup.uploadProviderTracks(BizInvoiceScope.current(), req);
    }

    @PreAuthorize("@perm.canBiz('" + BizPerms.INVOICE_SETUP + "')")
    @PostMapping("/biz/invoice-setup/provider-ranges")
    public NumberRangeVO fetchProviderRange(@Valid @RequestBody(required = false) ProviderRangeReq req) {
        var scope = BizInvoiceScope.current();
        String storeNo = req == null ? null : req.storeNo();
        requireStoreAccess(storeNo);
        return setup.fetchProviderRange(scope, req == null ? null : req.periodCode(), storeNo,
                req == null ? null : req.accountNo());
    }

    /**
     * 号段列表的门店（CR-01）：不传 = 当前门店；{@code ALL} = 全主体，只给属主（店员的「全部」不是主体的全部）；
     * {@code '*'} 只列各店共用的号段；其余门店号必须是登录人能动的店（{@link BizContext#requireStoreAccess}）。
     */
    static String listStore(String current, String requested) {
        if (requested == null || requested.isBlank()) return current;
        if (ALL_STORES.equals(requested)) {
            if (!BizContext.current().owner()) throw BizException.of(ErrorCode.FORBIDDEN);
            return requested;
        }
        return SHARED_STORE.equals(requested) ? requested : BizContext.requireStoreAccess(requested);
    }

    /**
     * 请求体里的归属门店（CR-01）：服务层只校验门店属于主体，这里再校验登录人被授权到这家店 ——
     * 同主体只授权了 A 店的店员，不能以 B 店的名义登记或向厂商领字轨。
     * 不传（取当前门店）以及 {@code '*'} / {@code ALL}（服务层按「必须指定门店」拒绝）不在这里判。
     */
    static void requireStoreAccess(String requested) {
        if (requested == null || requested.isBlank() || SHARED_STORE.equals(requested)
                || ALL_STORES.equals(requested)) return;
        BizContext.requireStoreAccess(requested);
    }

    private static final String ALL_STORES = "ALL";
    private static final String SHARED_STORE = "*";
}
