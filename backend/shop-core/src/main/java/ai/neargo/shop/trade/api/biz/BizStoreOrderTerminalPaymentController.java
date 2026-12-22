package ai.neargo.shop.trade.api.biz;

import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.auth.SecurityUtils;
import ai.neargo.auth.store.SubjectKind;
import ai.neargo.shop.spi.merchant.StaffOperatorPort;
import ai.neargo.shop.trade.service.StoreTerminalPaymentService;
import ai.neargo.shop.trade.service.StoreTerminalPaymentService.AttemptView;
import ai.neargo.shop.trade.service.StoreTerminalPaymentService.CreateCmd;
import ai.neargo.shop.trade.service.StoreTerminalPaymentService.Scope;
import jakarta.validation.Valid;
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
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 门店销售单发起指定终端收款（TDD-门店销售单指定终端收款）：Pocket 建好销售单后，让本店某台 P3 收剩余应收。
 *
 * <p>响应直接给 {@code payOrderNo}：P3 拿它到支付服务刷卡，不按金额去待收列表里认单（两张同金额单不串）。
 * 成功以本服务为准：子单已付，或本端点 {@code refresh=true} 读到 SUCCEEDED。门店取 {@link BizContext}，入参不收门店。
 * 权限复用收银台的 {@code mch:pay:collect}（用户 2026-12-10 J-3）。
 */
@Profile("api")
@RestController
@Validated
public class BizStoreOrderTerminalPaymentController {

    private final StoreTerminalPaymentService payments;
    private final StaffOperatorPort operators;

    public BizStoreOrderTerminalPaymentController(StoreTerminalPaymentService payments, StaffOperatorPort operators) {
        this.payments = payments;
        this.operators = operators;
    }

    @PreAuthorize("@apiActionGuard.check()")
    @PostMapping("/biz/store-orders/{storeOrderNo}/terminal-payments")
    public AttemptView create(@PathVariable @Size(max = 64) String storeOrderNo,
            @RequestHeader("Idempotency-Key") @NotBlank @Size(max = 64) String key,
            @RequestBody @Valid CreateBody body) {
        return payments.create(scope(), storeOrderNo,
                new CreateCmd(key, body.terminalNo(), body.amountMinor(), body.currency(), body.method(),
                        body.splitShareNo()));
    }

    @PreAuthorize("@apiActionGuard.check()")
    @GetMapping("/biz/store-orders/{storeOrderNo}/terminal-payments")
    public List<AttemptView> list(@PathVariable @Size(max = 64) String storeOrderNo) {
        return payments.list(scope(), storeOrderNo);
    }

    @PreAuthorize("@apiActionGuard.check()")
    @GetMapping("/biz/store-orders/{storeOrderNo}/terminal-payments/{attemptNo}")
    public AttemptView get(@PathVariable @Size(max = 64) String storeOrderNo, @PathVariable @Size(max = 32) String attemptNo,
            @RequestParam(defaultValue = "false") boolean refresh) {
        return payments.get(scope(), storeOrderNo, attemptNo, refresh);
    }

    @PreAuthorize("@apiActionGuard.check()")
    @PostMapping("/biz/store-orders/{storeOrderNo}/terminal-payments/{attemptNo}/cancel")
    public AttemptView cancel(@PathVariable @Size(max = 64) String storeOrderNo, @PathVariable @Size(max = 32) String attemptNo) {
        return payments.cancel(scope(), storeOrderNo, attemptNo);
    }

    /**
     * 操作人记员工号（mch_account_no，06 号契约 §6.6），建单时带给支付服务。找不到在职帐号时留空，建单回
     * {@code PAY_OPERATOR_REQUIRED}（AS-A3），读不受影响；
     * 不拿会话主体号顶替（P3 review：主体号不是员工号，带给支付服务会被当成员工记账）。
     */
    private Scope scope() {
        String merchantNo = BizContext.requireMerchantNo();
        var user = SecurityUtils.requireUser();
        String staffNo = operators.staffNo(merchantNo, user.userNo(), user.subjectKind() == SubjectKind.MCH);
        return new Scope(merchantNo, BizContext.requireStoreNo(), staffNo);
    }

    /**
     * 不收 {@code productCode}（P3 刷卡任务书 S-5）：near-pay 建单不按产品码路由，产品在终端刷卡时才定
     * （终端 API {@code /card}）。旧客户端多送的字段按本仓库默认被忽略。
     * {@code method}（06 号契约 §7.2）：{@code CARD}（缺省）/ {@code WALLET_QR} 钱包扫码，落 {@code product_code}。
     * {@code splitShareNo}：分帐时收的是哪一份，应收改为这一份还没收的；空 = 整单剩余。
     */
    public record CreateBody(
            @NotBlank @Size(max = 64) @Pattern(regexp = "[A-Za-z0-9_.:-]{1,64}") String terminalNo,
            @Positive Long amountMinor,
            @NotNull @Pattern(regexp = "[A-Z]{3}") String currency,
            @Pattern(regexp = "CARD|WALLET_QR") String method,
            @Pattern(regexp = "[A-Za-z0-9]{1,32}") String splitShareNo) {
    }
}
