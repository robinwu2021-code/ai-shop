package ai.neargo.shop.portal.biz;

import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.merchantbridge.StoreRelinkPrecheck;
import ai.neargo.shop.merchant.service.StoreEntityClaimService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import org.springframework.context.annotation.Profile;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

/** Store-to-entity relink: a read-only precheck and the claim that moves the store under another owned entity. */
@RestController
@Profile("api")
@Validated
public class BizStoreEntityController {
    private final StoreRelinkPrecheck checks;
    private final StoreEntityClaimService claims;
    public BizStoreEntityController(StoreRelinkPrecheck checks, StoreEntityClaimService claims) { this.checks=checks;this.claims=claims; }

    /** 门店号走查询串，不传 = 所选门店（09-API设计 §0.6）；传了必须就是所选门店。 */
    @GetMapping("/biz/store/entity/relink-check")
    @PreAuthorize("@perm.canBiz('biz:store:admin')")
    public StoreRelinkPrecheck.Inspection check(
            @RequestParam(required=false) @Pattern(regexp="[A-Za-z0-9_-]{1,64}") String storeNo,
            @RequestHeader("X-Store-No") @NotBlank String selected,
            @RequestParam @Pattern(regexp="[A-Za-z0-9_-]{1,64}") String entityNo) {
        return inspect(storeNo==null?selected:storeNo,selected,entityNo);
    }
    /**
     * 旧路径，pocket/ai-shop-bapp 切换后删除（10-pocket接口对照表）。
     * @deprecated 用 {@code GET /biz/store/entity/relink-check}
     */
    @Deprecated
    @GetMapping("/biz/store/{storeNo}/entity/relink-check")
    @PreAuthorize("@perm.canBiz('biz:store:admin')")
    public StoreRelinkPrecheck.Inspection legacyCheck(
            @PathVariable @Pattern(regexp="[A-Za-z0-9_-]{1,64}") String storeNo,
            @RequestHeader("X-Store-No") @NotBlank String selected,
            @RequestParam @Pattern(regexp="[A-Za-z0-9_-]{1,64}") String entityNo) {
        return inspect(storeNo,selected,entityNo);
    }
    private StoreRelinkPrecheck.Inspection inspect(String storeNo,String selected,String entityNo) {
        var user=BizAuthController.personalUser();
        if (!storeNo.equals(selected) || !storeNo.equals(BizContext.requireStoreNo()))
            throw BizException.of(ErrorCode.FORBIDDEN);
        return checks.inspect(user.tenantNo(),user.userNo(),BizContext.requireMerchantNo(),storeNo,entityNo);
    }
    /** @param storeNo 不传 = 所选门店（09-API设计 §0.6）；传了必须就是所选门店 */
    public record ClaimRequest(@Pattern(regexp="[A-Za-z0-9_-]{1,64}") String storeNo,
            @NotBlank @Pattern(regexp="[A-Za-z0-9_-]{1,64}") String requestNo,
            @NotBlank @Pattern(regexp="[A-Za-z0-9_-]{1,64}") String entityNo,
            @NotNull @Min(0) Long expectedStoreVersion) {}
    @PostMapping("/biz/store/entity")
    @PreAuthorize("@perm.canBiz('biz:store:admin')")
    public StoreEntityClaimService.View claim(@RequestHeader("X-Store-No") @NotBlank String selected,
            @RequestBody @Valid ClaimRequest req) {
        return claimed(req.storeNo()==null?selected:req.storeNo(),selected,req);
    }
    /**
     * 旧路径，pocket/ai-shop-bapp 切换后删除（10-pocket接口对照表）。
     * @deprecated 用 {@code POST /biz/store/entity}
     */
    @Deprecated
    @PostMapping("/biz/store/{storeNo}/entity")
    @PreAuthorize("@perm.canBiz('biz:store:admin')")
    public StoreEntityClaimService.View legacyClaim(@PathVariable @Pattern(regexp="[A-Za-z0-9_-]{1,64}") String storeNo,
            @RequestHeader("X-Store-No") @NotBlank String selected,@RequestBody @Valid ClaimRequest req) {
        return claimed(storeNo,selected,req);
    }
    private StoreEntityClaimService.View claimed(String storeNo,String selected,ClaimRequest req) {
        var user=BizAuthController.personalUser();
        if(!storeNo.equals(selected)||!storeNo.equals(BizContext.requireStoreNo())) throw BizException.of(ErrorCode.FORBIDDEN);
        return claims.create(user.tenantNo(),user.userNo(),BizContext.requireMerchantNo(),storeNo,
                new StoreEntityClaimService.Command(req.requestNo(),req.entityNo(),req.expectedStoreVersion()));
    }

}
