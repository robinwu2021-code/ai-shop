package ai.neargo.shop.food.api.biz;

import ai.neargo.auth.store.SubjectKind;
import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.auth.BizPerms;
import ai.neargo.shop.auth.SecurityUtils;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.PageData;
import ai.neargo.shop.food.api.FoodBizStoreScope;
import ai.neargo.shop.food.api.FoodRequestScopeValidator;
import ai.neargo.shop.food.api.FoodStaffNames;
import ai.neargo.shop.food.config.ConditionalOnFoodWebEnabled;
import ai.neargo.shop.food.config.FoodWebAutoConfiguration.PolicyEnabled;
import ai.neargo.shop.food.dto.CheckGiftContracts.GiftReq;
import ai.neargo.shop.food.dto.CheckGiftContracts.GiftResultVO;
import ai.neargo.shop.food.dto.CheckGiftContracts.GiftVO;
import ai.neargo.shop.food.dto.CheckGiftContracts.ListReq;
import ai.neargo.shop.food.dto.CheckGiftContracts.RevokeReq;
import ai.neargo.shop.food.service.CheckGiftService;
import ai.neargo.shop.spi.merchant.StaffOperatorPort;
import ai.neargo.shop.spi.user.StoreDirectoryPort;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.function.Supplier;
import java.util.stream.Stream;
import org.springframework.context.annotation.Conditional;
import org.springframework.context.annotation.Profile;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/** 赠菜：赠、撤、查（TDD-餐饮赠菜合并与按份拆 §3.4）。 */
@RestController
@Profile("api")
@ConditionalOnFoodWebEnabled
@Conditional(PolicyEnabled.class)
@Validated
public class BizCheckGiftController {
    private final CheckGiftService service;
    private final FoodBizStoreScope scope;
    private final Supplier<StaffOperatorPort> operators;
    private final FoodStaffNames names;

    public BizCheckGiftController(CheckGiftService service, StoreDirectoryPort stores,
            FoodRequestScopeValidator validator, Supplier<StaffOperatorPort> operators, FoodStaffNames names) {
        this.service = service;
        this.scope = new FoodBizStoreScope(stores, validator);
        this.operators = operators;
        this.names = names;
    }

    @PostMapping("/biz/x/food/check/gift/create")
    @PreAuthorize("@perm.canBiz('" + BizPerms.VERIFY + "')")
    public GiftResultVO gift(@Valid @RequestBody GiftReq req,
            @RequestHeader("Idempotency-Key") @NotBlank @Size(max = 128) String key, HttpServletRequest request) {
        var context = scope.current(request);
        return service.gift(context.merchantNo(), context.currentStoreNo(), SecurityUtils.currentUserNo(), req,
                requester(context, req.grantNo()), key);
    }

    @PostMapping("/biz/x/food/check/gift/revoke")
    @PreAuthorize("@perm.canBiz('" + BizPerms.VERIFY + "')")
    public GiftResultVO revoke(@Valid @RequestBody RevokeReq req,
            @RequestHeader("Idempotency-Key") @NotBlank @Size(max = 128) String key, HttpServletRequest request) {
        var context = scope.current(request);
        return service.revoke(context.merchantNo(), context.currentStoreNo(), SecurityUtils.currentUserNo(), req,
                requester(context, req.grantNo()), key);
    }

    @PostMapping("/biz/x/food/gift/list")
    @PreAuthorize("@perm.canBiz('" + BizPerms.ORDER_VIEW + "')")
    public PageData<GiftVO> list(@Valid @RequestBody ListReq req, HttpServletRequest request) {
        var context = scope.current(request);
        var page = service.list(context.merchantNo(), context.currentStoreNo(), SecurityUtils.currentUserNo(), req);
        var staff = names.of(context.merchantNo(), page.records().stream()
                .flatMap(g -> Stream.of(g.operatorNo(), g.approverNo(), g.revokedBy(), g.revokeApproverNo())).toList());
        return PageData.of(page.records().stream().map(g -> g.withNames(staff)).toList(), page.total(), page.page(),
                page.size());
    }

    /** 自己有改价权限的不用授权单，回空；没有的要带，回申请人的员工号给服务核销 */
    private String requester(BizContext context, String grantNo) {
        if (context.can(BizPerms.ORDER_REPRICE)) return null;
        if (grantNo == null)
            throw BizException.of(ErrorCode.BIZ_ROLE_FORBIDDEN, BizPerms.labelOf(BizPerms.ORDER_REPRICE));
        var user = SecurityUtils.requireUser();
        var port = operators.get();
        if (port == null) throw BizException.of(ErrorCode.PRICING_OWNER_UNSUPPORTED);
        String staffNo = port.staffNo(context.merchantNo(), user.userNo(), user.subjectKind() == SubjectKind.MCH);
        if (staffNo == null) throw BizException.of(ErrorCode.FORBIDDEN);
        return staffNo;
    }
}
