package ai.neargo.shop.portal.biz;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.auth.BizPerms;
import ai.neargo.shop.commercebridge.MemberQueryScopeAuthority;
import ai.neargo.shop.common.PageData;
import ai.neargo.shop.member.dto.MemberVOs.IdleTagVO;
import ai.neargo.shop.member.dto.MemberVOs.MemberOrderVO;
import ai.neargo.shop.member.service.MemberIdleTagService;
import ai.neargo.shop.member.service.MemberPurchaseService;
import ai.neargo.shop.promotion.dto.CouponVOs.CounterCouponVO;
import ai.neargo.shop.promotion.service.CounterCouponService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import java.util.List;
import org.springframework.context.annotation.Profile;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 会员与消费：消费记录、柜台选券、按多久没来自动打标签（TDD-会员营销通用能力-会员接口）。 */
@Profile("api")
@RestController
public class BizMemberSaleController {

    /** 十年。再大没有意义，只会让规则永远不命中 */
    private static final int MAX_IDLE_DAYS = 3650;

    private final MemberPurchaseService purchases;
    private final CounterCouponService coupons;
    private final MemberIdleTagService idleTags;
    private final MemberQueryScopeAuthority queryScope;

    public BizMemberSaleController(MemberPurchaseService purchases, CounterCouponService coupons,
                                   MemberIdleTagService idleTags, MemberQueryScopeAuthority queryScope) {
        this.purchases = purchases;
        this.coupons = coupons;
        this.idleTags = idleTags;
        this.queryScope = queryScope;
    }

    /** 会员消费记录。不带门店看全主体的，要对每家店都有客户权限（与会员名单同口径） */
    @PreAuthorize("@perm.canBiz('" + BizPerms.CUSTOMER + "')")
    @GetMapping("/biz/member/order/list")
    public PageData<MemberOrderVO> orders(@RequestParam @NotBlank String memberNo,
                                          @RequestParam(required = false) String storeNo,
                                          @RequestParam(defaultValue = "1") @Min(1) long page,
                                          @RequestParam(defaultValue = "20") @Min(1) @Max(100) long size) {
        return DataScopeContext.executeWithoutScope(() -> {
            queryScope.require(storeNo);
            return purchases.orders(BizContext.requireMerchantNo(), storeNo, memberNo, page, size);
        });
    }

    /** 会员名下在当前门店此刻能用的券。权限与报价相同：选券的就是报价的那个人 */
    @PreAuthorize("@perm.canBiz('" + BizPerms.ORDER_CREATE + "')")
    @GetMapping("/biz/member/coupon/list")
    public List<CounterCouponVO> coupons(@RequestParam @NotBlank String memberNo) {
        return coupons.usable(BizContext.requireMerchantNo(), BizContext.requireStoreNo(), memberNo);
    }

    /** 设一个标签的沉睡天数并当场执行一次；{@code idleDays} 为空 = 停掉 */
    @PreAuthorize("@perm.canBiz('" + BizPerms.CUSTOMER + "')")
    @PostMapping("/biz/member-tag/idle-rule/update")
    public IdleTagVO saveIdleRule(@RequestBody @Valid IdleRuleReq req) {
        return DataScopeContext.executeWithoutScope(() -> {
            queryScope.require(null); // 标签是主体级对象
            return idleTags.saveRule(BizContext.requireMerchantNo(), req.tagNo(), req.idleDays());
        });
    }

    public record IdleRuleReq(@NotBlank String tagNo, @Min(1) @Max(MAX_IDLE_DAYS) Integer idleDays) {
    }
}
