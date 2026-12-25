package ai.neargo.shop.portal.biz;

import ai.neargo.shop.merchantbridge.BrandMarketingApplicationService;
import ai.neargo.shop.merchantbridge.ManagementAccess;
import ai.neargo.shop.promotion.BrandMarketingAction;
import ai.neargo.shop.promotion.BrandMarketingCommandInputs.BrandCommand;
import ai.neargo.shop.promotion.BrandMarketingCommandInputs.GenerateStatement;
import ai.neargo.shop.promotion.BrandMarketingCommandInputs.PublishRule;
import ai.neargo.shop.promotion.BrandMarketingCommandInputs.SaveRule;
import ai.neargo.shop.promotion.BrandMarketingCommandInputs.StatementRevision;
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

/** 品牌优惠分摊：分摊规则与分摊账单。权限与防重同 {@link BizBrandMarketingController}。 */
@Profile("api")
@RestController
@RequestMapping("/biz/brand-marketing")
@PreAuthorize("@managementAccess.authenticated()")
public class BizBrandCostController {

    private static final String KEY = "Idempotency-Key";

    private final ManagementAccess access;
    private final BrandMarketingApplicationService marketing;

    public BizBrandCostController(ManagementAccess access, BrandMarketingApplicationService marketing) {
        this.access = access;
        this.marketing = marketing;
    }

    @GetMapping("/cost-rule/list")
    public Map<String, Object> costRules(@RequestParam String managementNo, @RequestParam String brandNo) {
        return Map.of("items", marketing.list(access.actor(), managementNo, brandNo, "cost-rules"));
    }

    @GetMapping("/cost-statement/list")
    public Map<String, Object> costStatements(@RequestParam String managementNo, @RequestParam String brandNo) {
        return Map.of("items", marketing.list(access.actor(), managementNo, brandNo, "cost-statements"));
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
