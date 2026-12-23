package ai.neargo.shop.portal.ops;

import ai.neargo.shop.auth.Perms;
import ai.neargo.shop.common.PageData;
import ai.neargo.shop.promotion.dto.PlatformSubsidyModels.Filter;
import ai.neargo.shop.promotion.dto.PlatformSubsidyModels.SubsidyVO;
import ai.neargo.shop.promotion.service.PlatformSubsidyService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import java.util.List;
import org.springframework.context.annotation.Profile;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 运营看平台补贴明细，对不上时按单重新核对。 */
@Profile("ops")
@RestController
public class OpsPlatformSubsidyController {

    private final PlatformSubsidyService service;

    public OpsPlatformSubsidyController(PlatformSubsidyService service) {
        this.service = service;
    }

    @PreAuthorize("@perm.can('" + Perms.MARKETING_CAMPAIGN_READ + "')")
    @GetMapping("/ops/promotion/platform-subsidy/list")
    public PageData<SubsidyVO> list(@RequestParam(required = false) String entityNo,
                                    @RequestParam(required = false) String storeOrderNo,
                                    @RequestParam(required = false) String activityNo,
                                    @RequestParam(required = false) String status,
                                    @RequestParam(defaultValue = "1") @Min(1) long page,
                                    @RequestParam(defaultValue = "20") @Min(1) @Max(100) long size) {
        return service.list(new Filter(entityNo, storeOrderNo, activityNo, status), page, size);
    }

    /** 按订单现状重新核对，差多少补记多少，返回这一单的全部明细；重复调用不会多记 */
    @PreAuthorize("@perm.can('" + Perms.MARKETING_CAMPAIGN_UPDATE + "')")
    @PostMapping("/ops/promotion/platform-subsidy/reconcile")
    public List<SubsidyVO> reconcile(@Valid @RequestBody ReconcileReq req) {
        service.reconcile(req.storeOrderNo(), null);
        return service.ofOrder(req.storeOrderNo());
    }

    public record ReconcileReq(@NotBlank String storeOrderNo) {
    }
}
