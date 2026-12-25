package ai.neargo.shop.food.api.biz;

import java.util.function.Supplier;
import java.util.stream.Stream;
import java.util.Map;
import ai.neargo.shop.food.dto.BusinessCloseContracts.CurrencyClose;
import ai.neargo.shop.food.dto.BusinessCloseContracts.DaysReq;
import ai.neargo.shop.food.dto.BusinessCloseContracts.DayClosing;
import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.auth.BizPerms;
import ai.neargo.shop.auth.SecurityUtils;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.food.api.FoodBizStoreScope;
import ai.neargo.shop.food.api.FoodRequestScopeValidator;
import ai.neargo.shop.food.api.FoodStaffNames;
import ai.neargo.shop.food.config.ConditionalOnFoodWebEnabled;
import ai.neargo.shop.food.config.FoodWebAutoConfiguration.PolicyEnabled;
import ai.neargo.shop.food.dto.BusinessCloseContracts.DayVO;
import ai.neargo.shop.food.dto.BusinessCloseContracts.ReportVO;
import ai.neargo.shop.food.dto.BusinessCloseContracts.CloseVO;
import ai.neargo.shop.food.dto.BusinessCloseContracts.PreviewReq;
import ai.neargo.shop.food.dto.BusinessCloseContracts.SignReq;
import ai.neargo.shop.food.dto.BusinessCloseContracts.OpenReq;
import ai.neargo.shop.food.dto.BusinessCloseContracts.CloseReq;
import ai.neargo.shop.food.dto.BusinessCloseContracts.CarryCreateReq;
import ai.neargo.shop.food.dto.BusinessCloseContracts.CarryApproveReq;
import ai.neargo.shop.food.dto.BusinessCloseContracts.CarryOwner;
import ai.neargo.shop.food.dto.BusinessCloseContracts.CarryCheck;
import ai.neargo.shop.food.dto.BusinessCloseContracts.CarryCheckReq;
import ai.neargo.shop.food.dto.BusinessCloseContracts.CarryItem;
import ai.neargo.shop.food.dto.BusinessCloseContracts.CarryList;
import ai.neargo.shop.food.dto.BusinessCloseContracts.Issue;
import ai.neargo.shop.food.dto.BusinessCloseContracts.ExceptionVO;
import ai.neargo.shop.food.dto.BusinessCloseContracts.ProposeCarryReq;
import ai.neargo.shop.food.dto.BusinessCloseContracts.ApproveCarryReq;
import java.util.List;
import ai.neargo.shop.food.service.BusinessCloseService;
import ai.neargo.shop.spi.merchant.StoreStaffPort;
import ai.neargo.shop.spi.merchant.StoreStaffPort.StoreStaff;
import ai.neargo.shop.spi.user.StoreDirectoryPort;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.context.annotation.Conditional;
import org.springframework.context.annotation.Profile;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;

/**
 * Store-authorized non-cash reports and closing evidence.
 *
 * <p>开营业日、预览、签核、结转店长也能做，结转要两个不同的人；关账后的更正只给财务（TDD-餐饮角色权限与待授权入桌 §2）。
 */
@RestController
@Profile("api")
@ConditionalOnFoodWebEnabled
@Conditional(PolicyEnabled.class)
@Validated
public class BizBusinessCloseController {
    private final BusinessCloseService service;
    private final FoodBizStoreScope scope;
    private final FoodStaffNames names;
    private final Supplier<StoreStaffPort> staff;
    public BizBusinessCloseController(BusinessCloseService service,StoreDirectoryPort stores,
            FoodRequestScopeValidator validator,FoodStaffNames names,Supplier<StoreStaffPort> staff) {
        this.service=service; scope=new FoodBizStoreScope(stores,validator); this.names=names;
        this.staff=staff;
    }
    private List<ExceptionVO> named(String entity,List<ExceptionVO> rows) {
        var people=names.of(entity,rows.stream()
                .flatMap(row -> Stream.of(row.ownerNo(),row.proposedBy(),row.approvedBy())).toList());
        return rows.stream().map(row -> row.withNames(people)).toList();
    }
    /** 本店在职、看得到订单的人：留下来的那条，负责的人自己要能打开看。 */
    private List<StoreStaff> carryOwners(BizContext c) {
        var port=staff.get();
        if (port==null) throw BizException.of(ErrorCode.PRICING_OWNER_UNSUPPORTED);
        return port.staffWith(c.merchantNo(),c.currentStoreNo(),BizPerms.ORDER_VIEW);
    }
    private CloseVO named(String entity,CloseVO close) {
        return close.withNames(names.of(entity,Stream.concat(Stream.of(close.previewedBy(),close.signedBy()),
                carriers(close.report())).toList()));
    }
    /** 前几天留下来的那几条，负责的人和提出的人 */
    private static Stream<String> carriers(ReportVO report) {
        return report==null ? Stream.empty()
                : report.issues().stream().flatMap((Issue i) -> Stream.of(i.ownerNo(),i.proposedBy()));
    }
    private Map<String,String> people(String entity,Stream<CarryItem> rows) {
        return names.of(entity,rows.flatMap(row -> Stream.of(row.ownerNo(),row.proposedBy())).toList());
    }
    /** 能关帐的看全店的；其余的人只看自己负责的。 */
    private static boolean seesAll(BizContext c) { return c.can(BizPerms.FINANCE) || c.can(BizPerms.STORE); }
    @PostMapping("/biz/x/food/business-day/open")
    @PreAuthorize("@perm.canAnyBiz('"+BizPerms.FINANCE+"','"+BizPerms.STORE+"')")
    public DayVO open(@Valid @RequestBody OpenReq body,@RequestHeader("Idempotency-Key") String key,
            HttpServletRequest request) {
        var c=scope.current(request);
        return service.open(c.merchantNo(),c.currentStoreNo(),SecurityUtils.currentUserNo(),body.businessDate(),key);
    }
    @PostMapping("/biz/x/food/business-day/report/get")
    @PreAuthorize("@perm.canBiz('"+BizPerms.ORDER_VIEW+"')")
    public ReportVO report(@Valid @RequestBody PreviewReq body,
            HttpServletRequest request) {
        var c=scope.current(request);
        var report=service.report(c.merchantNo(),c.currentStoreNo(),SecurityUtils.currentUserNo(),body);
        var people=names.of(c.merchantNo(),carriers(report).toList());
        var named=people.isEmpty() ? report : report.withNames(people);
        return named.closing()==null ? named : named.withClosing(named.closing().withNames(
                signers(c.merchantNo(),named.closing().currencies().stream())));
    }
    /** 一段日期各天关了没有：报表页的日历用，不用一天天查。 */
    @PostMapping("/biz/x/food/business-day/list")
    @PreAuthorize("@perm.canBiz('"+BizPerms.ORDER_VIEW+"')")
    public List<DayClosing> days(@Valid @RequestBody DaysReq body,HttpServletRequest request) {
        var c=scope.current(request);
        var days=service.closings(c.merchantNo(),c.currentStoreNo(),SecurityUtils.currentUserNo(),body);
        var staff=signers(c.merchantNo(),days.stream().flatMap(day -> day.signed().stream()));
        return days.stream().map(day -> day.withNames(staff)).toList();
    }
    private Map<String,String> signers(String entity,Stream<CurrencyClose> closes) {
        return names.of(entity,closes.map(CurrencyClose::signedBy).toList());
    }
    @PostMapping("/biz/x/food/business-day/close/preview")
    @PreAuthorize("@perm.canAnyBiz('"+BizPerms.FINANCE+"','"+BizPerms.STORE+"')")
    public CloseVO preview(@Valid @RequestBody PreviewReq body,@RequestHeader("Idempotency-Key") String key,
            HttpServletRequest request) {
        var c=scope.current(request);
        // 查不到员工名单时一个都不算数，提案要重新提；提的时候也会被挡下，不会当成谁都可以
        var owners=staff.get()==null ? List.<String>of() : carryOwners(c).stream().map(StoreStaff::staffNo).toList();
        return named(c.merchantNo(),service.preview(c.merchantNo(),c.currentStoreNo(),SecurityUtils.currentUserNo(),
                body,owners,key));
    }
    @PostMapping("/biz/x/food/business-day/close/confirm")
    @PreAuthorize("@perm.canAnyBiz('"+BizPerms.FINANCE+"','"+BizPerms.STORE+"')")
    public CloseVO sign(@Valid @RequestBody SignReq body,@RequestHeader("Idempotency-Key") String key,
            HttpServletRequest request) {
        var c=scope.current(request);
        return named(c.merchantNo(),service.sign(c.merchantNo(),c.currentStoreNo(),SecurityUtils.currentUserNo(),body,key));
    }
    @PostMapping("/biz/x/food/business-day/close/get")
    @PreAuthorize("@perm.canBiz('"+BizPerms.ORDER_VIEW+"')")
    public CloseVO get(@Valid @RequestBody CloseReq body,
            HttpServletRequest request) {
        var c=scope.current(request);
        return named(c.merchantNo(),service.get(c.merchantNo(),c.currentStoreNo(),SecurityUtils.currentUserNo(),body.closeNo()));
    }
    @PostMapping("/biz/x/food/business-day/exception/list")
    @PreAuthorize("@perm.canBiz('"+BizPerms.ORDER_VIEW+"')")
    public List<ExceptionVO> exceptions(@Valid @RequestBody CloseReq body,
            HttpServletRequest request) {
        var c=scope.current(request);
        return named(c.merchantNo(),
                service.exceptions(c.merchantNo(),c.currentStoreNo(),SecurityUtils.currentUserNo(),body.closeNo()));
    }
    @PostMapping("/biz/x/food/business-day/carry-owner/list")
    @PreAuthorize("@perm.canAnyBiz('"+BizPerms.FINANCE+"','"+BizPerms.STORE+"')")
    public List<CarryOwner> carryOwners(HttpServletRequest request) {
        var c=scope.current(request);
        var owners=carryOwners(c);
        var people=names.of(c.merchantNo(),owners.stream().map(StoreStaff::staffNo).toList());
        return owners.stream().map(one -> new CarryOwner(one.staffNo(),people.get(one.staffNo()))).toList();
    }
    /** 留到后面、还没办完的：负责人不用打得开日结页，也看得到自己的。 */
    @PostMapping("/biz/x/food/business-day/carry/list")
    @PreAuthorize("@perm.canBiz('"+BizPerms.ORDER_VIEW+"')")
    public CarryList openCarries(HttpServletRequest request) {
        var c=scope.current(request);
        var list=service.openCarries(c.merchantNo(),c.currentStoreNo(),SecurityUtils.currentUserNo(),seesAll(c));
        return list.withNames(people(c.merchantNo(),list.items().stream()));
    }
    @PostMapping("/biz/x/food/business-day/carry/check")
    @PreAuthorize("@perm.canBiz('"+BizPerms.ORDER_VIEW+"')")
    public CarryCheck checkCarry(@Valid @RequestBody CarryCheckReq body,HttpServletRequest request) {
        var c=scope.current(request);
        var result=service.checkCarry(c.merchantNo(),c.currentStoreNo(),SecurityUtils.currentUserNo(),seesAll(c),
                body.exceptionNo());
        return result.withNames(people(c.merchantNo(),Stream.of(result.item())));
    }
    /** 负责人不看页面当时的名单，提交时重新查一遍。 */
    @PostMapping("/biz/x/food/business-day/carry/create")
    @PreAuthorize("@perm.canAnyBiz('"+BizPerms.FINANCE+"','"+BizPerms.STORE+"')")
    public ExceptionVO proposeCarry(@Valid @RequestBody CarryCreateReq body,@RequestHeader("Idempotency-Key") String key,
            HttpServletRequest request) {
        var c=scope.current(request);
        if (carryOwners(c).stream().noneMatch(one -> one.staffNo().equals(body.ownerNo())))
            throw BizException.of(ErrorCode.FOOD_CARRY_OWNER_INVALID);
        var row=service.proposeCarry(c.merchantNo(),c.currentStoreNo(),SecurityUtils.currentUserNo(),
                body.closeNo(),body.exceptionNo(),
                new ProposeCarryReq(body.version(),body.ownerNo(),body.nextDayNo(),body.reason()),key);
        return named(c.merchantNo(),List.of(row)).getFirst();
    }
    @PostMapping("/biz/x/food/business-day/carry/approve")
    @PreAuthorize("@perm.canAnyBiz('"+BizPerms.FINANCE+"','"+BizPerms.STORE+"')")
    public ExceptionVO approveCarry(@Valid @RequestBody CarryApproveReq body,@RequestHeader("Idempotency-Key") String key,
            HttpServletRequest request) {
        var c=scope.current(request);
        var row=service.approveCarry(c.merchantNo(),c.currentStoreNo(),SecurityUtils.currentUserNo(),
                body.closeNo(),body.exceptionNo(),new ApproveCarryReq(body.version()),key);
        return named(c.merchantNo(),List.of(row)).getFirst();
    }
}
