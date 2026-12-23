package ai.neargo.shop.portal.biz;

import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.auth.BizPerms;
import ai.neargo.shop.auth.SecurityUtils;
import ai.neargo.shop.storedvalue.dto.StoredValuePaymentVOs.PaymentVO;
import ai.neargo.shop.storedvalue.service.StoredValuePaymentService;
import ai.neargo.shop.storedvalue.service.StoredValuePaymentService.CreateCmd;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import org.springframework.context.annotation.Profile;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 柜台用储值余额收款：发起、看进度、撤回、没付清时退回。扣款只能由顾客本人在自己手机上确认。 */
@Validated
@Profile("api")
@RestController
public class BizStoredValuePaymentController {

    private final StoredValuePaymentService payments;

    public BizStoredValuePaymentController(StoredValuePaymentService payments) {
        this.payments = payments;
    }

    @PreAuthorize("@perm.canBiz('" + BizPerms.SV_CONSUME_CREATE + "')")
    @PostMapping("/biz/stored-value/payment/create")
    public PaymentVO create(@RequestBody @Valid CreateReq req) {
        return payments.create(new CreateCmd(BizContext.requireMerchantNo(), BizContext.requireStoreNo(),
                SecurityUtils.currentUserNo(), req.requestId(), req.storeOrderNo(), req.customerRef(), req.memberNo(),
                req.amountMinor()));
    }

    @PreAuthorize("@perm.canBiz('" + BizPerms.SV_CONSUME_CREATE + "')")
    @GetMapping("/biz/stored-value/payment/get")
    public PaymentVO get(@RequestParam @NotBlank @Size(max = 32) String paymentNo) {
        return payments.get(BizContext.requireMerchantNo(), BizContext.requireStoreNo(), paymentNo);
    }

    @PreAuthorize("@perm.canBiz('" + BizPerms.SV_CONSUME_CREATE + "')")
    @PostMapping("/biz/stored-value/payment/cancel")
    public PaymentVO cancel(@RequestBody @Valid PaymentReq req) {
        return payments.cancel(BizContext.requireMerchantNo(), BizContext.requireStoreNo(), req.paymentNo());
    }

    /** 订单没付清就不要了，把已付的余额退回去；付清了的走 {@code /biz/store-orders/refunds} */
    @PreAuthorize("@perm.canBiz('" + BizPerms.SV_REFUND + "')")
    @PostMapping("/biz/stored-value/payment/refund")
    public PaymentVO refund(@RequestBody @Valid RefundReq req) {
        return payments.refund(BizContext.requireMerchantNo(), BizContext.requireStoreNo(),
                SecurityUtils.currentUserNo(), req.paymentNo(), req.reason());
    }

    /** {@code customerRef}（扫会员码得到）与 {@code memberNo} 二选一 */
    public record CreateReq(@NotBlank @Size(max = 64) String requestId, @NotBlank @Size(max = 32) String storeOrderNo,
                            @Size(max = 512) String customerRef, @Size(max = 32) String memberNo,
                            @NotNull @Positive Long amountMinor) {
    }

    public record PaymentReq(@NotBlank @Size(max = 32) String paymentNo) {
    }

    public record RefundReq(@NotBlank @Size(max = 32) String paymentNo, @NotBlank @Size(max = 200) String reason) {
    }
}
