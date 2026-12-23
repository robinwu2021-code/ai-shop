package ai.neargo.shop.trade.api.biz;

import ai.neargo.auth.store.SubjectKind;
import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.auth.BizPerms;
import ai.neargo.shop.auth.SecurityUtils;
import ai.neargo.shop.spi.merchant.StaffOperatorPort;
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

/** 本店的异常收款待办：重复款、多收的、自动退失败停下来的晚到款，有退款权限的人确认后原路退 */
@Profile("api")
@RestController
@Validated
public class BizAbnormalPaymentController {

    private final AbnormalPaymentService payments;
    private final StaffOperatorPort operators;

    public BizAbnormalPaymentController(AbnormalPaymentService payments, StaffOperatorPort operators) {
        this.payments = payments;
        this.operators = operators;
    }

    /** {@code status}：PENDING 待退回（默认，最早的在前）/ RETURNED 已退回 */
    @GetMapping("/biz/store-orders/abnormal-payments")
    @PreAuthorize("@perm.canBiz('" + BizPerms.PAY_REFUND + "')")
    public List<Item> list(@RequestParam(defaultValue = "PENDING") @Pattern(regexp = "PENDING|RETURNED") String status,
            @RequestParam(defaultValue = "50") @Min(1) @Max(200) int limit) {
        return payments.list(BizContext.requireMerchantNo(), BizContext.requireStoreNo(), "RETURNED".equals(status), limit);
    }

    @PostMapping("/biz/store-orders/abnormal-payments/return")
    @PreAuthorize("@perm.canBiz('" + BizPerms.PAY_REFUND + "')")
    public Result confirm(@RequestBody @Valid ReturnBody body) {
        String merchantNo = BizContext.requireMerchantNo();
        var user = SecurityUtils.requireUser();
        return payments.confirm(merchantNo, BizContext.requireStoreNo(), body.payOrderNo(),
                operators.staffNo(merchantNo, user.userNo(), user.subjectKind() == SubjectKind.MCH));
    }

    public record ReturnBody(@NotBlank @Size(max = 64) String payOrderNo) { }
}
