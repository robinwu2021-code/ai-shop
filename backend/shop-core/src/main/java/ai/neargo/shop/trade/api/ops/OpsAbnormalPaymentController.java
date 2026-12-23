package ai.neargo.shop.trade.api.ops;

import ai.neargo.shop.auth.Perms;
import ai.neargo.shop.auth.SecurityUtils;
import ai.neargo.shop.trade.service.AbnormalPaymentService;
import ai.neargo.shop.trade.service.AbnormalPaymentService.Item;
import ai.neargo.shop.trade.service.AbnormalPaymentService.Result;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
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

/** 全平台的异常收款待办（重复款、多收、自动退失败停下来的晚到款），支付运营端「重复收款」页用（权限与那边的「退款确认」页一致）；确认后原路退 */
@Profile("ops")
@RestController
@Validated
public class OpsAbnormalPaymentController {

    private final AbnormalPaymentService payments;
    private final ai.neargo.shop.spi.platform.AuditLogPort audit;

    public OpsAbnormalPaymentController(AbnormalPaymentService payments, ai.neargo.shop.spi.platform.AuditLogPort audit) {
        this.payments = payments;
        this.audit = audit;
    }

    /** {@code status}：PENDING 待退回（默认，最早的在前）/ RETURNED 已退回 */
    @GetMapping("/ops/abnormal-payments")
    @PreAuthorize("@perm.can('" + Perms.PAY_ORDER_VIEW + "')")
    public List<Item> list(@RequestParam(defaultValue = "PENDING") @Pattern(regexp = "PENDING|RETURNED") String status,
            @RequestParam(defaultValue = "100") @Min(1) @Max(200) int limit) {
        return payments.list(null, null, "RETURNED".equals(status), limit);
    }

    @PostMapping("/ops/abnormal-payments/return")
    @PreAuthorize("@perm.can('" + Perms.PAY_ORDER_COMPENSATE + "')")
    public Result confirm(@RequestBody @Valid ReturnBody body) {
        var r = payments.confirm(null, null, body.payOrderNo(), SecurityUtils.requireUser().userNo());
        audit.record("ABNORMAL_PAYMENT_RETURN", body.payOrderNo(), r.returnMinor() + " " + r.currency() + " → " + r.status(),
                true);
        return r;
    }

    public record ReturnBody(@NotBlank @Size(max = 64) String payOrderNo) { }
}
