package ai.neargo.shop.food.api.biz;

import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.auth.BizPerms;
import ai.neargo.shop.auth.SecurityUtils;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.food.api.FoodBizStoreScope;
import ai.neargo.shop.food.api.FoodRequestScopeValidator;
import ai.neargo.shop.food.config.ConditionalOnFoodWebEnabled;
import ai.neargo.shop.food.config.FoodWebAutoConfiguration.PolicyEnabled;
import ai.neargo.shop.food.dto.BatchCommands;
import ai.neargo.shop.food.dto.DiningCheckoutBenefit;
import ai.neargo.shop.food.dto.DiningCheckoutConfirm;
import ai.neargo.shop.food.dto.DiningCheckoutQuoteVO;
import ai.neargo.shop.food.dto.DiningManualDiscount;
import ai.neargo.shop.food.dto.DiningSettlementVO;
import ai.neargo.shop.food.service.DiningCheckoutService;
import ai.neargo.shop.spi.merchant.StaffOperatorPort;
import ai.neargo.shop.spi.user.StoreDirectoryPort;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.function.Supplier;
import org.springframework.context.annotation.Conditional;
import org.springframework.context.annotation.Profile;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/**
 * 结帐单（门店授权读）与后付一桌结帐（订单改造 V2）：结帐建一张门店订单，收款走通用的门店订单收款
 * （{@code /biz/store-orders/...}），这里不收钱。
 */
@RestController
@Profile("api")
@ConditionalOnFoodWebEnabled
@Conditional(PolicyEnabled.class)
@Validated
public class BizSettlementController {
    private final DiningCheckoutService service;
    private final FoodBizStoreScope scope;
    private final Supplier<StaffOperatorPort> operators;
    public BizSettlementController(DiningCheckoutService service, StoreDirectoryPort stores,
            FoodRequestScopeValidator validator, Supplier<StaffOperatorPort> operators) {
        this.service = service; this.scope = new FoodBizStoreScope(stores, validator); this.operators = operators;
    }

    /** 打折的权限在这里核：自己有改价权限的不用授权单；没有的要带，由结帐那一步核销 */
    private DiningCheckoutConfirm confirm(BizContext context, Long expectedDueMinor, DiningManualDiscount manual,
            String grantNo) {
        if (manual == null || context.can(BizPerms.ORDER_REPRICE))
            return expectedDueMinor == null ? null : DiningCheckoutConfirm.due(expectedDueMinor);
        if (grantNo == null)
            throw BizException.of(ErrorCode.BIZ_ROLE_FORBIDDEN, BizPerms.labelOf(BizPerms.ORDER_REPRICE));
        return new DiningCheckoutConfirm(expectedDueMinor, grantNo, GrantRequesters.staffNo(context, operators));
    }
    @GetMapping("/biz/x/food/settlements/{settlementNo}")
    @PreAuthorize("@perm.canBiz('" + BizPerms.ORDER_VIEW + "')")
    public DiningSettlementVO get(@PathVariable @NotBlank @Size(max = 32) String settlementNo, HttpServletRequest request) {
        var context = scope.current(request);
        return service.staffGet(context.merchantNo(), context.currentStoreNo(), SecurityUtils.currentUserNo(), settlementNo);
    }

    /**
     * 账单号放请求体（新接口不在路径里带编号）。其余可空，不带就按原价结（TDD-行业结账用活动和券 §2.3）；
     * 金额不收，由零售算好放在返回的 {@code dueMinor}、{@code discounts}。{@code expectedDueMinor} 是店员在试算里确认过的应收，
     * 只用来核对：不一样回 {@code PRICE_CHANGED}，这桌退回用餐中。{@code manual} 是人工折扣，没有改价权限的店员要带
     * 店长授权单 {@code grantNo}（{@code POST /biz/auth/manager-grants}，权限码 {@code biz:order:reprice}）。
     */
    public record CheckoutBody(@NotBlank @Size(max = 32) String checkNo, @Size(min = 1, max = 32) String memberNo,
            @Pattern(regexp = "AUTO|EXPLICIT|NONE") String activityMode,
            @Size(max = 20) List<@NotBlank @Size(max = 32) String> activityNos,
            @Size(min = 1, max = 32) String couponNo, @PositiveOrZero Long expectedDueMinor,
            @Valid DiningManualDiscount manual, @Size(min = 1, max = 32) String grantNo) {
        DiningCheckoutBenefit benefit() {
            return DiningCheckoutBenefit.of(memberNo, activityMode, activityNos, couponNo, manual);
        }
    }

    /** 订单改造 V2：后付一桌结帐，回结帐单（{@code storeOrderNo} 即要收款的门店订单）；同一 Idempotency-Key 重放回原单。
     * 能收银建单，或在桌边服务且能收款（服务员，不收现金）：即 建单 或（核销 且 收款），缺哪样报哪样。 */
    @PostMapping("/biz/x/food/checks/checkout")
    @PreAuthorize("@perm.canAnyBiz('" + BizPerms.ORDER_CREATE + "','" + BizPerms.VERIFY + "')"
            + " and @perm.canAnyBiz('" + BizPerms.ORDER_CREATE + "','" + BizPerms.PAY_COLLECT + "')")
    public DiningSettlementVO checkout(@RequestBody @Valid CheckoutBody body,
            @RequestHeader("Idempotency-Key") @NotBlank @Size(max = 128) String key, HttpServletRequest request) {
        var context = scope.current(request);
        return service.staffCheckout(context.merchantNo(), context.currentStoreNo(), SecurityUtils.currentUserNo(),
                body.checkNo(), key, body.benefit(),
                confirm(context, body.expectedDueMinor(), body.manual(), body.grantNo()));
    }

    /** 试算的入参：同结帐，没有要核对的应收 */
    public record QuoteBody(@NotBlank @Size(max = 32) String checkNo, @Size(min = 1, max = 32) String memberNo,
            @Pattern(regexp = "AUTO|EXPLICIT|NONE") String activityMode,
            @Size(max = 20) List<@NotBlank @Size(max = 32) String> activityNos,
            @Size(min = 1, max = 32) String couponNo, @Valid DiningManualDiscount manual) { }

    /** 结帐前试算（TDD-餐饮结帐折扣抹零与会员券 §3）：只读，不锁桌、不占券；权限同结帐。
     * 试算人工折扣不要授权，结帐时才核。 */
    @PostMapping("/biz/x/food/check/quote")
    @PreAuthorize("@perm.canAnyBiz('" + BizPerms.ORDER_CREATE + "','" + BizPerms.VERIFY + "')"
            + " and @perm.canAnyBiz('" + BizPerms.ORDER_CREATE + "','" + BizPerms.PAY_COLLECT + "')")
    public DiningCheckoutQuoteVO quote(@RequestBody @Valid QuoteBody body,
            HttpServletRequest request) {
        var context = scope.current(request);
        return service.staffQuote(context.merchantNo(), context.currentStoreNo(), SecurityUtils.currentUserNo(),
                body.checkNo(), DiningCheckoutBenefit.of(body.memberNo(), body.activityMode(), body.activityNos(),
                        body.couponNo(), body.manual()));
    }

    /** 店员后付外带结帐前试算：返回同整桌试算，{@code batchNo} 有值；只读，不锁批次、不占券，权限同结帐。 */
    @PostMapping("/biz/x/food/batch/settlement/quote")
    @PreAuthorize("@perm.canAnyBiz('" + BizPerms.ORDER_CREATE + "','" + BizPerms.VERIFY + "')"
            + " and @perm.canAnyBiz('" + BizPerms.ORDER_CREATE + "','" + BizPerms.PAY_COLLECT + "')")
    public DiningCheckoutQuoteVO batchQuote(@RequestBody @Valid BatchCommands.CheckoutQuote body,
            HttpServletRequest request) {
        var context = scope.current(request);
        return service.staffBatchQuote(context.merchantNo(), context.currentStoreNo(), SecurityUtils.currentUserNo(),
                body.batchNo(), body.version(), DiningCheckoutBenefit.of(body.memberNo(), body.activityMode(),
                        body.activityNos(), body.couponNo(), body.manual()));
    }

    /** 店员后付外带按批次结帐，权限同整桌结帐。 */
    @PostMapping("/biz/x/food/batch/settlement/create")
    @PreAuthorize("@perm.canAnyBiz('" + BizPerms.ORDER_CREATE + "','" + BizPerms.VERIFY + "')"
            + " and @perm.canAnyBiz('" + BizPerms.ORDER_CREATE + "','" + BizPerms.PAY_COLLECT + "')")
    public DiningSettlementVO batchCheckout(@RequestBody @Valid BatchCommands.Checkout body,
            @RequestHeader("Idempotency-Key") @NotBlank @Size(max = 128) String key, HttpServletRequest request) {
        var context = scope.current(request);
        return service.staffBatchCheckout(context.merchantNo(), context.currentStoreNo(),
                SecurityUtils.currentUserNo(), body.batchNo(), body.version(), key, DiningCheckoutBenefit.of(
                        body.memberNo(), body.activityMode(), body.activityNos(), body.couponNo(), body.manual()),
                confirm(context, body.expectedDueMinor(), body.manual(), body.grantNo()));
    }

    public record CancelBody(@NotBlank @Size(max = 32) String settlementNo, @NotNull @PositiveOrZero Long version,
            @NotBlank @Size(max = 64) String reason) { }

    /** 取消还没收钱的后付结帐（整桌与外带），权限同结帐；收过钱、正在收款的拒绝。重送已取消的回同一张，不用防重键。 */
    @PostMapping("/biz/x/food/settlement/cancel")
    @PreAuthorize("@perm.canAnyBiz('" + BizPerms.ORDER_CREATE + "','" + BizPerms.VERIFY + "')"
            + " and @perm.canAnyBiz('" + BizPerms.ORDER_CREATE + "','" + BizPerms.PAY_COLLECT + "')")
    public DiningSettlementVO cancel(@RequestBody @Valid CancelBody body, HttpServletRequest request) {
        var context = scope.current(request);
        return service.staffCancel(context.merchantNo(), context.currentStoreNo(), SecurityUtils.currentUserNo(),
                body.settlementNo(), body.version(), body.reason());
    }
}
