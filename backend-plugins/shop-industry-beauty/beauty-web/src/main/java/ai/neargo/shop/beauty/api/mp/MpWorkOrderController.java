package ai.neargo.shop.beauty.api.mp;

import ai.neargo.shop.beauty.BeautyReasons;
import ai.neargo.shop.beauty.BeautyTenant;
import ai.neargo.shop.auth.SecurityUtils;
import ai.neargo.shop.beauty.config.ConditionalOnBeautyWebEnabled;
import ai.neargo.shop.beauty.dto.MyWorkOrderBillVO;
import ai.neargo.shop.beauty.dto.MyWorkOrderVO;
import ai.neargo.shop.beauty.dto.PayMyWorkOrderReq;
import ai.neargo.shop.beauty.dto.WorkOrderPaymentLinkVO;
import ai.neargo.shop.beauty.service.CustomerCheckoutService;
import ai.neargo.shop.beauty.service.WorkOrderService;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Profile;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Current authenticated identity and trusted store scope are the only authority passed to owners.
 */
@RestController("beautyMpWorkOrderController")
@Validated
@ConditionalOnBeautyWebEnabled
@Profile("api")
@RequestMapping("/mp/x/beauty/work-order")
public class MpWorkOrderController {
    private final ObjectProvider<WorkOrderService> workOrderService;

    private final ObjectProvider<CustomerCheckoutService> customerCheckouts;

    /** Lazy API dependencies keep disabled and ops assembly free of business writers. */
    public MpWorkOrderController(ObjectProvider<WorkOrderService> workOrderService,
            ObjectProvider<CustomerCheckoutService> customerCheckouts) {
        this.workOrderService = workOrderService;
        this.customerCheckouts = customerCheckouts;
    }

    /** Delegates GET_MY_WORK_ORDER without creating alternative business state or authority. */
    @GetMapping("/get")
    public MyWorkOrderVO getMyWorkOrder(@RequestParam @NotBlank @Size(max = 32) String workOrderNo) {
        requireConsumer();
        return workOrderService
                .getObject()
                .getMyWorkOrder(SecurityUtils.currentUserNo(), workOrderNo);
    }

    /** 自己这张服务单的账单：各项、要付多少、现在能不能自己付（TDD-美业顾客自助付款与加项确认 §2.2）。 */
    @GetMapping("/bill")
    public MyWorkOrderBillVO getMyBill(@RequestParam @NotBlank @Size(max = 32) String workOrderNo) {
        requireConsumer();
        return customerCheckout().bill(SecurityUtils.currentUserNo(), workOrderNo);
    }

    /** 自己付：要 near-pay 付款链接。同一 Idempotency-Key 回同一条；金额对不上回 10409 {@code DUE_CHANGED}。 */
    @PostMapping("/pay")
    public WorkOrderPaymentLinkVO payMyWorkOrder(@Valid @RequestBody PayMyWorkOrderReq req,
            @RequestHeader("Idempotency-Key") String idempotencyKey) {
        requireConsumer();
        return customerCheckout().pay(SecurityUtils.currentUserNo(), req, idempotencyKey);
    }

    /** 美业单独部署时网关这边没有它，与预约线上付一样回「暂时不可用」。 */
    private CustomerCheckoutService customerCheckout() {
        var checkout = customerCheckouts.getIfAvailable();
        if (checkout == null) throw BeautyReasons.of(ErrorCode.BEAUTY_DEPENDENCY_UNAVAILABLE);
        return checkout;
    }

    private void requireConsumer() {
        var user = SecurityUtils.requireUser();
        if (!BeautyTenant.NO.equals(user.tenantNo())
                || !"CONSUMER".equals(user.realm().name())
                || !"USR".equals(user.subjectKind().name())) {
            throw BizException.of(ErrorCode.FORBIDDEN);
        }
    }
}
