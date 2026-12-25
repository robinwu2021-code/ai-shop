package ai.neargo.shop.food.api.biz;

import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.auth.BizPerms;
import ai.neargo.shop.auth.SecurityUtils;
import ai.neargo.shop.food.api.FoodBizStoreScope;
import ai.neargo.shop.food.api.FoodRequestScopeValidator;
import ai.neargo.shop.food.config.ConditionalOnFoodWebEnabled;
import ai.neargo.shop.food.config.FoodWebAutoConfiguration.PolicyEnabled;
import ai.neargo.shop.food.dto.OperationVO;
import ai.neargo.shop.food.dto.RemoveCalendarReq;
import ai.neargo.shop.food.dto.SaveCalendarReq;
import ai.neargo.shop.food.dto.ServiceCalendarVO;
import ai.neargo.shop.food.dto.UpdateCalendarReq;
import ai.neargo.shop.food.service.StoreOperationService;
import ai.neargo.shop.spi.user.StoreDirectoryPort;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.List;
import org.springframework.context.annotation.Conditional;
import org.springframework.context.annotation.Profile;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/** Store-scoped calendar editing reuses the platform identity, permission and directory facts. */
@RestController
@Profile("api")
@ConditionalOnFoodWebEnabled
@Conditional(PolicyEnabled.class)
@Validated
public class BizServiceCalendarController {
    private final StoreOperationService service;
    private final StoreDirectoryPort stores;
    private final FoodBizStoreScope scope;

    public BizServiceCalendarController(StoreOperationService service, StoreDirectoryPort stores,
            FoodRequestScopeValidator scope) {
        this.service = service;
        this.stores = stores;
        this.scope = new FoodBizStoreScope(stores, scope);
    }

    /** 平常营业时间，加上今天起设过的日子。 */
    @PostMapping("/biz/x/food/calendar/list")
    @PreAuthorize("@perm.canBiz('" + BizPerms.STORE + "')")
    public ServiceCalendarVO calendar(HttpServletRequest request) {
        BizContext context = scope.settings(null, request);
        String store = context.currentStoreNo();
        var days = service.calendar(context.merchantNo(), store);
        var card = stores.cards(List.of(store)).get(store);
        return new ServiceCalendarVO(card == null ? null : card.openHours(), days.today(), days.days());
    }

    /** 设定一天公休或改营业时间；只会比平常营业时间短，不会因此延长。 */
    @PostMapping("/biz/x/food/calendar/update")
    @PreAuthorize("@perm.canBiz('" + BizPerms.STORE + "')")
    public OperationVO saveCalendar(@Valid @RequestBody UpdateCalendarReq req,
            @RequestHeader("Idempotency-Key") @NotBlank @Size(max=128) String key, HttpServletRequest request) {
        BizContext context = scope.settings(null, request);
        return service.saveCalendar(context.merchantNo(), context.currentStoreNo(), req.localDate(),
                SecurityUtils.currentUserNo(), new SaveCalendarReq(req.mode(), req.intervals(), req.version()), key);
    }

    /** 那天改回照平常营业。 */
    @PostMapping("/biz/x/food/calendar/remove")
    @PreAuthorize("@perm.canBiz('" + BizPerms.STORE + "')")
    public OperationVO removeCalendar(@Valid @RequestBody RemoveCalendarReq req,
            @RequestHeader("Idempotency-Key") @NotBlank @Size(max=128) String key, HttpServletRequest request) {
        BizContext context = scope.settings(null, request);
        return service.removeCalendar(context.merchantNo(), context.currentStoreNo(), req.localDate(),
                SecurityUtils.currentUserNo(), req.version(), key);
    }
}
