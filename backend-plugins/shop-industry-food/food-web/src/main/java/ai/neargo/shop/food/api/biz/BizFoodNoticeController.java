package ai.neargo.shop.food.api.biz;

import ai.neargo.shop.auth.BizPerms;
import ai.neargo.shop.auth.SecurityUtils;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.food.api.FoodBizStoreScope;
import ai.neargo.shop.food.api.FoodRequestScopeValidator;
import ai.neargo.shop.food.config.ConditionalOnFoodWebEnabled;
import ai.neargo.shop.food.config.FoodWebAutoConfiguration.PolicyEnabled;
import ai.neargo.shop.food.dto.NoticeContracts.AckReq;
import ai.neargo.shop.food.dto.NoticeContracts.ClaimReq;
import ai.neargo.shop.food.dto.NoticeContracts.NoticeVO;
import ai.neargo.shop.food.dto.NoticeContracts.RuleReq;
import ai.neargo.shop.food.dto.NoticeContracts.RuleVO;
import ai.neargo.shop.food.service.FoodNoticeService;
import ai.neargo.shop.spi.user.StoreDirectoryPort;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Conditional;
import org.springframework.context.annotation.Profile;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * 门店通知（TDD-餐饮点餐事件与旁路 P4）。规则读写是门店设定，用「门店管理」；设备领取、确认和工位语音指令一样用「接单」。
 * 门店都取自登录上下文。独立部署时经内部接口调餐饮服务；没有实现时回依赖不可用。
 */
@RestController
@Profile("api")
@ConditionalOnFoodWebEnabled
@Conditional(PolicyEnabled.class)
@Validated
public class BizFoodNoticeController {
    private final ObjectProvider<FoodNoticeService> notices;
    private final FoodBizStoreScope scope;

    public BizFoodNoticeController(ObjectProvider<FoodNoticeService> notices, StoreDirectoryPort stores,
            FoodRequestScopeValidator validator) {
        this.notices = notices;
        this.scope = new FoodBizStoreScope(stores, validator);
    }

    @PostMapping("/biz/x/food/notice-rule/get")
    @PreAuthorize("@perm.canBiz('" + BizPerms.STORE_ADMIN + "')")
    public List<RuleVO> rules(HttpServletRequest request) {
        var c = scope.settings(null, request);
        return service().rules(c.merchantNo(), c.currentStoreNo());
    }

    @PostMapping("/biz/x/food/notice-rule/save")
    @PreAuthorize("@perm.canBiz('" + BizPerms.STORE_ADMIN + "')")
    public RuleVO save(@Valid @RequestBody RuleReq req, HttpServletRequest request) {
        var c = scope.settings(null, request);
        return service().saveRule(c.merchantNo(), c.currentStoreNo(), SecurityUtils.currentUserNo(), req);
    }

    @PostMapping("/biz/x/food/notice/claim")
    @PreAuthorize("@perm.canBiz('" + BizPerms.RECEIVE + "')")
    public List<NoticeVO> claim(@Valid @RequestBody ClaimReq req, HttpServletRequest request) {
        var c = scope.current(request);
        return service().claim(c.merchantNo(), c.currentStoreNo(), SecurityUtils.currentUserNo(), req.deviceNo());
    }

    @PostMapping("/biz/x/food/notice/acknowledge")
    @PreAuthorize("@perm.canBiz('" + BizPerms.RECEIVE + "')")
    public NoticeVO acknowledge(@Valid @RequestBody AckReq req, HttpServletRequest request) {
        var c = scope.current(request);
        return service().acknowledge(c.merchantNo(), c.currentStoreNo(), SecurityUtils.currentUserNo(), req);
    }

    private FoodNoticeService service() {
        var service = notices.getIfAvailable();
        if (service == null) throw BizException.of(ErrorCode.RESOURCE_DEPENDENCY_UNAVAILABLE);
        return service;
    }
}
