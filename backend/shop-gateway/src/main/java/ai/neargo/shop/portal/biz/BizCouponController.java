package ai.neargo.shop.portal.biz;

import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.PageData;
import ai.neargo.shop.auth.BizPerms;
import ai.neargo.shop.auth.SecurityUtils;
import ai.neargo.shop.promotion.dto.CouponVOs.CouponIssueVO;
import ai.neargo.shop.promotion.dto.CouponVOs.CouponSaveCmd;
import ai.neargo.shop.promotion.dto.CouponVOs.CouponUsageVO;
import ai.neargo.shop.promotion.dto.CouponVOs.CouponVO;
import ai.neargo.shop.promotion.service.CouponGrantService;
import ai.neargo.shop.promotion.service.CouponRedeemService;
import ai.neargo.shop.promotion.service.CouponRedeemService.RedeemCommand;
import ai.neargo.shop.promotion.service.CouponTemplateService;
import ai.neargo.shop.promotion.service.CouponUsageService;
import ai.neargo.shop.spi.member.MemberQueryPort.AudienceItem;
import org.springframework.context.annotation.Profile;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestHeader;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 商家自己的券（P4）。
 *
 * <p><b>要 {@code biz:campaign}</b>：券是花钱的东西，与看会员（{@code biz:customer}）
 * 不是同一件事 —— 店员该能看名单，不该能发券。
 */
@Profile("api")
@RestController
public class BizCouponController {

    /** 建、改、停、看：会员营销库 ent_template（TDD-券迁移 P1） */
    private final CouponTemplateService templates;
    /** 发放与发放记录：会员营销库 ent_issue_batch / ent_grant / ent_instance */
    private final CouponGrantService grants;
    /** 到店核销：仍是旧券链，P3 迁走 */
    private final CouponRedeemService redeemService;
    private final CouponUsageService usages;

    public BizCouponController(CouponTemplateService templates, CouponGrantService grants,
                               CouponRedeemService redeemService, CouponUsageService usages) {
        this.templates = templates;
        this.grants = grants;
        this.redeemService = redeemService;
        this.usages = usages;
    }

    @PreAuthorize("@perm.canBiz('" + BizPerms.CAMPAIGN + "')")
    @GetMapping("/biz/coupons")
    public List<CouponVO> coupons(@RequestParam(defaultValue = "false") boolean includeEnded) {
        return templates.list(BizContext.requireMerchantNo(), includeEnded);
    }

    @PreAuthorize("@perm.canBiz('" + BizPerms.CAMPAIGN + "')")
    @GetMapping("/biz/coupons/{couponNo}")
    public CouponVO coupon(@PathVariable String couponNo) {
        return templates.detail(BizContext.requireMerchantNo(), couponNo);
    }

    /**
     * 建券 / 改券。<b>敞口在这一步就要算清</b>：折扣券必须封顶、
     * 发行量必须有数（定向发放除外）、预算非零时必须兜得住发行量 × 单张最大优惠。
     */
    @PreAuthorize("@perm.canBiz('" + BizPerms.CAMPAIGN + "')")
    @PostMapping("/biz/coupons")
    public CouponVO save(@RequestBody @Valid CouponSaveCmd cmd) {
        return templates.save(BizContext.requireMerchantNo(), cmd,
                SecurityUtils.currentUserNo());
    }

    /** 暂停 / 恢复 / 结束。**不动已经发到用户手上的券** —— 那是他已有的权益 */
    @PreAuthorize("@perm.canBiz('" + BizPerms.CAMPAIGN + "')")
    @PutMapping("/biz/coupons/{couponNo}/status")
    public CouponVO setStatus(@PathVariable String couponNo, @RequestBody @Valid StatusReq req) {
        return templates.setStatus(BizContext.requireMerchantNo(), couponNo, req.status());
    }

    /**
     * 按人群定向发券。
     *
     * <p>返回里的 {@code skipReasons} <b>必须显示在结果页上</b>：
     * 商家选了 37 个人、实发 25 张，只说「发放成功」的话，他会以为发出去 37 张 ——
     * 直到某个顾客说没收到。
     */
    @PreAuthorize("@perm.canBiz('" + BizPerms.CAMPAIGN + "')")
    @PostMapping("/biz/coupons/{couponNo}/issue")
    public CouponIssueVO issue(@PathVariable String couponNo, @RequestBody IssueReq req,
            @RequestHeader(value = "Idempotency-Key", required = false)
            @Pattern(regexp = "\\S(?:.{0,62}\\S)?") String requestKey) {
        return grants.issue(BizContext.requireMerchantNo(), couponNo, req.segmentNo(),
                req.audiences(), SecurityUtils.currentUserNo(), requestKey, Boolean.TRUE.equals(req.reachableOnly()));
    }

    /** 发放记录。留痕的消费方 —— 没有它，记了也没人看得到 */
    @PreAuthorize("@perm.canBiz('" + BizPerms.CAMPAIGN + "')")
    @GetMapping("/biz/coupon-issues")
    public List<CouponIssueVO> issues(@RequestParam(required = false) String couponNo) {
        return grants.issues(BizContext.requireMerchantNo(), couponNo);
    }

    /** 核销记录：每一笔用券，下单抵扣和到店核销都在。券详情页上只有合计 */
    @PreAuthorize("@perm.canBiz('" + BizPerms.CAMPAIGN + "')")
    @GetMapping("/biz/coupon/usage/list")
    public PageData<CouponUsageVO> usages(@RequestParam(required = false) String couponNo,
                                          @RequestParam(required = false) String storeNo,
                                          @RequestParam(required = false) Long from,
                                          @RequestParam(required = false) Long to,
                                          @RequestParam(defaultValue = "1") @Min(1) long page,
                                          @RequestParam(defaultValue = "20") @Min(1) @Max(100) long size) {
        return usages.list(BizContext.requireMerchantNo(), couponNo,
                storeNo == null ? null : BizContext.requireStoreAccess(storeNo), from, to, page, size);
    }

    // ------------------------------------------------------------------ 到店核销（P6）

    /**
     * 先看后核。<b>要 {@code biz:verify} 而不是 {@code biz:campaign}</b>：
     * 核销的人是收银台前的店员，建券的人是老板 —— 自提核销用的也是这个码，
     * 店员本来就在这条链路上，不新增培训成本。
     */
    @PreAuthorize("@perm.canBiz('" + BizPerms.VERIFY + "')")
    @GetMapping("/biz/coupon-redeem/{code}")
    public CouponRedeemService.RedeemView peek(@PathVariable String code) {
        return redeemService.peek(BizContext.requireMerchantNo(), code, BizContext.current().currentStoreNo());
    }

    /**
     * 核销。兑换券<b>不可撤销</b> —— 东西已经给出去了，端上那个按钮上要写这句话；次卡扣错了可以撤销
     * （{@link BizTimesCardController#cancelUsage}）。
     *
     * <p>3 秒内重复提交会返回上一次的结果（{@code duplicated=true}）而不是报错：
     * 报错会让店员以为刚才那下没成功，于是再按一次。
     */
    @PreAuthorize("@perm.canBiz('" + BizPerms.VERIFY + "')")
    @PostMapping("/biz/coupon-redeem")
    public CouponRedeemService.RedeemResult redeem(@RequestBody @Valid RedeemReq req) {
        /*
         * 门店取的是 requireStoreNo（取不到就 403），**不回落默认店**：
         * 核销记录上的门店是对账依据，落错一家的表现是「数字都对，只是不是那家店的」。
         */
        return redeemService.redeem(RedeemCommand.byCode(BizContext.requireMerchantNo(),
                BizContext.requireStoreNo(), SecurityUtils.currentUserNo(), req.code(),
                req.units() == null ? 1 : req.units(), req.goodsNo(), req.requestKey()));
    }

    /**
     * @param units      一次扣几次，不传为 1
     * @param goodsNo    次卡用在哪个商品；次卡限了不止一种商品时必填
     * @param requestKey 同一个键只扣一次；不传时 3 秒内重复点击算同一次
     */
    public record RedeemReq(@NotBlank String code, @Min(1) @Max(99) Integer units, @Size(max = 32) String goodsNo,
                            @Pattern(regexp = "\\S(?:.{0,62}\\S)?") String requestKey) {
    }

    public record StatusReq(@NotBlank @Pattern(regexp = "ACTIVE|PAUSED|ENDED") String status) {
    }

    /**
     * @param segmentNo 旧入参：一个人群号或预设键（@SLEEPING …）。旧版 App 还在传
     * @param audiences 新入参：受众项（取或）。给了就以它为准
     */
    public record IssueReq(String segmentNo, List<AudienceItem> audiences, Boolean reachableOnly) {
        public IssueReq {
            if (audiences != null && audiences.isEmpty() && (segmentNo == null || segmentNo.isBlank())) {
                throw BizException.of(ErrorCode.MEMBER_AUDIENCE_REQUIRED);
            }
        }
    }
}
