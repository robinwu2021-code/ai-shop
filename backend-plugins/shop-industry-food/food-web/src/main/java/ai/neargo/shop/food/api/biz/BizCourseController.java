package ai.neargo.shop.food.api.biz;

import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.auth.BizContextFilter;
import ai.neargo.shop.auth.BizPerms;
import ai.neargo.shop.auth.SecurityUtils;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.food.api.FoodRequestScopeValidator;
import ai.neargo.shop.food.config.ConditionalOnFoodWebEnabled;
import ai.neargo.shop.food.config.FoodWebAutoConfiguration.PolicyEnabled;
import ai.neargo.shop.food.dto.KitchenContracts.CourseActionReq;
import ai.neargo.shop.food.dto.KitchenContracts.CourseFireReq;
import ai.neargo.shop.food.dto.KitchenContracts.CourseReq;
import ai.neargo.shop.food.dto.KitchenContracts.CourseVO;
import ai.neargo.shop.food.dto.KitchenContracts.CreateCourseReq;
import ai.neargo.shop.food.dto.KitchenContracts.ListCoursesReq;
import ai.neargo.shop.food.dto.KitchenContracts.UpdateCourseReq;
import ai.neargo.shop.food.service.KitchenTaskService;
import ai.neargo.shop.spi.user.StoreDirectoryPort;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Set;
import org.springframework.context.annotation.Conditional;
import org.springframework.context.annotation.Profile;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/** Course actions expose fulfillment only through trusted current-store scope and existing receive permissions. */
@RestController
@Profile("api")
@ConditionalOnFoodWebEnabled
@Conditional(PolicyEnabled.class)
@Validated
public class BizCourseController {
    private final KitchenTaskService service;
    private final StoreDirectoryPort stores;
    private final FoodRequestScopeValidator scope;
    public BizCourseController(KitchenTaskService service,StoreDirectoryPort stores,
            FoodRequestScopeValidator scope) { this.service=service; this.stores=stores; this.scope=scope; }

    /** 能接单出品的，或在桌边服务的（服务员）都能排道次、叫起。 */
    private static final String TABLE_SIDE = "@perm.canAnyBiz('"+BizPerms.RECEIVE+"','"+BizPerms.VERIFY+"')";

    @PostMapping("/biz/x/food/course/create")
    @PreAuthorize(TABLE_SIDE)
    public CourseVO createCourse(@Valid @RequestBody CreateCourseReq req,
            @RequestHeader("Idempotency-Key") @NotBlank @Size(max=128) String key,HttpServletRequest request) {
        var c=BizContext.current(); requireStore(c.currentStoreNo(),request,Set.of());
        return service.createCourse(c.merchantNo(),c.currentStoreNo(),SecurityUtils.currentUserNo(),req.checkNo(),
                new CourseReq(req.name(),req.sequenceNo()),key);
    }
    @PostMapping("/biz/x/food/course/list")
    @PreAuthorize(TABLE_SIDE)
    public List<CourseVO> listCourses(@Valid @RequestBody ListCoursesReq req,HttpServletRequest request) {
        var c=BizContext.current(); requireStore(c.currentStoreNo(),request,Set.of());
        return service.courses(c.merchantNo(),c.currentStoreNo(),req.checkNo());
    }
    @PostMapping("/biz/x/food/course/status/update")
    @PreAuthorize(TABLE_SIDE)
    public CourseVO updateCourseStatus(@Valid @RequestBody UpdateCourseReq req,
            @RequestHeader("Idempotency-Key") @NotBlank @Size(max=128) String key,HttpServletRequest request) {
        var c=BizContext.current(); requireStore(c.currentStoreNo(),request,Set.of());
        return service.actCourse(c.merchantNo(),c.currentStoreNo(),SecurityUtils.currentUserNo(),req.courseNo(),
                new CourseActionReq(req.version(),req.action(),req.reason(),req.seatNos()),key);
    }
    /** 以下四个带编号的旧路径留给已在调的端，新接的用上面三个。 */
    @PostMapping("/biz/x/food/checks/{checkNo}/courses")
    @PreAuthorize("@perm.canBiz('"+BizPerms.RECEIVE+"')")
    public CourseVO create(@PathVariable @NotBlank @Size(max=32) String checkNo,@Valid @RequestBody CourseReq req,
            @RequestHeader("Idempotency-Key") @NotBlank @Size(max=128) String key,HttpServletRequest request) {
        var c=BizContext.current(); requireStore(c.currentStoreNo(),request,Set.of());
        return service.createCourse(c.merchantNo(),c.currentStoreNo(),SecurityUtils.currentUserNo(),checkNo,req,key);
    }
    @GetMapping("/biz/x/food/checks/{checkNo}/courses")
    @PreAuthorize("@perm.canBiz('"+BizPerms.RECEIVE+"')")
    public List<CourseVO> courses(@PathVariable @NotBlank @Size(max=32) String checkNo,HttpServletRequest request) {
        var c=BizContext.current(); requireStore(c.currentStoreNo(),request,Set.of()); return service.courses(c.merchantNo(),c.currentStoreNo(),checkNo);
    }
    @PostMapping("/biz/x/food/courses/{courseNo}:act")
    @PreAuthorize("@perm.canBiz('"+BizPerms.RECEIVE+"')")
    public CourseVO act(@PathVariable @NotBlank @Size(max=32) String courseNo,@Valid @RequestBody CourseActionReq req,
            @RequestHeader("Idempotency-Key") @NotBlank @Size(max=128) String key,HttpServletRequest request) {
        var c=BizContext.current(); requireStore(c.currentStoreNo(),request,Set.of());
        return service.actCourse(c.merchantNo(),c.currentStoreNo(),SecurityUtils.currentUserNo(),courseNo,req,key);
    }
    @PostMapping("/biz/x/food/courses/{courseNo}:fire")
    @PreAuthorize("@perm.canBiz('"+BizPerms.RECEIVE+"')")
    public CourseVO fire(@PathVariable @NotBlank @Size(max=32) String courseNo,@Valid @RequestBody CourseFireReq req,
            @RequestHeader("Idempotency-Key") @NotBlank @Size(max=128) String key,HttpServletRequest request) {
        var c=BizContext.current(); requireStore(c.currentStoreNo(),request,Set.of());
        return service.actCourse(c.merchantNo(),c.currentStoreNo(),SecurityUtils.currentUserNo(),courseNo,
                new CourseActionReq(req.version(),"FIRE",null,req.seatNos()),key);
    }
    private BizContext requireStore(String store,HttpServletRequest request,Set<String> fields) {
        if (!fields.containsAll(request.getParameterMap().keySet())
                || request.getParameterMap().values().stream().anyMatch(v -> v.length!=1)) throw bad();
        var c=BizContext.current();
        scope.requireStoreTarget(c.merchantNo(),c.currentStoreNo(),c.merchantNo(),store,
                request.getHeader(BizContextFilter.STORE_HEADER),c.storeNos());
        var card=stores.cards(List.of(store)).get(store); if (card==null) throw BizException.of(ErrorCode.NOT_FOUND);
        scope.requireStoreTarget(c.merchantNo(),c.currentStoreNo(),card.entityNo(),card.storeNo(),
                request.getHeader(BizContextFilter.STORE_HEADER),c.storeNos()); return c;
    }
    private static BizException bad() { return BizException.of(ErrorCode.BAD_REQUEST); }
}
