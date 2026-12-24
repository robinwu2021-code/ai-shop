package ai.neargo.shop.beauty.api.mp;

import ai.neargo.shop.auth.SecurityUtils;
import ai.neargo.shop.beauty.config.ConditionalOnBeautyWebEnabled;
import ai.neargo.shop.beauty.dto.ServiceHistoryVO;
import ai.neargo.shop.beauty.service.ServiceHistoryService;
import ai.neargo.shop.common.PageData;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 顾客本人的服务与付款记录（TDD-美业当日概览与服务历史）；只认登录的顾客，在服务层判。 */
@RestController
@ConditionalOnBeautyWebEnabled
@Profile("api")
@RequestMapping("/mp/x/beauty")
public class MpServiceHistoryController {
    private final ObjectProvider<ServiceHistoryService> services;

    public MpServiceHistoryController(ObjectProvider<ServiceHistoryService> services) {
        this.services = services;
    }

    /** 在各家店做过的服务，从新到旧。 */
    @GetMapping("/service-history/list")
    public PageData<ServiceHistoryVO> list(@RequestParam(defaultValue = "1") @Min(1) @Max(10000) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(50) int size) {
        return services.getObject().mine(SecurityUtils.currentUserNo(), page, size);
    }
}
