package ai.neargo.shop.beauty.api.biz;

import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.auth.BizContextFilter;
import ai.neargo.shop.auth.SecurityUtils;
import ai.neargo.shop.beauty.BeautyReasons;
import ai.neargo.shop.beauty.config.ConditionalOnBeautyWebEnabled;
import ai.neargo.shop.beauty.dto.WorkOrderPassReq;
import ai.neargo.shop.beauty.dto.WorkOrderPassVO;
import ai.neargo.shop.beauty.service.WorkOrderPassService;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.user.StoreDirectoryPort;

import jakarta.validation.Valid;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 店员出示、收回服务单码（TDD-美业顾客自助付款与加项确认 §2.5）；主体与门店取自登录身份，权限在服务层判。 */
@RestController
@ConditionalOnBeautyWebEnabled
@Profile("api")
@RequestMapping("/biz/x/beauty/work-order-pass")
public class BizWorkOrderPassController {
    private final ObjectProvider<WorkOrderPassService> passes;
    private final ObjectProvider<StoreDirectoryPort> directories;

    public BizWorkOrderPassController(ObjectProvider<WorkOrderPassService> passes,
            ObjectProvider<StoreDirectoryPort> directories) {
        this.passes = passes;
        this.directories = directories;
    }

    /** 不收防重键：码只给这一次，没收到就再出一张，旧的自动作废。 */
    @PostMapping("/issue")
    public WorkOrderPassVO issue(@Valid @RequestBody WorkOrderPassReq req,
            @RequestHeader(value = BizContextFilter.STORE_HEADER, required = false) String requestedStore) {
        BookingStoreScope.require(directories, requestedStore);
        return passes().issue(BizContext.requireMerchantNo(), BizContext.requireStoreNo(),
                SecurityUtils.currentUserNo(), req.workOrderNo());
    }

    @PostMapping("/revoke")
    public void revoke(@Valid @RequestBody WorkOrderPassReq req,
            @RequestHeader(value = BizContextFilter.STORE_HEADER, required = false) String requestedStore) {
        BookingStoreScope.require(directories, requestedStore);
        passes().revoke(BizContext.requireMerchantNo(), BizContext.requireStoreNo(), SecurityUtils.currentUserNo(),
                req.workOrderNo());
    }

    /** 美业单独部署时网关这边没有它，回「暂时不可用」。 */
    private WorkOrderPassService passes() {
        var service = passes.getIfAvailable();
        if (service == null) throw BeautyReasons.of(ErrorCode.BEAUTY_DEPENDENCY_UNAVAILABLE);
        return service;
    }
}
