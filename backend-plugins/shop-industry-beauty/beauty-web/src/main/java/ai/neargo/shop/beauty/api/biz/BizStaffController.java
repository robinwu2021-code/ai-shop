package ai.neargo.shop.beauty.api.biz;

import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.auth.BizContextFilter;
import ai.neargo.shop.auth.SecurityUtils;
import ai.neargo.shop.beauty.config.ConditionalOnBeautyWebEnabled;
import ai.neargo.shop.beauty.dto.StaffBriefVO;
import ai.neargo.shop.beauty.service.StaffDirectoryService;
import ai.neargo.shop.spi.user.StoreDirectoryPort;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import java.util.List;

/** 本店技师简表（TDD-美业核心流程补齐 5.2）；权限在服务层判。 */
@RestController("beautyBizStaffController")
@ConditionalOnBeautyWebEnabled
@Profile("api")
@RequestMapping("/biz/x/beauty/staff")
public class BizStaffController {
    private final ObjectProvider<StaffDirectoryService> services;
    private final ObjectProvider<StoreDirectoryPort> directories;

    public BizStaffController(ObjectProvider<StaffDirectoryService> services,
            ObjectProvider<StoreDirectoryPort> directories) {
        this.services = services;
        this.directories = directories;
    }

    /**
     * 约得到的技师：名字、会做什么、此刻在不在岗。能看预约的人都读得到。{@code includeUnschedulable=true} 连排不了班、但出现在
     * 本店单据上的人也给，只用来看，不能拿去约。
     */
    @GetMapping("/list")
    public List<StaffBriefVO> list(
            @RequestParam(defaultValue = "false") boolean includeUnschedulable,
            @RequestHeader(value = BizContextFilter.STORE_HEADER, required = false) String requestedStore) {
        BookingStoreScope.require(directories, requestedStore);
        return services.getObject().list(BizContext.requireMerchantNo(), BizContext.requireStoreNo(),
                SecurityUtils.currentUserNo(), includeUnschedulable);
    }
}
