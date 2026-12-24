package ai.neargo.shop.portal.biz;

import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.auth.BizPerms;
import ai.neargo.shop.auth.SecurityUtils;
import ai.neargo.shop.storedvalue.dto.StoredValueRechargeVOs.RechargeVO;
import ai.neargo.shop.storedvalue.entity.SvRecharge;
import ai.neargo.shop.storedvalue.service.StoredValueRechargeService;
import ai.neargo.shop.storedvalue.service.StoredValueRechargeService.CloseCmd;
import ai.neargo.shop.storedvalue.service.StoredValueRechargeService.CreateCmd;
import ai.neargo.shop.storedvalue.service.StoredValueRechargeService.ReceiveCmd;
import ai.neargo.shop.trade.support.CounterOperator;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.util.List;
import org.springframework.context.annotation.Profile;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 办理储值：建单、确认收款并入账、取消、撤销。 */
@Validated
@Profile("api")
@RestController
public class BizStoredValueRechargeController {

    private static final String STATUSES = "|" + SvRecharge.WAIT_COLLECTION + "|" + SvRecharge.SUBMITTED + "|"
            + SvRecharge.CREDITED + "|" + SvRecharge.CANCELLED + "|" + SvRecharge.REVERSING + "|" + SvRecharge.REVERSED;

    private final StoredValueRechargeService recharges;
    private final CounterOperator operator;

    public BizStoredValueRechargeController(StoredValueRechargeService recharges, CounterOperator operator) {
        this.recharges = recharges;
        this.operator = operator;
    }

    @PreAuthorize("@perm.canBiz('" + BizPerms.SV_RECHARGE_CREATE + "')")
    @PostMapping("/biz/stored-value/recharge/create")
    public RechargeVO create(@RequestBody @Valid CreateReq req) {
        return recharges.create(new CreateCmd(BizContext.requireMerchantNo(), BizContext.requireStoreNo(),
                SecurityUtils.currentUserNo(), req.requestId(), req.planNo(), req.customerRef(), req.memberNo()));
    }

    /** 店员确认收到钱；返回 {@code SUBMITTED} 表示钱已记下、余额稍后到账 */
    @PreAuthorize("@perm.canBiz('" + BizPerms.SV_RECHARGE_RECEIVE + "')")
    @PostMapping("/biz/stored-value/recharge/receive")
    public RechargeVO receive(@RequestBody @Valid ReceiveReq req) {
        return recharges.receive(new ReceiveCmd(BizContext.requireMerchantNo(), BizContext.requireStoreNo(),
                operator.currentNo(), req.rechargeNo(), req.method(), req.amountMinor(), req.note(),
                req.deviceNo()));
    }

    @PreAuthorize("@perm.canBiz('" + BizPerms.SV_RECHARGE_CREATE + "')")
    @PostMapping("/biz/stored-value/recharge/cancel")
    public RechargeVO cancel(@RequestBody @Valid CloseReq req) {
        return recharges.cancel(close(req));
    }

    /** 只能撤销一分都没用过的充值；钱由店员按原方式退给顾客 */
    @PreAuthorize("@perm.canBiz('" + BizPerms.SV_REFUND + "')")
    @PostMapping("/biz/stored-value/recharge/reverse")
    public RechargeVO reverse(@RequestBody @Valid CloseReq req) {
        return recharges.reverse(close(req));
    }

    @PreAuthorize("@perm.canBiz('" + BizPerms.SV_RECHARGE_READ + "')")
    @GetMapping("/biz/stored-value/recharge/get")
    public RechargeVO get(@RequestParam @NotBlank @Size(max = 32) String rechargeNo) {
        return recharges.get(BizContext.requireMerchantNo(), BizContext.requireStoreNo(), rechargeNo);
    }

    /**
     * 储值单列表，新的在前；离开页面后从这里找回待收款的单，免得重复建。
     *
     * @param storeNo 不传 = 当前门店；传了要是自己能管的店
     */
    @PreAuthorize("@perm.canBiz('" + BizPerms.SV_RECHARGE_READ + "')")
    @GetMapping("/biz/stored-value/recharge/list")
    public List<RechargeVO> list(@RequestParam(required = false) @Size(max = 32) String storeNo,
                                 @RequestParam(required = false) @Size(max = 32) String memberNo,
                                 @RequestParam(required = false) @Pattern(regexp = STATUSES) String status,
                                 @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return recharges.list(BizContext.requireMerchantNo(), BizContext.requestedStore(storeNo), memberNo, status,
                size);
    }

    private CloseCmd close(CloseReq req) {
        return new CloseCmd(BizContext.requireMerchantNo(), BizContext.requireStoreNo(),
                operator.currentNo(), req.rechargeNo(), req.reason());
    }

    /** {@code customerRef}（扫会员码得到）与 {@code memberNo} 二选一 */
    public record CreateReq(@NotBlank @Size(max = 64) String requestId, @NotBlank @Size(max = 32) String planNo,
                            @Size(max = 512) String customerRef, @Size(max = 32) String memberNo) {
    }

    public record ReceiveReq(@NotBlank @Size(max = 32) String rechargeNo,
                             @NotBlank @Pattern(regexp = "CASH|TRANSFER") String method,
                             @NotNull @Positive Long amountMinor, @Size(max = 200) String note,
                             @Size(max = 64) String deviceNo) {
    }

    public record CloseReq(@NotBlank @Size(max = 32) String rechargeNo, @NotBlank @Size(max = 200) String reason) {
    }
}
