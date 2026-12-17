package ai.neargo.shop.portal.mp;

import ai.neargo.shop.auth.SecurityUtils;
import ai.neargo.shop.paybridge.CouponBestAppService;
import ai.neargo.shop.marketing.coupon.CouponService;
import ai.neargo.shop.marketing.coupon.dto.CouponVO;
import ai.neargo.shop.marketing.coupon.dto.UserCouponVO;
import ai.neargo.shop.promotion.dto.CouponVOs.CustomerCoupon;
import ai.neargo.shop.promotion.dto.CouponVOs.HeldCoupon;
import ai.neargo.shop.promotion.entity.PmtCoupon;
import ai.neargo.shop.promotion.service.CouponGrantService;
import ai.neargo.shop.promotion.service.CouponWalletService;
import ai.neargo.shop.spi.user.MerchantQueryPort;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import jakarta.validation.constraints.Pattern;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * C 端领券：领券中心、领券、我的券、最优券试算（[API 清单 §2.7]）。
 *
 * <p>券在会员营销库（TDD-券迁移）。<b>返回形状沿用老契约</b>（{@code CouponVO / UserCouponVO / BestResult}），端上不用改。
 */
@Profile("api")
@RestController
public class MpCouponCenterController {

    private final CouponWalletService wallet;
    private final CouponGrantService grants;
    private final CouponBestAppService best;
    private final MerchantQueryPort merchantPort;

    public MpCouponCenterController(CouponWalletService wallet, CouponGrantService grants, CouponBestAppService best,
                                    MerchantQueryPort merchantPort) {
        this.wallet = wallet;
        this.grants = grants;
        this.best = best;
        this.merchantPort = merchantPort;
    }

    /** 领券中心。游客也能看 —— 看到有券才有注册动机。 */
    @GetMapping("/mp/coupon")
    public List<CouponVO> center() {
        return wallet.center(SecurityUtils.currentUserNoOrNull()).stream()
                .map(c -> toVO(c, c.startAt(), c.endAt())).toList();
    }

    @PostMapping("/mp/coupon/{couponNo}/receive")
    public UserCouponVO receive(@PathVariable String couponNo,
            @RequestHeader(value = "Idempotency-Key", required = false)
            @Pattern(regexp = "\\S(?:.{0,62}\\S)?") String requestKey) {
        String userNo = SecurityUtils.currentUserNo();
        return toVO(wallet.held(userNo, grants.claim(userNo, couponNo, requestKey)));
    }

    /** 下单可抵扣的券。到店核销的券不在这里 —— 它们在 /mp/my-coupons */
    @GetMapping("/mp/coupon/mine")
    public List<UserCouponVO> mine() {
        return wallet.held(SecurityUtils.currentUserNo()).stream().map(this::toVO).toList();
    }

    /** 最优券试算。能不能用、减多少只问下单那一个实现，两处各算一次会出现「试算说能减、下单不减」 */
    @PostMapping("/mp/coupon/best")
    public CouponService.BestResult best(@RequestBody BestReq req) {
        List<CouponService.Item> items = req.items() == null ? List.of() : req.items().stream()
                .map(i -> new CouponService.Item(i.goodsNo(), i.skuNo(), i.qty())).toList();
        return best.best(SecurityUtils.currentUserNo(),items,mine());
    }

    public record BestReq(List<Item> items) {
        public record Item(String goodsNo, String skuNo, int qty) {
        }
    }

    // ---- 会员营销库的券 → 老契约形状

    private UserCouponVO toVO(HeldCoupon h) {
        return new UserCouponVO(h.userCouponNo(), toVO(h.coupon(), h.receivedAt(), h.expireAt()),
                h.status(), h.usableNow(), h.receivedAt(), h.usedAt());
    }

    /**
     * 新券映射成 C 端的 {@code Coupon}：现金券 = 满减（面额、门槛直接对应），
     * 折扣券 = 折扣（万分比单位两边相同，封顶对应 maxDiscount）。
     * 有效期：模板上看窗口；手里那张看领取时算好的到期时刻。
     */
    private CouponVO toVO(CustomerCoupon c, long startAt, long endAt) {
        boolean percent = PmtCoupon.PERCENT.equals(c.benefitMode());
        long end = endAt > 0 ? endAt
                : c.validDays() == null ? 0L : System.currentTimeMillis() + c.validDays() * 86_400_000L;
        return new CouponVO(c.couponNo(), c.title(), percent ? "DISCOUNT" : "FULL_CUT",
                percent ? 0L : c.benefitValue(), percent ? (int) c.benefitValue() : 0,
                c.minAmountMinor(), c.capMinor(),
                c.funder(), c.entityNo(),
                startAt, end, c.remain(), c.received(), c.status(), scopeDescOf(c.entityNo()));
    }

    private String scopeDescOf(String entityNo) {
        if (entityNo == null || entityNo.isBlank() || "PLATFORM".equals(entityNo)) {
            return "全平台可用";
        }
        return "仅限" + merchantPort.find(entityNo).map(MerchantQueryPort.MerchantBrief::merchantName)
                .orElse(entityNo);
    }
}
