package ai.neargo.shop.portal.biz;

import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.auth.BizPerms;
import ai.neargo.shop.common.PageData;
import ai.neargo.shop.promotion.dto.PlatformSubsidyModels.MerchantScope;
import ai.neargo.shop.promotion.dto.PlatformSubsidyModels.SubsidyVO;
import ai.neargo.shop.promotion.service.PlatformSubsidyService;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.context.annotation.Profile;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 商家看平台补给自己的优惠：每单多少、哪个活动、有没有进结算单。 */
@Profile("api")
@RestController
public class BizPlatformSubsidyController {

    private final PlatformSubsidyService service;

    public BizPlatformSubsidyController(PlatformSubsidyService service) {
        this.service = service;
    }

    @PreAuthorize("@perm.canBiz('" + BizPerms.FINANCE + "')")
    @GetMapping("/biz/platform-subsidy/list")
    public PageData<SubsidyVO> list(@RequestParam(required = false) String storeOrderNo,
                                    @RequestParam(defaultValue = "1") @Min(1) long page,
                                    @RequestParam(defaultValue = "20") @Min(1) @Max(100) long size) {
        return service.listForMerchant(new MerchantScope(BizContext.requireMerchantNo(),
                BizContext.current().allowedStoresOrAll()), storeOrderNo, page, size);
    }
}
