package ai.neargo.shop.trade.api.biz;

import ai.neargo.auth.store.SubjectKind;
import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.auth.BizPerms;
import ai.neargo.shop.auth.SecurityUtils;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.merchant.StaffOperatorPort;
import ai.neargo.shop.trade.order.DirectRefundGuard;
import ai.neargo.shop.trade.service.StoreTerminalRefundService;
import ai.neargo.shop.trade.service.StoreTerminalRefundService.CreateCmd;
import ai.neargo.shop.trade.service.StoreTerminalRefundService.RefundView;
import ai.neargo.shop.trade.service.StoreTerminalRefundService.ReturnCmd;
import ai.neargo.shop.trade.service.StoreTerminalRefundService.Scope;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import org.springframework.context.annotation.Profile;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 门店销售单的终端退款申请（06 号契约 §6.1、§6.11，TDD-POS统一登录与角色权限 S-7）。
 *
 * <p>权限：有 {@code mch:pay:refund} 直接放行；没有时凭店长授权单 {@code grantNo}（{@code POST /biz/auth/manager-grants}
 * 签出、对应同一权限码、只能用一次），否则 70006。查询给有退款或收款权限的人（店员凭授权单申请后也要能查结果）。
 * 门店取 {@link BizContext}，入参不收门店。
 *
 * <p>退回异常收款（P3 review B5）：收款尝试 EXCEPTION（钱收了但核对不过）时整笔退回，权限与授权单同申请，
 * 应答与之后的查询同退款申请（{@code GET .../terminal-refunds/{refundAttemptNo}}）。
 */
@Profile("api")
@RestController
@Validated
public class BizStoreOrderTerminalRefundController {

    private final StoreTerminalRefundService refunds;
    private final StaffOperatorPort operators;
    private final DirectRefundGuard guard;

    public BizStoreOrderTerminalRefundController(StoreTerminalRefundService refunds, StaffOperatorPort operators,
            DirectRefundGuard guard) {
        this.guard = guard;
        this.refunds = refunds;
        this.operators = operators;
    }

    @PreAuthorize("@perm.merchantAccount()")
    @PostMapping("/biz/store-orders/{storeOrderNo}/terminal-refunds")
    public RefundView create(@PathVariable @Size(max = 64) String storeOrderNo,
            @RequestHeader("Idempotency-Key") @NotBlank @Size(max = 64) String key,
            @RequestBody @Valid CreateBody body) {
        var scope = scope();
        guard.check(scope.entityNo(), scope.storeNo(), storeOrderNo);
        return refunds.create(scope, storeOrderNo, new CreateCmd(key, body.payOrderNo(), body.amountMinor(),
                body.kind(), body.reason(), body.grantNo()));
    }

    @PreAuthorize("@perm.merchantAccount()")
    @PostMapping("/biz/store-orders/{storeOrderNo}/terminal-payments/{attemptNo}/return")
    public RefundView returnException(@PathVariable @Size(max = 64) String storeOrderNo,
            @PathVariable @Size(max = 32) String attemptNo,
            @RequestHeader("Idempotency-Key") @NotBlank @Size(max = 64) String key,
            @RequestBody @Valid ReturnBody body) {
        return refunds.returnException(scope(), storeOrderNo, attemptNo, new ReturnCmd(key, body.reason(), body.grantNo()));
    }

    @PreAuthorize("@perm.merchantAccount()")
    @GetMapping("/biz/store-orders/{storeOrderNo}/terminal-refunds/{refundAttemptNo}")
    public RefundView get(@PathVariable @Size(max = 64) String storeOrderNo,
            @PathVariable @Size(max = 32) String refundAttemptNo,
            @RequestParam(defaultValue = "false") boolean refresh) {
        Scope scope = scope();
        if (!scope.canRefund() && !BizContext.current().can(BizPerms.PAY_COLLECT)) {
            throw BizException.of(ErrorCode.BIZ_ROLE_FORBIDDEN, BizPerms.labelOf(BizPerms.PAY_REFUND));
        }
        return refunds.get(scope, storeOrderNo, refundAttemptNo, refresh);
    }

    /**
     * 申请人记员工号（mch_account_no，06 号契约 §6.6）。找不到在职帐号时留空、不拿会话主体号顶替（P3 review）：
     * 申请时服务回 PAY_REFUND_OPERATOR_REQUIRED，读不受影响。
     */
    private Scope scope() {
        String merchantNo = BizContext.requireMerchantNo();
        var user = SecurityUtils.requireUser();
        String staffNo = operators.staffNo(merchantNo, user.userNo(), user.subjectKind() == SubjectKind.MCH);
        return new Scope(merchantNo, BizContext.requireStoreNo(), staffNo,
                BizContext.current().can(BizPerms.PAY_REFUND));
    }

    public record CreateBody(
            @NotBlank @Size(max = 100) String payOrderNo,
            @NotNull @Positive Long amountMinor,
            @NotNull @Pattern(regexp = "AUTO|VOID|REFUND") String kind,
            @Size(max = 128) String reason,
            @Size(max = 32) @Pattern(regexp = "[A-Za-z0-9_-]{1,32}") String grantNo) {
    }

    /** 金额固定为实收全额，不收 */
    public record ReturnBody(
            @Size(max = 128) String reason,
            @Size(max = 32) @Pattern(regexp = "[A-Za-z0-9_-]{1,32}") String grantNo) {
    }
}
