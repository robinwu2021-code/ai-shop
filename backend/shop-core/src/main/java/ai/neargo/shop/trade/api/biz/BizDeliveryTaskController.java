package ai.neargo.shop.trade.api.biz;

import ai.neargo.auth.store.SubjectKind;
import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.auth.SecurityUtils;
import ai.neargo.shop.common.PageData;
import ai.neargo.shop.spi.merchant.StaffOperatorPort;
import ai.neargo.shop.trade.service.CourierTaskService;
import ai.neargo.shop.trade.service.CourierTaskService.Courier;
import ai.neargo.shop.trade.service.CourierTaskService.Scope;
import ai.neargo.shop.trade.service.CourierTaskService.StoreTask;
import ai.neargo.shop.trade.service.DeliveryTaskCodes;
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

/**
 * 店长派配送：指派、改派、取消、看全店（TDD-自送配送任务指派 §2.2）。店员自己的任务在 {@link BizCourierController}。
 *
 * <p>作用域取当前主体与当前门店，都不在参数里收。
 */
@Profile("api")
@RestController
@Validated
public class BizDeliveryTaskController {
    private final CourierTaskService service;
    private final StaffOperatorPort operators;

    public BizDeliveryTaskController(CourierTaskService service, StaffOperatorPort operators) {
        this.service = service;
        this.operators = operators;
    }

    public record AssignBody(@NotBlank @Size(max = 64) String storeOrderNo, @NotBlank @Size(max = 64) String courierNo,
                             @Size(min = 1, max = 64) String replaceTaskNo) {}

    public record CancelBody(@NotBlank @Size(max = 64) String storeOrderNo) {}

    /** 指派；这张单已经派给别人时带上 {@code replaceTaskNo} 就是改派。 */
    @PreAuthorize("@apiActionGuard.check()")
    @PostMapping("/biz/order/delivery-task/assign")
    public StoreTask assign(@Valid @RequestBody AssignBody body) {
        return service.assign(scope(), body.storeOrderNo(), body.courierNo(), body.replaceTaskNo());
    }

    @PreAuthorize("@apiActionGuard.check()")
    @PostMapping("/biz/order/delivery-task/cancel")
    public void cancel(@Valid @RequestBody CancelBody body) {
        service.cancel(scope(), body.storeOrderNo());
    }

    @PreAuthorize("@apiActionGuard.check()")
    @GetMapping("/biz/order/store-delivery-task/list")
    public PageData<StoreTask> storeTasks(@RequestParam(required = false) @Size(min = 1, max = 64) String storeOrderNo,
            @RequestParam(required = false) @Pattern(regexp = DeliveryTaskCodes.Status.PATTERN) String status,
            @RequestParam(defaultValue = "1") @Min(1) @Max(10000) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return service.storeTasks(scope(), storeOrderNo, status, page, size);
    }

    /** 本店能被指派的人：在职、在这家店有「本人配送任务」权限，老板在内。 */
    @PreAuthorize("@apiActionGuard.check()")
    @GetMapping("/biz/order/delivery-task/courier/list")
    public List<Courier> couriers() {
        return service.couriers(scope());
    }

    private Scope scope() {
        String merchantNo = BizContext.requireMerchantNo();
        var user = SecurityUtils.requireUser();
        return new Scope(merchantNo, BizContext.requireStoreNo(),
                operators.staffNo(merchantNo, user.userNo(), user.subjectKind() == SubjectKind.MCH));
    }
}
