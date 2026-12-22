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
     * @param mode    {@code BY_PERSON} 按人均分（给 persons）或 {@code BY_AMOUNT} 按金额（给 amounts，合计等于剩余应付）
     */
    public record CreateBody(
            @NotBlank @Pattern(regexp = "[A-Za-z0-9_.:-]{1,64}") String storeOrderNo,
            @NotBlank @Pattern(regexp = "BY_PERSON|BY_AMOUNT") String mode,
            @Min(2) @Max(20) Integer persons,
            @Size(max = 20) List<@Positive Long> amounts,
            @NotBlank @Size(max = 255) String reason) {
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
                body.persons(), body.amounts(), body.reason()));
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
