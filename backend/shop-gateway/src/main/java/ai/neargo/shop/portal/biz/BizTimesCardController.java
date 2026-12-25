package ai.neargo.shop.portal.biz;

import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.auth.BizPerms;
import ai.neargo.shop.auth.SecurityUtils;
import ai.neargo.shop.promotion.dto.TimesCardModels.TimesCardIssueFailureVO;
import ai.neargo.shop.promotion.dto.TimesCardModels.TimesCardSaveCmd;
import ai.neargo.shop.promotion.dto.TimesCardModels.TimesCardVO;
import ai.neargo.shop.promotion.service.TimesCardIssueService;
import ai.neargo.shop.promotion.service.TimesCardTemplateService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.util.List;
import org.springframework.context.annotation.Profile;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 次卡的定义，以及付清后没发出去的卡。查卡、扣次与兑换券同一个入口：{@link BizCouponController}。 */
@Profile("api")
@RestController
public class BizTimesCardController {

    private final TimesCardTemplateService cards;
    private final TimesCardIssueService issues;

    public BizTimesCardController(TimesCardTemplateService cards, TimesCardIssueService issues) {
        this.cards = cards;
        this.issues = issues;
    }

    @PreAuthorize("@perm.canBiz('" + BizPerms.CAMPAIGN + "')")
    @GetMapping("/biz/times-card/list")
    public List<TimesCardVO> list(@RequestParam(defaultValue = "false") boolean includeEnded) {
        return cards.list(BizContext.requireMerchantNo(), includeEnded);
    }

    @PreAuthorize("@perm.canBiz('" + BizPerms.CAMPAIGN + "')")
    @GetMapping("/biz/times-card/get")
    public TimesCardVO get(@RequestParam @NotBlank String cardNo) {
        return cards.get(BizContext.requireMerchantNo(), cardNo);
    }

    @PreAuthorize("@perm.canBiz('" + BizPerms.CAMPAIGN + "')")
    @PostMapping("/biz/times-card/create")
    public TimesCardVO create(@RequestBody @Valid TimesCardSaveCmd cmd) {
        cmd.storeNos().forEach(BizContext::requireStoreAccess);
        return cards.create(BizContext.requireMerchantNo(), cmd, SecurityUtils.currentUserNo());
    }

    @PreAuthorize("@perm.canBiz('" + BizPerms.CAMPAIGN + "')")
    @PostMapping("/biz/times-card/update")
    public TimesCardVO update(@RequestBody @Valid UpdateReq req) {
        req.card().storeNos().forEach(BizContext::requireStoreAccess);
        return cards.update(BizContext.requireMerchantNo(), req.cardNo(), req.card(), SecurityUtils.currentUserNo());
    }

    @PreAuthorize("@perm.canBiz('" + BizPerms.CAMPAIGN + "')")
    @PostMapping("/biz/times-card/status/update")
    public TimesCardVO setStatus(@RequestBody @Valid StatusReq req) {
        return cards.setStatus(BizContext.requireMerchantNo(), req.cardNo(), req.status());
    }

    /** 付清了却没发出去的次卡，只列自己能管的店 */
    @PreAuthorize("@perm.canBiz('" + BizPerms.CAMPAIGN + "')")
    @GetMapping("/biz/times-card/issue-failure/list")
    public List<TimesCardIssueFailureVO> issueFailures() {
        return issues.failures(BizContext.requireMerchantNo(), BizContext.current().allowedStoresOrAll());
    }

    /** 按订单现状再发一次；重复点不会多发 */
    @PreAuthorize("@perm.canBiz('" + BizPerms.CAMPAIGN + "')")
    @PostMapping("/biz/times-card/issue-failure/retry")
    public TimesCardIssueFailureVO retryIssue(@RequestBody @Valid RetryIssueReq req) {
        return issues.retry(BizContext.requireMerchantNo(), BizContext.current().allowedStoresOrAll(), req.issueNo());
    }

    public record RetryIssueReq(@NotBlank String issueNo) {
    }

    public record UpdateReq(@NotBlank String cardNo, @NotNull @Valid TimesCardSaveCmd card) {
    }

    public record StatusReq(@NotBlank String cardNo,
                            @NotBlank @Pattern(regexp = "ACTIVE|PAUSED|ENDED") String status) {
    }
}
