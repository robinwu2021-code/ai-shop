package ai.neargo.shop.beauty.api.mp;

import ai.neargo.shop.auth.SecurityUtils;
import ai.neargo.shop.beauty.BeautyReasons;
import ai.neargo.shop.beauty.config.ConditionalOnBeautyWebEnabled;
import ai.neargo.shop.beauty.dto.RedeemWorkOrderPassReq;
import ai.neargo.shop.beauty.dto.RedeemedWorkOrderVO;
import ai.neargo.shop.beauty.service.WorkOrderPassService;
import ai.neargo.shop.common.ErrorCode;

import jakarta.validation.Valid;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 顾客扫码后兑换（TDD-美业顾客自助付款与加项确认 §2.5）；要登录，之后照常看账单、付款。 */
@RestController
@ConditionalOnBeautyWebEnabled
@Profile("api")
@RequestMapping("/mp/x/beauty/work-order-pass")
public class MpWorkOrderPassController {
    private final ObjectProvider<WorkOrderPassService> passes;

    public MpWorkOrderPassController(ObjectProvider<WorkOrderPassService> passes) {
        this.passes = passes;
    }

    @PostMapping("/redeem")
    public RedeemedWorkOrderVO redeem(@Valid @RequestBody RedeemWorkOrderPassReq req) {
        String user = SecurityUtils.currentUserNo();
        var service = passes.getIfAvailable();
        if (service == null) throw BeautyReasons.of(ErrorCode.BEAUTY_DEPENDENCY_UNAVAILABLE);
        return service.redeem(user, req.code());
    }
}
