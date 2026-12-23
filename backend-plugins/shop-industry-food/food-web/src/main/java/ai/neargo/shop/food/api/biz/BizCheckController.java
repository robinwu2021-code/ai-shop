package ai.neargo.shop.food.api.biz;

import ai.neargo.shop.auth.BizPerms;
import ai.neargo.shop.auth.SecurityUtils;
import ai.neargo.shop.common.PageData;
import ai.neargo.shop.food.api.FoodBizStoreScope;
import ai.neargo.shop.food.api.FoodRequestScopeValidator;
import ai.neargo.shop.food.config.ConditionalOnFoodWebEnabled;
import ai.neargo.shop.food.config.FoodWebAutoConfiguration.PolicyEnabled;
import ai.neargo.shop.food.dto.CheckCommands;
import ai.neargo.shop.food.dto.CheckCancelVO;
import ai.neargo.shop.food.dto.CheckDetailVO;
import ai.neargo.shop.food.dto.CheckLinesVO;
import ai.neargo.shop.food.dto.CheckResultVO;
import ai.neargo.shop.food.dto.CheckVO;
import ai.neargo.shop.food.dto.ClearCheckReq;
import ai.neargo.shop.food.dto.ListChecksQuery;
import ai.neargo.shop.food.dto.OpenCheckReq;
import ai.neargo.shop.food.dto.OperationResultVO;
import ai.neargo.shop.food.dto.OperationVO;
import ai.neargo.shop.food.dto.TransferCheckReq;
import ai.neargo.shop.food.service.CheckService;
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

/** Dining reception uses original platform permission and owner/store context. */
@RestController
@Profile("api")
@ConditionalOnFoodWebEnabled
@Conditional(PolicyEnabled.class)
@Validated
public class BizCheckController {
    private final CheckService service;
    private final FoodBizStoreScope scope;
    public BizCheckController(CheckService service,StoreDirectoryPort stores,FoodRequestScopeValidator validator) {
        this.service=service;this.scope=new FoodBizStoreScope(stores,validator);
    }
    @GetMapping("/biz/x/food/stores/{storeNo}/checks")
    @PreAuthorize("@perm.canBiz('"+BizPerms.ORDER_VIEW+"')")
    public PageData<CheckVO> listChecks(@PathVariable("storeNo") @NotBlank @Size(max=32) String store,
            @Valid @ModelAttribute ListChecksQuery query,HttpServletRequest request) {
        var context=scope.path(store,request);
        // 旧路径（Pocket 在用）不认识「结帐中」：查开着的连结帐中的一起给，状态仍显示为开着，免得结帐中的桌变成空桌。
        // 服务状态的筛选只有新接口支持，这里不接。
        var asked=query==null?null:new ListChecksQuery(query.page(),query.size(),
                "OPEN".equals(query.status())?"LIVE":query.status(),query.businessDate(),null);
        var page=service.listChecks(context.merchantNo(),store,asked);
        return PageData.of(page.records().stream().map(BizCheckController::legacy).toList(),
                page.total(),page.page(),page.size());
    }
    @GetMapping("/biz/x/food/checks/{checkNo}")
    @PreAuthorize("@perm.canBiz('"+BizPerms.ORDER_VIEW+"')")
    public CheckDetailVO getCheck(@PathVariable("checkNo") @NotBlank @Size(max=32) String check,HttpServletRequest request) {
        var context=scope.current(request);
        var detail=service.getCheck(context.merchantNo(),context.currentStoreNo(),check);
        return new CheckDetailVO(legacy(detail.check()),detail.seats(),detail.occupancies());
    }
    /** 旧路径的状态口径：结帐中显示为开着（新格式的接口返回真实状态）。 */
    private static CheckVO legacy(CheckVO check) {
        return check==null||!"SETTLING".equals(check.status())?check
                :new CheckVO(check.checkNo(),check.storeNo(),check.businessDate(),"OPEN",check.payMode(),
                        check.partySize(),check.tableNos(),check.version(),check.serviceState());
    }
    /** 帐单菜品行（G-1）：当前归属的每一行，带菜名与出品状态。 */
    @GetMapping("/biz/x/food/checks/{checkNo}/lines")
    @PreAuthorize("@perm.canBiz('"+BizPerms.ORDER_VIEW+"')")
    public CheckLinesVO listLines(@PathVariable("checkNo") @NotBlank @Size(max=32) String check,
            HttpServletRequest request) {
        var context=scope.current(request);return service.listLines(context.merchantNo(),context.currentStoreNo(),check);
    }
    @PostMapping("/biz/x/food/stores/{storeNo}/checks")
    @PreAuthorize("@perm.canBiz('"+BizPerms.VERIFY+"')")
    public CheckResultVO openCheck(@PathVariable("storeNo") @NotBlank @Size(max=32) String store,
            @Valid @RequestBody OpenCheckReq req,
            @RequestHeader("Idempotency-Key") @NotBlank @Size(max=128) String key,HttpServletRequest request) {
        var context=scope.path(store,request);
        return service.openCheck(context.merchantNo(),store,SecurityUtils.currentUserNo(),req,key);
    }
    @PostMapping("/biz/x/food/checks/{checkNo}:clear")
    @PreAuthorize("@perm.canBiz('"+BizPerms.VERIFY+"')")
    public OperationVO clearCheck(@PathVariable("checkNo") @NotBlank @Size(max=32) String check,
            @Valid @RequestBody ClearCheckReq req,
            @RequestHeader("Idempotency-Key") @NotBlank @Size(max=128) String key,HttpServletRequest request) {
        var context=scope.current(request);
        return service.clearCheck(context.merchantNo(),context.currentStoreNo(),check,SecurityUtils.currentUserNo(),req,key);
    }
    @PostMapping("/biz/x/food/checks/{checkNo}:transfer")
    @PreAuthorize("@perm.canBiz('"+BizPerms.VERIFY+"')")
    public OperationResultVO transferCheck(@PathVariable("checkNo") @NotBlank @Size(max=32) String check,
            @Valid @RequestBody TransferCheckReq req,
            @RequestHeader("Idempotency-Key") @NotBlank @Size(max=128) String key,HttpServletRequest request) {
        var context=scope.current(request);
        return service.transferCheck(context.merchantNo(),context.currentStoreNo(),check,SecurityUtils.currentUserNo(),req,key);
    }
    // ---- 新格式（09-API设计 §0.6）：一律 POST，编号在请求体里。上面带编号的旧路径是 Pocket 还在调的，换完后删。
    @PostMapping("/biz/x/food/check/list")
    @PreAuthorize("@perm.canBiz('"+BizPerms.ORDER_VIEW+"')")
    public PageData<CheckVO> listChecksByBody(@Valid @RequestBody CheckCommands.ListAll req,HttpServletRequest request) {
        var context=scope.body(req.storeNo(),request);
        return service.listChecks(context.merchantNo(),store(req.storeNo(),context.currentStoreNo()),req.query());
    }
    @PostMapping("/biz/x/food/check/get")
    @PreAuthorize("@perm.canBiz('"+BizPerms.ORDER_VIEW+"')")
    public CheckDetailVO getCheckByBody(@Valid @RequestBody CheckCommands.Get req,HttpServletRequest request) {
        var context=scope.current(request);
        return service.getCheck(context.merchantNo(),context.currentStoreNo(),req.checkNo());
    }
    @PostMapping("/biz/x/food/check/line/list")
    @PreAuthorize("@perm.canBiz('"+BizPerms.ORDER_VIEW+"')")
    public CheckLinesVO listLinesByBody(@Valid @RequestBody CheckCommands.Get req,HttpServletRequest request) {
        var context=scope.current(request);
        return service.listLines(context.merchantNo(),context.currentStoreNo(),req.checkNo());
    }
    @PostMapping("/biz/x/food/check/open")
    @PreAuthorize("@perm.canBiz('"+BizPerms.VERIFY+"')")
    public CheckResultVO openCheckByBody(@Valid @RequestBody CheckCommands.Open req,
            @RequestHeader("Idempotency-Key") @NotBlank @Size(max=128) String key,HttpServletRequest request) {
        var context=scope.body(req.storeNo(),request);
        return service.openCheck(context.merchantNo(),store(req.storeNo(),context.currentStoreNo()),
                SecurityUtils.currentUserNo(),req.check(),key);
    }
    @PostMapping("/biz/x/food/check/clear")
    @PreAuthorize("@perm.canBiz('"+BizPerms.VERIFY+"')")
    public OperationVO clearCheckByBody(@Valid @RequestBody CheckCommands.Clear req,
            @RequestHeader("Idempotency-Key") @NotBlank @Size(max=128) String key,HttpServletRequest request) {
        var context=scope.current(request);
        return service.clearCheck(context.merchantNo(),context.currentStoreNo(),req.checkNo(),
                SecurityUtils.currentUserNo(),req.change(),key);
    }
    /** 作废已放台的帐单：可能放弃应收，用处理售后的权限，服务员没有。 */
    @PostMapping("/biz/x/food/check/cancel")
    @PreAuthorize("@perm.canBiz('"+BizPerms.AFTERSALE+"')")
    public CheckCancelVO cancelCheck(@Valid @RequestBody CheckCommands.Cancel req,
            @RequestHeader("Idempotency-Key") @NotBlank @Size(max=128) String key,HttpServletRequest request) {
        var context=scope.current(request);
        return service.cancelCheck(context.merchantNo(),context.currentStoreNo(),req.checkNo(),
                SecurityUtils.currentUserNo(),req.change(),key);
    }
    @PostMapping("/biz/x/food/check/transfer")
    @PreAuthorize("@perm.canBiz('"+BizPerms.VERIFY+"')")
    public OperationResultVO transferCheckByBody(@Valid @RequestBody CheckCommands.Transfer req,
            @RequestHeader("Idempotency-Key") @NotBlank @Size(max=128) String key,HttpServletRequest request) {
        var context=scope.current(request);
        return service.transferCheck(context.merchantNo(),context.currentStoreNo(),req.checkNo(),
                SecurityUtils.currentUserNo(),req.change(),key);
    }
    @PostMapping("/biz/x/food/check/combine-tables")
    @PreAuthorize("@perm.canBiz('"+BizPerms.VERIFY+"')")
    public OperationResultVO combineTables(@Valid @RequestBody CheckCommands.CombineTables req,
            @RequestHeader("Idempotency-Key") @NotBlank @Size(max=128) String key,HttpServletRequest request) {
        var context=scope.current(request);
        return service.combineTables(context.merchantNo(),context.currentStoreNo(),req.checkNo(),
                SecurityUtils.currentUserNo(),req.change(),key);
    }
    private static String store(String requested,String current) {
        return requested==null||requested.isBlank()?current:requested;
    }
}
