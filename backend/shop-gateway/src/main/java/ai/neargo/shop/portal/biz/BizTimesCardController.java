package ai.neargo.shop.portal.biz;

import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.auth.BizPerms;
import ai.neargo.shop.auth.SecurityUtils;
import ai.neargo.shop.promotion.dto.TimesCardModels.TimesCardSaveCmd;
import ai.neargo.shop.promotion.dto.TimesCardModels.TimesCardVO;
import ai.neargo.shop.promotion.service.CouponRedeemService;
import ai.neargo.shop.promotion.service.CouponRedeemService.RedeemResult;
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

/** 次卡的定义，和扣错次数后的撤销。查卡、扣次与兑换券同一个入口：{@link BizCouponController}。 */
@Profile("api")
@RestController
public class BizTimesCardController {

    private final TimesCardTemplateService cards;
    private final CouponRedeemService redeems;

    public BizTimesCardController(TimesCardTemplateService cards, CouponRedeemService redeems) {
        this.cards = cards;
        this.redeems = redeems;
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

    /** 扣错了：撤销这一次，次数退回卡里。只能在扣次的那家店撤 */
    @PreAuthorize("@perm.canBiz('" + BizPerms.VERIFY + "')")
    @PostMapping("/biz/times-card/usage/cancel")
    public RedeemResult cancelUsage(@RequestBody @Valid UsageReq req) {
        return redeems.cancel(BizContext.requireMerchantNo(), BizContext.requireStoreNo(), req.usageNo(),
                SecurityUtils.currentUserNo());
    }

    public record UpdateReq(@NotBlank String cardNo, @NotNull @Valid TimesCardSaveCmd card) {
    }

    public record StatusReq(@NotBlank String cardNo,
                            @NotBlank @Pattern(regexp = "ACTIVE|PAUSED|ENDED") String status) {
    }

    public record UsageReq(@NotBlank String usageNo) {
    }
}
