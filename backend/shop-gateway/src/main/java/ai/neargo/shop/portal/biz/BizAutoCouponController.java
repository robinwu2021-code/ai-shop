package ai.neargo.shop.portal.biz;

import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.auth.BizPerms;
import ai.neargo.shop.auth.SecurityUtils;
import ai.neargo.shop.promotion.dto.AutoCouponModels.AutoCouponSaveCmd;
import ai.neargo.shop.promotion.dto.AutoCouponModels.AutoCouponVO;
import ai.neargo.shop.promotion.service.AutoCouponService;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.context.annotation.Profile;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** 自动发券规则：生日、沉睡唤醒、复购。每种一条，默认关闭。 */
@Profile("api")
@RestController
public class BizAutoCouponController {

    private final AutoCouponService coupons;

    public BizAutoCouponController(AutoCouponService coupons) {
        this.coupons = coupons;
    }

    @PreAuthorize("@perm.canBiz('" + BizPerms.CAMPAIGN + "')")
    @GetMapping("/biz/auto-coupon/list")
    public List<AutoCouponVO> list() {
        return coupons.list(BizContext.requireMerchantNo());
    }

    @PreAuthorize("@perm.canBiz('" + BizPerms.CAMPAIGN + "')")
    @PostMapping("/biz/auto-coupon/update")
    public AutoCouponVO update(@RequestBody @Valid AutoCouponSaveCmd cmd) {
        return coupons.save(BizContext.requireMerchantNo(), cmd, SecurityUtils.currentUserNo());
    }
}
