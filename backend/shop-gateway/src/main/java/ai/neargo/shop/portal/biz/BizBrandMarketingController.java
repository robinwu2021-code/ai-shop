package ai.neargo.shop.portal.biz;

import ai.neargo.shop.merchantbridge.BrandMarketingApplicationService;
import ai.neargo.shop.merchantbridge.ManagementAccess;
import ai.neargo.shop.promotion.BrandMarketingAction;
import ai.neargo.shop.promotion.BrandMarketingCommandInputs.BrandCommand;
import ai.neargo.shop.promotion.BrandMarketingCommandInputs.PauseActivity;
import ai.neargo.shop.promotion.BrandMarketingCommandInputs.PublishActivity;
import ai.neargo.shop.promotion.BrandOrderActivityInput;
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
 * 品牌活动、品牌上下文与命令结果；品牌券见 {@link BizBrandCouponController}，优惠分摊见 {@link BizBrandCostController}。
 * 一个地址一个动作，权限见 {@link BrandMarketingAction}，判在具体的品牌或费用主体上；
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
}
