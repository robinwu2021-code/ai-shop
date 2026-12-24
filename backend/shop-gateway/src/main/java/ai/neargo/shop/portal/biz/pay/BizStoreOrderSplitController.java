package ai.neargo.shop.portal.biz.pay;

import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.auth.BizPerms;
import ai.neargo.shop.auth.SecurityUtils;
import ai.neargo.shop.trade.service.StoreOrderSplitService;
import ai.neargo.shop.trade.service.StoreOrderSplitService.PlanView;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.util.List;
import org.springframework.context.annotation.Profile;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * 门店订单分帐（餐饮点餐 M9 步骤 6）：把待付门店订单的剩余应付分成几份，之后按份出码
 * （{@code /biz/store-orders/collections} 带 {@code splitShareNo}）。单号都在请求体；门店取 {@link BizContext}，权限同收款
 * {@code mch:pay:collect}。
 */
@Profile("api")
@RestController
@Validated
public class BizStoreOrderSplitController {

    private final StoreOrderSplitService splits;

    public BizStoreOrderSplitController(StoreOrderSplitService splits) {
        this.splits = splits;
    }

    /**
     * @param mode    {@code BY_PERSON} 按人均分（给 persons）、{@code BY_AMOUNT} 按金额（给 amounts，合计等于剩余应付）、
     *                {@code BY_LINE} 按菜分（给 shares；服务费这类大家一起摊的行列在 proratedLineNos）
     */
    public record CreateBody(
            @NotBlank @Pattern(regexp = "[A-Za-z0-9_.:-]{1,64}") String storeOrderNo,
            @NotBlank @Pattern(regexp = "BY_PERSON|BY_AMOUNT|BY_LINE") String mode,
            @Min(2) @Max(20) Integer persons,
            @Size(max = 20) List<@NotNull @Positive Long> amounts,
            @Size(max = 20) List<@NotNull @Valid ShareBody> shares,
            @Size(max = 200) List<@NotNull @Positive Integer> proratedLineNos,
            @NotBlank @Size(max = 255) String reason) {
    }

    /** 按菜分时一个人承担的行 */
    public record ShareBody(@NotEmpty @Size(max = 200) List<@NotNull @Valid LineBody> lines) {
    }

    /** @param lineNo 门店订单详情 {@code lines[].lineNo} */
    public record LineBody(@NotNull @Positive Integer lineNo, @NotNull @Positive Integer quantity) {
    }

    public record GetBody(@NotBlank @Pattern(regexp = "[A-Za-z0-9_.:-]{1,64}") String storeOrderNo) {
    }

    public record CancelBody(@NotBlank @Pattern(regexp = "[A-Za-z0-9]{1,32}") String planNo,
            @NotBlank @Size(max = 255) String reason) {
    }

    @PreAuthorize("@perm.canBiz('" + BizPerms.PAY_COLLECT + "')")
    @PostMapping("/biz/store-orders/split-plans/create")
    public PlanView create(@RequestBody @Valid CreateBody body) {
        return splits.create(scope(), new StoreOrderSplitService.CreateCmd(body.storeOrderNo(), body.mode(),
                body.persons(), body.amounts(), body.shares() == null ? null : body.shares().stream()
                        .map(s -> s.lines().stream().map(l -> new StoreOrderSplitService.LineRef(l.lineNo(), l.quantity()))
                                .toList()).toList(), body.proratedLineNos(), body.reason()));
    }

    /** 当前已确认的方案；没有回 null。{@code GET /biz/store-orders/split-plan?storeOrderNo=} */
    @PreAuthorize("@perm.canBiz('" + BizPerms.PAY_COLLECT + "')")
    @GetMapping("/biz/store-orders/split-plan")
    public PlanView find(@Valid @ModelAttribute GetBody query) {
        return splits.current(scope(), query.storeOrderNo());
    }

    /** @deprecated 用 {@code GET /biz/store-orders/split-plan}，参数放查询串（TDD-零售接口方法合规） */
    @Deprecated
    @PreAuthorize("@perm.canBiz('" + BizPerms.PAY_COLLECT + "')")
    @PostMapping("/biz/store-orders/split-plans/get")
    public PlanView get(@RequestBody @Valid GetBody body) {
        return find(body);
    }

    @PreAuthorize("@perm.canBiz('" + BizPerms.PAY_COLLECT + "')")
    @PostMapping("/biz/store-orders/split-plans/cancel")
    public PlanView cancel(@RequestBody @Valid CancelBody body) {
        return splits.cancel(scope(), body.planNo(), body.reason());
    }

    private static StoreOrderSplitService.Scope scope() {
        return new StoreOrderSplitService.Scope(BizContext.requireMerchantNo(), BizContext.requireStoreNo(),
                SecurityUtils.currentUserNo());
    }
}
