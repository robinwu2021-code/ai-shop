package ai.neargo.shop.portal.biz;

import ai.neargo.shop.merchantbridge.BrandMarketingApplicationService;
import ai.neargo.shop.merchantbridge.ManagementAccess;
import ai.neargo.shop.promotion.BrandMarketingAction;
import ai.neargo.shop.promotion.BrandMarketingCommandInputs.BrandCommand;
import ai.neargo.shop.promotion.BrandMarketingCommandInputs.GenerateStatement;
import ai.neargo.shop.promotion.BrandMarketingCommandInputs.PauseActivity;
import ai.neargo.shop.promotion.BrandMarketingCommandInputs.PublishActivity;
import ai.neargo.shop.promotion.BrandMarketingCommandInputs.PublishRule;
import ai.neargo.shop.promotion.BrandMarketingCommandInputs.SaveRule;
import ai.neargo.shop.promotion.BrandMarketingCommandInputs.StatementRevision;
import ai.neargo.shop.promotion.BrandOrderActivityInput;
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

/**
 * 品牌活动、品牌券、优惠分摊。一个地址一个动作，权限见 {@link BrandMarketingAction}，判在具体的品牌或费用主体上；
 * 写操作都要带 {@code Idempotency-Key}，同键重放返回原来的结果。
 */
@Profile("api")
@RestController
@RequestMapping("/biz/brand-marketing")
@PreAuthorize("@managementAccess.authenticated()")
public class BizBrandMarketingController {

    private static final String KEY = "Idempotency-Key";

    private final ManagementAccess access;
    private final BrandMarketingApplicationService marketing;

    public BizBrandMarketingController(ManagementAccess access, BrandMarketingApplicationService marketing) {
        this.access = access;
        this.marketing = marketing;
    }

    @GetMapping("/context")
    public Map<String, Object> context(@RequestParam String managementNo, @RequestParam String brandNo) {
        return marketing.context(access.actor(), managementNo, brandNo);
    }

    @GetMapping("/activity/list")
    public Map<String, Object> activities(@RequestParam String managementNo, @RequestParam String brandNo) {
        return Map.of("items", marketing.list(access.actor(), managementNo, brandNo, "activities"));
    }

    @GetMapping("/coupon/list")
    public Map<String, Object> coupons(@RequestParam String managementNo, @RequestParam String brandNo) {
        return Map.of("items", marketing.list(access.actor(), managementNo, brandNo, "coupons"));
    }

    @GetMapping("/coupon-issue/list")
    public Map<String, Object> couponIssues(@RequestParam String managementNo, @RequestParam String brandNo) {
        return Map.of("items", marketing.list(access.actor(), managementNo, brandNo, "coupon-issues"));
    }

    @GetMapping("/cost-rule/list")
    public Map<String, Object> costRules(@RequestParam String managementNo, @RequestParam String brandNo) {
        return Map.of("items", marketing.list(access.actor(), managementNo, brandNo, "cost-rules"));
    }

    @GetMapping("/cost-statement/list")
    public Map<String, Object> costStatements(@RequestParam String managementNo, @RequestParam String brandNo) {
        return Map.of("items", marketing.list(access.actor(), managementNo, brandNo, "cost-statements"));
    }

    @GetMapping("/command/get")
    public Map<String, Object> result(@RequestParam String managementNo, @RequestParam String brandNo,
                                      @RequestParam String operationId) {
        return marketing.result(access.actor(), managementNo, brandNo, operationId);
    }

    @PostMapping("/activity/update")
    public Map<String, Object> saveActivity(@Valid @RequestBody BrandCommand<BrandOrderActivityInput> body,
                                            @RequestHeader(KEY) String key) {
        return marketing.execute(access.actor(), body.managementNo(), body.brandNo(),
                BrandMarketingAction.SAVE_ACTIVITY, body.payload(), body.expectedRevision(), key);
    }

    @PostMapping("/activity/publish")
    public Map<String, Object> publishActivity(@Valid @RequestBody BrandCommand<PublishActivity> body,
                                               @RequestHeader(KEY) String key) {
        return marketing.execute(access.actor(), body.managementNo(), body.brandNo(),
                BrandMarketingAction.PUBLISH_ACTIVITY, body.payload(), body.expectedRevision(), key);
    }

    @PostMapping("/activity/pause")
    public Map<String, Object> pauseActivity(@Valid @RequestBody BrandCommand<PauseActivity> body,
                                             @RequestHeader(KEY) String key) {
        return marketing.execute(access.actor(), body.managementNo(), body.brandNo(),
                BrandMarketingAction.PAUSE_ACTIVITY, body.payload(), body.expectedRevision(), key);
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

    @PostMapping("/cost-rule/create")
    public Map<String, Object> saveRule(@Valid @RequestBody BrandCommand<SaveRule> body,
                                        @RequestHeader(KEY) String key) {
        return marketing.execute(access.actor(), body.managementNo(), body.brandNo(),
                BrandMarketingAction.SAVE_RULE, body.payload(), body.expectedRevision(), key);
    }

    @PostMapping("/cost-rule/publish")
    public Map<String, Object> publishRule(@Valid @RequestBody BrandCommand<PublishRule> body,
                                           @RequestHeader(KEY) String key) {
        return marketing.execute(access.actor(), body.managementNo(), body.brandNo(),
                BrandMarketingAction.PUBLISH_RULE, body.payload(), body.expectedRevision(), key);
    }

    @PostMapping("/cost-statement/generate")
    public Map<String, Object> generateStatement(@Valid @RequestBody BrandCommand<GenerateStatement> body,
                                                 @RequestHeader(KEY) String key) {
        return marketing.execute(access.actor(), body.managementNo(), body.brandNo(),
                BrandMarketingAction.GENERATE_STATEMENT, body.payload(), body.expectedRevision(), key);
    }

    @PostMapping("/cost-statement/confirm")
    public Map<String, Object> confirmStatement(@Valid @RequestBody BrandCommand<StatementRevision> body,
                                                @RequestHeader(KEY) String key) {
        return marketing.execute(access.actor(), body.managementNo(), body.brandNo(),
                BrandMarketingAction.CONFIRM_STATEMENT, body.payload(), body.expectedRevision(), key);
    }

    @PostMapping("/cost-statement/cancel")
    public Map<String, Object> voidStatement(@Valid @RequestBody BrandCommand<StatementRevision> body,
                                             @RequestHeader(KEY) String key) {
        return marketing.execute(access.actor(), body.managementNo(), body.brandNo(),
                BrandMarketingAction.VOID_STATEMENT, body.payload(), body.expectedRevision(), key);
    }
}
