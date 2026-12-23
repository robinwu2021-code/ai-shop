package ai.neargo.shop.product.api.biz;

import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.auth.BizPerms;
import ai.neargo.shop.product.service.SkuIdentityService;
import ai.neargo.shop.product.service.SkuIdentityService.BarcodeVO;
import ai.neargo.shop.spi.product.SkuCodeLookupPort;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.List;
import org.springframework.context.annotation.Profile;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 按码找商品，和一个 SKU 的多个条码（TDD-按码找商品）。绑定在 {@link BizSkuIdentityController}。 */
@Profile("api")
@RestController
@Validated
public class BizSkuBarcodeController {

    private final SkuCodeLookupPort lookup;
    private final SkuIdentityService service;

    public BizSkuBarcodeController(SkuCodeLookupPort lookup, SkuIdentityService service) {
        this.lookup = lookup;
        this.service = service;
    }

    /** 扫到一个码是本店哪件商品。收银、商品、库存三种岗位都要扫码，有其一即可；查不到是正常结果 */
    @PreAuthorize("@perm.memberOfSelectedStore(#store) and @perm.canAnyBiz('" + BizPerms.ORDER_CREATE + "','"
            + BizPerms.GOODS + "','" + BizPerms.STOCK + "')")
    @GetMapping("/biz/sku-identity/lookup")
    public SkuCodeLookupPort.Lookup lookup(@RequestHeader("X-Store-No") String store,
                                           @RequestParam @NotBlank @Size(max = 64) String code) {
        return lookup.find(BizContext.requireMerchantNo(), store, code);
    }

    /** 一个 SKU 在用的条码，主码在前 */
    @PreAuthorize("@perm.canBiz('" + BizPerms.GOODS + "')")
    @GetMapping("/biz/sku-identity/barcode/list")
    public List<BarcodeVO> barcodes(@RequestParam @NotBlank String skuNo) {
        return service.barcodes(BizContext.requireMerchantNo(), skuNo);
    }

    /** 解绑；已经不在用也是成功 */
    @PreAuthorize("@perm.canBiz('" + BizPerms.GOODS + "')")
    @PostMapping("/biz/sku-identity/barcode/delete")
    public void unbind(@Valid @RequestBody SkuCodeReq req) {
        service.unbindBarcode(BizContext.requireMerchantNo(), req.skuNo(), req.barcode());
    }

    /** 把一个已绑定的单品码设为主码 */
    @PreAuthorize("@perm.canBiz('" + BizPerms.GOODS + "')")
    @PostMapping("/biz/sku-identity/barcode/primary/update")
    public void setPrimary(@Valid @RequestBody SkuCodeReq req) {
        service.setPrimaryBarcode(BizContext.requireMerchantNo(), req.skuNo(), req.barcode());
    }

    public record SkuCodeReq(@NotBlank String skuNo, @NotBlank String barcode) {
    }
}
