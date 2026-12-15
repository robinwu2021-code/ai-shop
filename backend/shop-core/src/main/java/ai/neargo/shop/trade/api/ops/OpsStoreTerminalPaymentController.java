package ai.neargo.shop.trade.api.ops;

import ai.neargo.shop.auth.Perms;
import ai.neargo.shop.trade.service.StoreTerminalRefundService;
import ai.neargo.shop.trade.service.StoreTerminalRefundService.ExceptionCase;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import java.util.List;
import org.springframework.context.annotation.Profile;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 门店终端刷卡的异常收款（P3 review B5）：钱收了但核对不过、没记进订单的，给财务看还没退回 / 已退回的。只读；
 * 退回由门店在 Pocket 发起（{@code POST /biz/store-orders/{storeOrderNo}/terminal-payments/{attemptNo}/return}）。
 */
@Profile("ops")
@RestController
@Validated
public class OpsStoreTerminalPaymentController {

    private final StoreTerminalRefundService refunds;

    public OpsStoreTerminalPaymentController(StoreTerminalRefundService refunds) {
        this.refunds = refunds;
    }

    /** {@code status}：EXCEPTION 待退回（默认）/ RETURNED 已退回；最近的在前 */
    @GetMapping("/ops/terminal-payments")
    @PreAuthorize("@perm.can('" + Perms.PAY_ORDER_VIEW + "')")
    public List<ExceptionCase> list(
            @RequestParam(defaultValue = "EXCEPTION") @Pattern(regexp = "EXCEPTION|RETURNED") String status,
            @RequestParam(defaultValue = "50") @Min(1) @Max(200) int limit) {
        return refunds.exceptions(status, limit);
    }
}
