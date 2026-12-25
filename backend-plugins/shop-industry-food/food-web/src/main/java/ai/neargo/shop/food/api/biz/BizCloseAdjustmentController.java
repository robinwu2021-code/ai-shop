package ai.neargo.shop.food.api.biz;

import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.auth.BizPerms;
import ai.neargo.shop.auth.SecurityUtils;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.food.api.FoodBizStoreScope;
import ai.neargo.shop.food.api.FoodRequestScopeValidator;
import ai.neargo.shop.food.api.FoodStaffNames;
import ai.neargo.shop.food.config.ConditionalOnFoodWebEnabled;
import ai.neargo.shop.food.config.FoodWebAutoConfiguration.PolicyEnabled;
import ai.neargo.shop.food.dto.BusinessCloseContracts.AdjustmentReq;
import ai.neargo.shop.food.dto.BusinessCloseContracts.AdjustmentVO;
import ai.neargo.shop.food.dto.BusinessCloseContracts.Approver;
import ai.neargo.shop.food.dto.BusinessCloseContracts.ApproversVO;
import ai.neargo.shop.food.dto.BusinessCloseContracts.CloseReq;
import ai.neargo.shop.food.dto.OperationVO;
import ai.neargo.shop.food.service.BusinessCloseService;
import ai.neargo.shop.spi.merchant.StaffOperatorPort;
import ai.neargo.shop.spi.merchant.StoreStaffPort;
import ai.neargo.shop.spi.merchant.StoreStaffPort.StoreStaff;
import ai.neargo.shop.spi.user.StoreDirectoryPort;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.util.List;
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

/**
 * 关帐后补记（TDD-餐饮关帐后补记）：只有财务能提，同意人从本店另一位能做日结的主管里选。
 * 这是提出者选的，被选的人没有确认过，记录里也这样写。
 */
@RestController
@Profile("api")
@ConditionalOnFoodWebEnabled
@Conditional(PolicyEnabled.class)
@Validated
public class BizCloseAdjustmentController {
    private static final String NO_OTHER_APPROVER = "NO_OTHER_APPROVER";

    private final BusinessCloseService service;
    private final FoodBizStoreScope scope;
    private final FoodStaffNames names;
    private final Supplier<StoreStaffPort> staff;
    private final Supplier<StaffOperatorPort> operators;

    public BizCloseAdjustmentController(BusinessCloseService service, StoreDirectoryPort stores,
            FoodRequestScopeValidator validator, FoodStaffNames names, Supplier<StoreStaffPort> staff,
            Supplier<StaffOperatorPort> operators) {
        this.service = service;
        this.scope = new FoodBizStoreScope(stores, validator);
        this.names = names;
        this.staff = staff;
        this.operators = operators;
    }

    /** 同意人不看页面当时的名单，提交时重新查一遍。 */
    @PostMapping("/biz/x/food/business-day/close/adjust")
    @PreAuthorize("@perm.canBiz('" + BizPerms.FINANCE + "')")
    public OperationVO adjust(@Valid @RequestBody AdjustmentReq body, @RequestHeader("Idempotency-Key") String key,
            HttpServletRequest request) {
        var c = scope.current(request);
        if (others(c).stream().noneMatch(one -> one.staffNo().equals(body.approverNo()))) {
            throw BizException.of(ErrorCode.FOOD_ADJUST_APPROVER_INVALID);
        }
        return service.adjust(c.merchantNo(), c.currentStoreNo(), SecurityUtils.currentUserNo(), body, key);
    }

    @PostMapping("/biz/x/food/business-day/close/adjustment/list")
    @PreAuthorize("@perm.canBiz('" + BizPerms.ORDER_VIEW + "')")
    public List<AdjustmentVO> adjustments(@Valid @RequestBody CloseReq body, HttpServletRequest request) {
        var c = scope.current(request);
        var rows = service.adjustments(c.merchantNo(), c.currentStoreNo(), SecurityUtils.currentUserNo(),
                body.closeNo());
        var staffNames = names.of(c.merchantNo(),
                rows.stream().flatMap(row -> Stream.of(row.proposerNo(), row.approverNo())).toList());
        return rows.stream().map(row -> row.withNames(staffNames)).toList();
    }

    @PostMapping("/biz/x/food/business-day/close/approver/list")
    @PreAuthorize("@perm.canBiz('" + BizPerms.FINANCE + "')")
    public ApproversVO approvers(HttpServletRequest request) {
        var c = scope.current(request);
        var others = others(c);
        var staffNames = names.of(c.merchantNo(), others.stream().map(StoreStaff::staffNo).toList());
        return new ApproversVO(
                others.stream().map(one -> new Approver(one.staffNo(), staffNames.get(one.staffNo()))).toList(),
                others.isEmpty() ? NO_OTHER_APPROVER : null);
    }

    /** 本店在职、能做日结的人（与签核认的两个码相同），去掉提出者自己。 */
    private List<StoreStaff> others(BizContext c) {
        var port = staff.get();
        // 查不到谁有权限、或没法认出提出者时不放行，不能让他选到自己
        if (port == null || operators.get() == null) throw BizException.of(ErrorCode.PRICING_OWNER_UNSUPPORTED);
        // 提出者在这家主体没有在职帐号时为空，那他本来就不在名单里
        String proposer = GrantRequesters.staffNoOrNull(c, operators);
        return Stream.of(BizPerms.FINANCE, BizPerms.STORE)
                .flatMap(perm -> port.staffWith(c.merchantNo(), c.currentStoreNo(), perm).stream())
                .filter(one -> !one.staffNo().equals(proposer))
                .distinct().toList();
    }
}
