package ai.neargo.shop.product.api.biz;

import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.auth.BizPerms;
import ai.neargo.shop.product.service.SaleRestrictionService;
import ai.neargo.shop.product.service.SaleRestrictionService.RestrictionVO;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Future;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import org.springframework.context.annotation.Profile;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/** 门店临时停售与限量（TDD-限量与临时停售 §2.6）。都针对请求头里选中的那家店。 */
@Profile("api")
@RestController
public class BizSaleRestrictionController {

    private final SaleRestrictionService service;

    public BizSaleRestrictionController(SaleRestrictionService service) {
        this.service = service;
    }

    /** 没过期的停售与限量，含之后几天的。收银、商品、库存三种岗位都要看，有其一即可 */
    @PreAuthorize("@perm.memberOfSelectedStore(#store) and @perm.canAnyBiz('" + BizPerms.GOODS + "','"
            + BizPerms.STOCK + "','" + BizPerms.ORDER_CREATE + "')")
    @GetMapping("/biz/sale-restriction/list")
    public List<RestrictionVO> list(@RequestHeader("X-Store-No") String store) {
        return service.list(BizContext.requireMerchantNo(), store);
    }

    /** 设停售；已经在停的改到期时刻与原因 */
    @PreAuthorize("@perm.memberOfSelectedStore(#store) and @perm.canBiz('" + BizPerms.GOODS + "')")
    @PostMapping("/biz/sale-restriction/pause/update")
    public void pause(@RequestHeader("X-Store-No") String store, @Valid @RequestBody PauseReq req) {
        service.pause(BizContext.requireMerchantNo(), store, req.skuNo(), req.expiresAt(), req.reason());
    }

    /** 解除停售；本来没停也成功 */
    @PreAuthorize("@perm.memberOfSelectedStore(#store) and @perm.canBiz('" + BizPerms.GOODS + "')")
    @PostMapping("/biz/sale-restriction/pause/cancel")
    public void resume(@RequestHeader("X-Store-No") String store, @Valid @RequestBody ResumeReq req) {
        service.resume(BizContext.requireMerchantNo(), store, req.skuNo());
    }

    /** 设某天的限量；已经设过的只改数量与原因 */
    @PreAuthorize("@perm.memberOfSelectedStore(#store) and @perm.canBiz('" + BizPerms.GOODS + "')")
    @PostMapping("/biz/sale-restriction/limit/update")
    public void limit(@RequestHeader("X-Store-No") String store, @Valid @RequestBody LimitReq req) {
        service.limit(BizContext.requireMerchantNo(), store, req.skuNo(), req.quantity(), req.businessDate(), req.reason());
    }

    /** 解除某天的限量；本来没设也成功 */
    @PreAuthorize("@perm.memberOfSelectedStore(#store) and @perm.canBiz('" + BizPerms.GOODS + "')")
    @PostMapping("/biz/sale-restriction/limit/cancel")
    public void unlimit(@RequestHeader("X-Store-No") String store, @Valid @RequestBody UnlimitReq req) {
        service.unlimit(BizContext.requireMerchantNo(), store, req.skuNo(), req.businessDate());
    }

    /** @param expiresAt 空 = 直到手动解除 */
    public record PauseReq(@NotBlank @Size(max = 32) String skuNo, @Future Instant expiresAt,
                           @Size(max = 255) String reason) {
    }

    public record ResumeReq(@NotBlank @Size(max = 32) String skuNo) {
    }

    /** @param businessDate 空 = 今天 */
    public record LimitReq(@NotBlank @Size(max = 32) String skuNo, @NotNull @Min(1) @Max(999_999) Integer quantity,
                           LocalDate businessDate, @Size(max = 255) String reason) {
    }

    /** @param businessDate 空 = 今天 */
    public record UnlimitReq(@NotBlank @Size(max = 32) String skuNo, LocalDate businessDate) {
    }
}
