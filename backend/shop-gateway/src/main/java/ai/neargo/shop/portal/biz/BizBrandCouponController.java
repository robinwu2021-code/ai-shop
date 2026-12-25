package ai.neargo.shop.portal.biz;

import ai.neargo.shop.merchantbridge.BrandMarketingApplicationService;
import ai.neargo.shop.merchantbridge.ManagementAccess;
import ai.neargo.shop.promotion.BrandMarketingAction;
import ai.neargo.shop.promotion.BrandMarketingCommandInputs.BrandCommand;
import ai.neargo.shop.promotion.dto.BrandCouponModels.IssueCoupon;
import ai.neargo.shop.promotion.dto.BrandCouponModels.PauseCoupon;
import ai.neargo.shop.promotion.dto.BrandCouponModels.PreviewAudience;
import ai.neargo.shop.promotion.dto.BrandCouponModels.PublishCoupon;
import ai.neargo.shop.promotion.dto.BrandCouponModels.SaveCoupon;
import jakarta.validation.Valid;
import java.util.Map;
import org.springframework.context.annotation.Profile;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 品牌券：建券、发布、暂停，按人群预览与发放。权限与防重同 {@link BizBrandMarketingController}。 */
@Profile("api")
@RestController
@RequestMapping("/biz/brand-marketing")
@PreAuthorize("@managementAccess.authenticated()")
public class BizBrandCouponController {

    private static final String KEY = "Idempotency-Key";

    private final ManagementAccess access;
    private final BrandMarketingApplicationService marketing;

    public BizBrandCouponController(ManagementAccess access, BrandMarketingApplicationService marketing) {
        this.access = access;
        this.marketing = marketing;
    }

    @GetMapping("/coupon/list")
    public Map<String, Object> coupons(@RequestParam String managementNo, @RequestParam String brandNo) {
        return Map.of("items", marketing.list(access.actor(), managementNo, brandNo, "coupons"));
    }

    @GetMapping("/coupon-issue/list")
    public Map<String, Object> couponIssues(@RequestParam String managementNo, @RequestParam String brandNo) {
        return Map.of("items", marketing.list(access.actor(), managementNo, brandNo, "coupon-issues"));
    }

    @PostMapping("/coupon/create")
    public Map<String, Object> saveCoupon(@Valid @RequestBody BrandCommand<SaveCoupon> body,
                                          @RequestHeader(KEY) String key) {
        return marketing.execute(access.actor(), body.managementNo(), body.brandNo(),
                BrandMarketingAction.SAVE_COUPON, body.payload(), body.expectedRevision(), key);
    }

    @PostMapping("/coupon/publish")
    public Map<String, Object> publishCoupon(@Valid @RequestBody BrandCommand<PublishCoupon> body,
                                             @RequestHeader(KEY) String key) {
        return marketing.execute(access.actor(), body.managementNo(), body.brandNo(),
                BrandMarketingAction.PUBLISH_COUPON, body.payload(), body.expectedRevision(), key);
    }

    @PostMapping("/coupon/pause")
    public Map<String, Object> pauseCoupon(@Valid @RequestBody BrandCommand<PauseCoupon> body,
                                           @RequestHeader(KEY) String key) {
        return marketing.execute(access.actor(), body.managementNo(), body.brandNo(),
                BrandMarketingAction.PAUSE_COUPON, body.payload(), body.expectedRevision(), key);
    }

    @PostMapping("/coupon-issue/preview")
    public Map<String, Object> previewAudience(@Valid @RequestBody BrandCommand<PreviewAudience> body,
                                               @RequestHeader(KEY) String key) {
        return marketing.execute(access.actor(), body.managementNo(), body.brandNo(),
                BrandMarketingAction.PREVIEW_AUDIENCE, body.payload(), body.expectedRevision(), key);
    }

    @PostMapping("/coupon-issue/create")
    public Map<String, Object> issueCoupon(@Valid @RequestBody BrandCommand<IssueCoupon> body,
                                           @RequestHeader(KEY) String key) {
        return marketing.execute(access.actor(), body.managementNo(), body.brandNo(),
                BrandMarketingAction.ISSUE_COUPON, body.payload(), body.expectedRevision(), key);
    }
}
