package ai.neargo.shop.trade.api.biz;

import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.auth.SecurityUtils;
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

@Profile("api")
@RestController
public class BizCourierController {
    private final CourierTaskService service;

    public BizCourierController(CourierTaskService service) {
        this.service = service;
    }

    @PreAuthorize("@apiActionGuard.check()")
    @GetMapping("/biz/order/delivery-tasks")
    public List<CourierTaskService.Task> tasks() {
        return service.tasks(BizContext.requireMerchantNo(), BizContext.requireStoreNo(), SecurityUtils.currentUserNo());
    }

    public record Completion(@NotBlank @Size(max = 64) String storeOrderNo) {}

    @PreAuthorize("@apiActionGuard.check()")
    @PostMapping("/biz/order/delivery-completions")
    public void complete(@Valid @RequestBody Completion body) {
        service.complete(BizContext.requireMerchantNo(), BizContext.requireStoreNo(),
                SecurityUtils.currentUserNo(), body.storeOrderNo());
    }
}
