package ai.neargo.shop.food.api.biz;

import java.util.stream.Stream;
import java.util.Objects;
import ai.neargo.shop.auth.BizPerms;
import ai.neargo.shop.auth.SecurityUtils;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.PageData;
import ai.neargo.shop.food.api.FoodBizStoreScope;
import ai.neargo.shop.food.api.FoodRequestScopeValidator;
import ai.neargo.shop.food.config.ConditionalOnFoodWebEnabled;
import ai.neargo.shop.food.config.FoodWebAutoConfiguration.PolicyEnabled;
import ai.neargo.shop.food.dto.CreateTableReq;
import ai.neargo.shop.food.dto.ListTablesQuery;
import ai.neargo.shop.food.dto.OperationResultVO;
import ai.neargo.shop.food.dto.TableCommands;
import ai.neargo.shop.food.dto.TableOccupancyVO;
import ai.neargo.shop.food.dto.TableRecordVO;
import ai.neargo.shop.food.api.FoodStaffNames;
import ai.neargo.shop.food.dto.TableResultVO;
import ai.neargo.shop.food.dto.TableVO;
import ai.neargo.shop.food.service.FoodTableViewService;
import ai.neargo.shop.food.service.TableService;
import ai.neargo.shop.spi.user.StoreDirectoryPort;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.beans.factory.ObjectProvider;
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
 * 桌台配置。新格式（09-API设计 §0.6）：一律 POST，路径不放编号，编号在请求体里；
 * 门店不传就是当前门店。归属一律取自登录身份，请求体里的门店只用来选店并照常校验。
 */
@RestController
@Profile("api")
@ConditionalOnFoodWebEnabled
@Conditional(PolicyEnabled.class)
@Validated
public class BizTableController {
    private final TableService service;
    private final FoodBizStoreScope scope;
    private final ObjectProvider<FoodTableViewService> views;
    private final FoodStaffNames names;

    public BizTableController(TableService service, StoreDirectoryPort stores, FoodRequestScopeValidator validator,
            ObjectProvider<FoodTableViewService> views, FoodStaffNames names) {
        this.service = service;
        this.scope = new FoodBizStoreScope(stores, validator);
        this.views = views;
        this.names = names;
    }

    /** Pagination and filters cannot select another owner's table data. */
    @PostMapping("/biz/x/food/table/list")
    @PreAuthorize("@perm.canAnyBiz('" + BizPerms.STORE + "','" + BizPerms.ORDER_VIEW + "')")
    public PageData<TableVO> listTables(@Valid @RequestBody TableCommands.TableList req, HttpServletRequest request) {
        var context = scope.settings(req.storeNo(), request);
        var store = store(req.storeNo(), context.currentStoreNo());
        var page = service.listTables(context.merchantNo(), store, req.query());
        // 先付桌推算（TDD-餐饮先付堂食 §2.3 甲）只在新路径上标，旧路径给 Pocket 的形状不变
        var view = views.getIfAvailable();
        if (view == null) return page;
        var dining = view.prepayDiningTables(context.merchantNo(), store);
        return new PageData<>(page.records().stream().map(t -> t.withPrepayDining(dining.contains(t.tableNo())))
                .toList(), page.total(), page.page(), page.size());
    }

    /** Object lookup remains bound to the user's current store. */
    @PostMapping("/biz/x/food/table/get")
    @PreAuthorize("@perm.canAnyBiz('" + BizPerms.STORE + "','" + BizPerms.ORDER_VIEW + "')")
    public TableResultVO getTable(@Valid @RequestBody TableCommands.TableGet req, HttpServletRequest request) {
        var context = scope.settings(null, request);
        return service.getTable(context.merchantNo(), context.currentStoreNo(), req.tableNo());
    }

    /** Creation cannot accept client-owned identity or occupancy state. */
    @PostMapping("/biz/x/food/table/create")
    @PreAuthorize("@perm.canBiz('" + BizPerms.STORE + "')")
    public TableResultVO createTable(@Valid @RequestBody TableCommands.TableCreate req,
            @RequestHeader("Idempotency-Key") @NotBlank @Size(max = 128) String key, HttpServletRequest request) {
        var context = scope.settings(req.storeNo(), request);
        return service.createTable(context.merchantNo(), store(req.storeNo(), context.currentStoreNo()),
                SecurityUtils.currentUserNo(), req.table(), key);
    }

    /** The authoritative core checks version and occupancy before changing configuration. */
    @PostMapping("/biz/x/food/table/update")
    @PreAuthorize("@perm.canBiz('" + BizPerms.STORE + "')")
    public TableResultVO saveTable(@Valid @RequestBody TableCommands.TableUpdate req,
            @RequestHeader("Idempotency-Key") @NotBlank @Size(max = 128) String key, HttpServletRequest request) {
        var context = scope.settings(null, request);
        return service.saveTable(context.merchantNo(), context.currentStoreNo(), req.tableNo(),
                SecurityUtils.currentUserNo(), req.table(), key);
    }

    /** The authoritative core checks version and occupancy before changing configuration. */
    @PostMapping("/biz/x/food/table/set-status")
    @PreAuthorize("@perm.canBiz('" + BizPerms.STORE + "')")
    public TableResultVO setStatusTable(@Valid @RequestBody TableCommands.TableSetStatus req,
            @RequestHeader("Idempotency-Key") @NotBlank @Size(max = 128) String key, HttpServletRequest request) {
        var context = scope.settings(null, request);
        return service.setStatusTable(context.merchantNo(), context.currentStoreNo(), req.tableNo(),
                SecurityUtils.currentUserNo(), req.change(), key);
    }

    /** 桌台占用历史：谁占的、几点到几点、为什么结束。查一张桌看单的人就行；不给桌号是查全店，只给店长。 */
    @PostMapping("/biz/x/food/table/occupancy/list")
    @PreAuthorize("@perm.canBiz('" + BizPerms.ORDER_VIEW + "')")
    public PageData<TableOccupancyVO> listOccupancies(@Valid @RequestBody TableCommands.OccupancyList req,
            HttpServletRequest request) {
        var context = scope.current(request);
        if ((req.tableNo() == null || req.tableNo().isBlank()) && !context.can(BizPerms.STORE))
            throw BizException.of(ErrorCode.BIZ_ROLE_FORBIDDEN, BizPerms.labelOf(BizPerms.STORE));
        var page = service.listOccupancies(context.merchantNo(), context.currentStoreNo(), req);
        var staff = names.of(context.merchantNo(), page.records().stream()
                .flatMap(row -> Stream.of(row.movedFrom(), row.movedTo())).filter(Objects::nonNull)
                .map(TableOccupancyVO.Move::operatorNo).toList());
        return PageData.of(page.records().stream().map(row -> row.withNames(staff)).toList(), page.total(),
                page.page(), page.size());
    }

    /** 一桌从开台到收款谁在什么时候做了什么（TDD-餐饮整桌操作记录与取消结帐提醒 §2）。 */
    @PostMapping("/biz/x/food/table/record/list")
    @PreAuthorize("@perm.canBiz('" + BizPerms.ORDER_VIEW + "')")
    public PageData<TableRecordVO> listRecords(@Valid @RequestBody TableCommands.RecordList req,
            HttpServletRequest request) {
        var context = scope.current(request);
        var page = service.listRecords(context.merchantNo(), context.currentStoreNo(), req);
        var staff = names.of(context.merchantNo(), page.records().stream().map(TableRecordVO::actorNo).toList());
        return PageData.of(page.records().stream().map(row -> row.withNames(staff)).toList(), page.total(),
                page.page(), page.size());
    }

    /** 店员确认已清台：待清、或只有先付客人占着（提早离开）→ 空闲。服务员就能点，不需要桌台配置权限。 */
    @PostMapping("/biz/x/food/table/clean")
    @PreAuthorize("@perm.canBiz('" + BizPerms.VERIFY + "')")
    public TableResultVO cleanTable(@Valid @RequestBody TableCommands.TableClean req,
            @RequestHeader("Idempotency-Key") @NotBlank @Size(max = 128) String key, HttpServletRequest request) {
        var context = scope.current(request);
        return service.cleanTable(context.merchantNo(), context.currentStoreNo(), req.tableNo(),
                SecurityUtils.currentUserNo(), req.version(), key);
    }

    /** 先付、已付款的桌换到空桌；后付的桌走 {@code /check/transfer}。 */
    @PostMapping("/biz/x/food/table/transfer")
    @PreAuthorize("@perm.canBiz('" + BizPerms.VERIFY + "')")
    public OperationResultVO transferPrepay(@Valid @RequestBody TableCommands.PrepayTransfer req,
            @RequestHeader("Idempotency-Key") @NotBlank @Size(max = 128) String key, HttpServletRequest request) {
        var context = scope.current(request);
        return service.transferPrepay(context.merchantNo(), context.currentStoreNo(), SecurityUtils.currentUserNo(),
                req, key);
    }

    /** The authoritative core checks version and occupancy before changing configuration. */
    @PostMapping("/biz/x/food/table/archive")
    @PreAuthorize("@perm.canBiz('" + BizPerms.STORE + "')")
    public OperationResultVO archiveTable(@Valid @RequestBody TableCommands.TableArchive req,
            @RequestHeader("Idempotency-Key") @NotBlank @Size(max = 128) String key, HttpServletRequest request) {
        var context = scope.settings(null, request);
        return service.archiveTable(context.merchantNo(), context.currentStoreNo(), req.tableNo(),
                SecurityUtils.currentUserNo(), req.change(), key);
    }

    /** 旧路径：Pocket 还在调，换完后删（PocketContractShapeTest 的名单同步删）。 */
    @Deprecated
    @GetMapping("/biz/x/food/stores/{storeNo}/tables")
    @PreAuthorize("@perm.canAnyBiz('" + BizPerms.STORE + "','" + BizPerms.ORDER_VIEW + "')")
    public PageData<TableVO> listTablesByPath(@PathVariable("storeNo") @NotBlank @Size(max = 32) String storeNo,
            @Valid @ModelAttribute ListTablesQuery query, HttpServletRequest request) {
        var context = scope.settings(storeNo, request);
        var page = service.listTables(context.merchantNo(), storeNo, query);
        // 有没有桌码只在新路径上给，这里去掉，Pocket 拿到的字段不变
        return new PageData<>(page.records().stream().map(t -> t.withTableCode(null)).toList(), page.total(),
                page.page(), page.size());
    }

    /** 旧路径：Pocket 还在调，换完后删。 */
    @Deprecated
    @PostMapping("/biz/x/food/stores/{storeNo}/tables")
    @PreAuthorize("@perm.canBiz('" + BizPerms.STORE + "')")
    public TableResultVO createTableByPath(@PathVariable("storeNo") @NotBlank @Size(max = 32) String storeNo,
            @Valid @RequestBody CreateTableReq req,
            @RequestHeader("Idempotency-Key") @NotBlank @Size(max = 128) String key, HttpServletRequest request) {
        var context = scope.settings(storeNo, request);
        return service.createTable(context.merchantNo(), storeNo, SecurityUtils.currentUserNo(), req, key);
    }

    private static String store(String requested, String current) {
        return requested == null || requested.isBlank() ? current : requested;
    }
}
