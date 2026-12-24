package ai.neargo.shop.trade.api.biz;

import ai.neargo.auth.store.SubjectKind;
import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.auth.SecurityUtils;
import ai.neargo.shop.spi.merchant.StaffOperatorPort;
import ai.neargo.shop.trade.service.CourierTaskService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.List;
import org.springframework.context.annotation.Profile;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** 店员自己的配送任务：看、开始、回报送达（TDD-自送配送任务指派 §2.2）。店长派活在 {@link BizDeliveryTaskController}。 */
@Profile("api")
@RestController
public class BizCourierController {
    private final CourierTaskService service;
    private final StaffOperatorPort operators;

    public BizCourierController(CourierTaskService service, StaffOperatorPort operators) {
        this.service = service;
        this.operators = operators;
    }

    @PreAuthorize("@apiActionGuard.check()")
    @GetMapping("/biz/order/delivery-tasks")
    public List<CourierTaskService.Task> tasks() {
        return service.tasks(BizContext.requireMerchantNo(), BizContext.requireStoreNo(), courierNo());
    }

    public record Departure(@NotBlank @Size(max = 64) String storeOrderNo) {}

    /** 出发配送：任务转配送中，订单转履约中并通知顾客。 */
    @PreAuthorize("@apiActionGuard.check()")
    @PostMapping("/biz/order/delivery-task/start")
    public void start(@Valid @RequestBody Departure body) {
        service.start(BizContext.requireMerchantNo(), BizContext.requireStoreNo(), courierNo(), body.storeOrderNo());
    }

    public record Completion(@NotBlank @Size(max = 64) String storeOrderNo) {}

    @PreAuthorize("@apiActionGuard.check()")
    @PostMapping("/biz/order/delivery-completions")
    public void complete(@Valid @RequestBody Completion body) {
        service.complete(BizContext.requireMerchantNo(), BizContext.requireStoreNo(), courierNo(), body.storeOrderNo());
    }

    /** 任务派给的是店员号。员工会话本来就是它，老板会话是登录号，要换成老板自己的店员号才对得上。 */
    private String courierNo() {
        var user = SecurityUtils.requireUser();
        return operators.staffNo(BizContext.requireMerchantNo(), user.userNo(), user.subjectKind() == SubjectKind.MCH);
    }
}
