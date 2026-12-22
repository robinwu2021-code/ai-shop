package ai.neargo.shop.portal.biz;

import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.auth.BizPerms;
import ai.neargo.shop.auth.Realm;
import ai.neargo.shop.auth.SecurityUtils;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.PageData;
import ai.neargo.shop.promotion.dto.ActivityActor;
import ai.neargo.shop.promotion.dto.UnifiedActivityDefinition;
import ai.neargo.shop.promotion.dto.UnifiedActivityViews.ActivityView;
import ai.neargo.shop.promotion.dto.UnifiedActivityViews.SaveDraft;
import ai.neargo.shop.promotion.dto.UnifiedActivityViews.VersionView;
import ai.neargo.shop.promotion.service.ActivityVersionService;
import ai.neargo.shop.spi.entitlement.EntitlementDefinition.RedemptionScope;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import org.springframework.context.annotation.Profile;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 活动新模型（带版本）。固定地址都在 {@code /biz/unified-activity} 一个前缀下：{@code list}、{@code get}、
 * {@code update}、{@code status/update}、{@code publish}（TDD-零售接口方法合规 §2.4；命名按 java.md §4.1）。
 *
 * <p>早先与旧模型共用 {@code /biz/activities}，靠查询串 {@code model=unified} 分流；那几个写法还留着，已标弃用。
 * 分流条件只看查询串：{@code model} 放进 JSON 请求体会落到旧模型的处理器，所以新地址不再依赖它。
 */
@Profile("api")
@Validated
@RestController
@PreAuthorize("@perm.canBiz('" + BizPerms.CAMPAIGN + "')")
public class BizVersionedActivityController {
    private final ActivityVersionService activities;
    public BizVersionedActivityController(ActivityVersionService activities) { this.activities = activities; }

    @PreAuthorize("@perm.canBiz('" + BizPerms.CAMPAIGN + "')")
    @GetMapping("/biz/unified-activity/list")
    public PageData<ActivityView> find(@RequestParam(required = false) String scene,
            @RequestParam(required = false) String status, @RequestParam(defaultValue = "1") long page,
            @RequestParam(defaultValue = "20") long size) {
        return activities.list(actor(), scene, status, page, size);
    }

    @PreAuthorize("@perm.canBiz('" + BizPerms.CAMPAIGN + "')")
    @GetMapping("/biz/unified-activity/get")
    public ActivityView get(@RequestParam @NotBlank @Size(max = 64) String activityNo) {
        return activities.get(actor(), activityNo);
    }

    @PreAuthorize("@perm.canBiz('" + BizPerms.CAMPAIGN + "')")
    @PostMapping("/biz/unified-activity/update")
    public ActivityView saveDraft(@RequestBody @Valid DraftRequest command,
                                 @RequestHeader("Idempotency-Key") String key) {
        return activities.saveDraft(actor(), new SaveDraft(command.activityNo(), command.expectedRevision(),
                command.definition()), key);
    }

    /** 启停，活动号在请求体。 */
    @PreAuthorize("@perm.canBiz('" + BizPerms.CAMPAIGN + "')")
    @PostMapping("/biz/unified-activity/status/update")
    public ActivityView updateStatus(@RequestBody @Valid StatusUpdate command,
                                    @RequestHeader("Idempotency-Key") String key) {
        return activities.changeStatus(actor(), command.activityNo(), command.expectedRevision(),
                command.status(), command.reason(), key);
    }

    /** 发布，活动号在请求体。 */
    @PreAuthorize("@perm.canBiz('" + BizPerms.CAMPAIGN + "')")
    @PostMapping("/biz/unified-activity/publish")
    public VersionView publishDraft(@RequestBody @Valid PublishCommand command,
                                    @RequestHeader("Idempotency-Key") String key) {
        return activities.publish(actor(), command.activityNo(), command.expectedRevision(), key);
    }

    /** @deprecated 用 {@code GET /biz/unified-activity/list}（TDD-零售接口方法合规） */
    @Deprecated
    @PreAuthorize("@perm.canBiz('" + BizPerms.CAMPAIGN + "')")
    @GetMapping(value = "/biz/activities", params = "model=unified")
    public PageData<ActivityView> list(@RequestParam(required = false) String scene,
            @RequestParam(required = false) String status, @RequestParam(defaultValue = "1") long page,
            @RequestParam(defaultValue = "20") long size) {
        return find(scene, status, page, size);
    }

    /** @deprecated 用 {@code GET /biz/unified-activity/get?activityNo=}（TDD-零售接口方法合规） */
    @Deprecated
    @PreAuthorize("@perm.canBiz('" + BizPerms.CAMPAIGN + "')")
    @GetMapping(value = "/biz/activities/{activityNo}", params = "model=unified")
    public ActivityView detail(@PathVariable String activityNo) { return get(activityNo); }

    /** @deprecated 用 {@code POST /biz/unified-activity/update}（TDD-零售接口方法合规） */
    @Deprecated
    @PreAuthorize("@perm.canBiz('" + BizPerms.CAMPAIGN + "')")
    @PostMapping(value = "/biz/activities", params = "model=unified")
    public ActivityView save(@RequestBody @Valid DraftRequest command,
                            @RequestHeader("Idempotency-Key") String key) {
        return saveDraft(command, key);
    }

    /** @deprecated 用 {@code POST /biz/unified-activity/publish}，活动号放请求体（TDD-零售接口方法合规） */
    @Deprecated
    @PreAuthorize("@perm.canBiz('" + BizPerms.CAMPAIGN + "')")
    @PostMapping("/biz/activities/{activityNo}/publish")
    public VersionView publish(@PathVariable String activityNo, @RequestBody @Valid PublishRequest command,
                               @RequestHeader("Idempotency-Key") String key) {
        return activities.publish(actor(), activityNo, command.expectedRevision(), key);
    }

    /** @deprecated 用 {@code POST /biz/unified-activity/status/update}，活动号放请求体（TDD-零售接口方法合规） */
    @Deprecated
    @PreAuthorize("@perm.canBiz('" + BizPerms.CAMPAIGN + "')")
    @PutMapping(value = "/biz/activities/{activityNo}/status", params = "model=unified")
    public ActivityView status(@PathVariable String activityNo, @RequestBody @Valid StatusRequest command,
                               @RequestHeader("Idempotency-Key") String key) {
        return activities.changeStatus(actor(), activityNo, command.expectedRevision(),
                command.status(), command.reason(), key);
    }

    private static ActivityActor actor() {
        var user = SecurityUtils.requireUser();
        if (user.realm() != Realm.MERCHANT) throw BizException.of(ErrorCode.FORBIDDEN);
        return new ActivityActor(user.tenantNo(), BizContext.requireMerchantNo(), user.userNo(),
                BizContext.current().allowedStoresOrAll());
    }

    public record DraftRequest(@Size(max = 64) String activityNo, @PositiveOrZero Long expectedRevision,
            @Size(max = 100) String name, String scene,
            @NotBlank String templateCode, int templateVersion, @NotNull RedemptionScope storeParticipationScope,
            String audienceRef, @NotNull @Valid UnifiedActivityDefinition.Schedule schedule,
            @NotNull @Valid UnifiedActivityDefinition.Rule rule, Long quotaLimit, Long budgetLimitMinor,
            int perUserLimit, @NotBlank String currency) {
        UnifiedActivityDefinition definition() {
            return new UnifiedActivityDefinition(name, scene, templateCode, templateVersion,
                    storeParticipationScope, audienceRef, schedule, rule, quotaLimit,
                    budgetLimitMinor, perUserLimit, currency);
        }
    }
    public record PublishRequest(@NotNull @PositiveOrZero Long expectedRevision) { }
    /** {@link PublishRequest} 加上活动号。 */
    public record PublishCommand(@NotBlank @Size(max = 64) String activityNo,
                                 @NotNull @PositiveOrZero Long expectedRevision) { }
    public record StatusRequest(@NotNull @PositiveOrZero Long expectedRevision,
                                @NotBlank @Pattern(regexp = "RUNNING|PAUSED|ENDED") String status,
                                @NotBlank @Size(max = 500) String reason) { }
    /** {@link StatusRequest} 加上活动号。 */
    public record StatusUpdate(@NotBlank @Size(max = 64) String activityNo,
                               @NotNull @PositiveOrZero Long expectedRevision,
                               @NotBlank @Pattern(regexp = "RUNNING|PAUSED|ENDED") String status,
                               @NotBlank @Size(max = 500) String reason) { }
}
