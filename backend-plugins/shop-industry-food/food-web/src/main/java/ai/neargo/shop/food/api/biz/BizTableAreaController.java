package ai.neargo.shop.food.api.biz;

import ai.neargo.shop.auth.BizPerms;
import ai.neargo.shop.auth.SecurityUtils;
import ai.neargo.shop.common.PageData;
import ai.neargo.shop.food.api.FoodBizStoreScope;
import ai.neargo.shop.food.api.FoodRequestScopeValidator;
import ai.neargo.shop.food.config.ConditionalOnFoodWebEnabled;
import ai.neargo.shop.food.config.FoodWebAutoConfiguration.PolicyEnabled;
import ai.neargo.shop.food.dto.ListTableAreasQuery;
import ai.neargo.shop.food.dto.TableAreaResultVO;
import ai.neargo.shop.food.dto.TableAreaVO;
import ai.neargo.shop.food.dto.TableCommands;
import ai.neargo.shop.food.service.TableService;
import ai.neargo.shop.spi.user.StoreDirectoryPort;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.context.annotation.Conditional;
import org.springframework.context.annotation.Profile;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/**
 * 桌区配置。新格式（09-API设计 §0.6）：一律 POST，路径不放编号，编号在请求体里；
 * 门店不传就是当前门店。归属一律取自登录身份。
 */
@RestController
@Profile("api")
@ConditionalOnFoodWebEnabled
@Conditional(PolicyEnabled.class)
@Validated
public class BizTableAreaController {
    private final TableService service;
    private final FoodBizStoreScope scope;

    public BizTableAreaController(TableService service, StoreDirectoryPort stores,
            FoodRequestScopeValidator validator) {
        this.service = service;
        this.scope = new FoodBizStoreScope(stores, validator);
    }

    /** Only the authorized store contributes both rows and pagination total. */
    @PostMapping("/biz/x/food/table-area/list")
    @PreAuthorize("@perm.canAnyBiz('" + BizPerms.STORE + "','" + BizPerms.ORDER_VIEW + "')")
    public PageData<TableAreaVO> listTableAreas(@Valid @RequestBody TableCommands.AreaList req,
            HttpServletRequest request) {
        var context = scope.settings(req.storeNo(), request);
        return service.listTableAreas(context.merchantNo(), store(req.storeNo(), context.currentStoreNo()),
                req.query());
    }

    /** The actor and owner come from authentication; client keys only protect retry semantics. */
    @PostMapping("/biz/x/food/table-area/create")
    @PreAuthorize("@perm.canBiz('" + BizPerms.STORE + "')")
    public TableAreaResultVO createTableArea(@Valid @RequestBody TableCommands.AreaCreate req,
            @RequestHeader("Idempotency-Key") @NotBlank @Size(max = 128) String key, HttpServletRequest request) {
        var context = scope.settings(req.storeNo(), request);
        return service.createTableArea(context.merchantNo(), store(req.storeNo(), context.currentStoreNo()),
                SecurityUtils.currentUserNo(), req.area(), key);
    }

    /** Knowing an area identifier never permits changing an area outside the current store. */
    @PostMapping("/biz/x/food/table-area/update")
    @PreAuthorize("@perm.canBiz('" + BizPerms.STORE + "')")
    public TableAreaResultVO saveTableArea(@Valid @RequestBody TableCommands.AreaUpdate req,
            @RequestHeader("Idempotency-Key") @NotBlank @Size(max = 128) String key, HttpServletRequest request) {
        var context = scope.settings(null, request);
        return service.saveTableArea(context.merchantNo(), context.currentStoreNo(), req.areaNo(),
                SecurityUtils.currentUserNo(), req.area(), key);
    }

    /** The core checks actual tables and occupancies before accepting a disabling transition. */
    @PostMapping("/biz/x/food/table-area/set-status")
    @PreAuthorize("@perm.canBiz('" + BizPerms.STORE + "')")
    public TableAreaResultVO setStatusTableArea(@Valid @RequestBody TableCommands.AreaSetStatus req,
            @RequestHeader("Idempotency-Key") @NotBlank @Size(max = 128) String key, HttpServletRequest request) {
        var context = scope.settings(null, request);
        return service.setStatusTableArea(context.merchantNo(), context.currentStoreNo(), req.areaNo(),
                SecurityUtils.currentUserNo(), req.change(), key);
    }

    /** 旧路径：Pocket 还在调，换完后删（PocketContractShapeTest 的名单同步删）。 */
    @Deprecated
    @GetMapping("/biz/x/food/stores/{storeNo}/table-areas")
    @PreAuthorize("@perm.canAnyBiz('" + BizPerms.STORE + "','" + BizPerms.ORDER_VIEW + "')")
    public PageData<TableAreaVO> listTableAreasByPath(
            @PathVariable("storeNo") @NotBlank @Size(max = 32) String storeNo,
            @Valid @ModelAttribute ListTableAreasQuery query, HttpServletRequest request) {
        var context = scope.settings(storeNo, request);
        return service.listTableAreas(context.merchantNo(), storeNo, query);
    }

    private static String store(String requested, String current) {
        return requested == null || requested.isBlank() ? current : requested;
    }
}
