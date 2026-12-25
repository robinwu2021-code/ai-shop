package ai.neargo.shop.food.server.api;

import ai.neargo.shop.common.InternalFailureStatus.Base;
import ai.neargo.shop.common.InternalFailureStatus;
import ai.neargo.shop.food.config.ConditionalOnFoodEnabled;
import ai.neargo.shop.food.config.FoodPersistenceConfiguration.PersistenceEnabled;
import ai.neargo.shop.food.dto.OperationVO;
import ai.neargo.shop.food.dto.ServiceCalendarDaysVO;
import ai.neargo.shop.food.service.StoreOperationService;
import ai.neargo.shop.food.spi.ServiceCalendarInternalApi;
import jakarta.validation.Valid;
import org.springframework.context.annotation.Conditional;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** Internal calendar adapter protected by the original service-token security chain. */
@RestController
@Validated
@ConditionalOnFoodEnabled
@Conditional(PersistenceEnabled.class)
@InternalFailureStatus(base = Base.BASIC)
public class InternalServiceCalendarController {
    private final StoreOperationService service;
    public InternalServiceCalendarController(StoreOperationService service) { this.service = service; }

    /** Platform-authenticated actor and original key are forwarded without creating another user session. */
    @PostMapping(ServiceCalendarInternalApi.SAVE_PATH)
    public OperationVO saveCalendar(@Valid @RequestBody ServiceCalendarInternalApi.Command command) {
        return service.saveCalendar(command.entityNo(), command.storeNo(), command.localDate(), command.actorNo(),
                command.calendar(), command.idempotencyKey());
    }

    @PostMapping(ServiceCalendarInternalApi.LIST_PATH)
    public ServiceCalendarDaysVO calendar(@Valid @RequestBody ServiceCalendarInternalApi.Lookup lookup) {
        return service.calendar(lookup.entityNo(), lookup.storeNo());
    }

    @PostMapping(ServiceCalendarInternalApi.REMOVE_PATH)
    public OperationVO removeCalendar(@Valid @RequestBody ServiceCalendarInternalApi.Removal removal) {
        return service.removeCalendar(removal.entityNo(), removal.storeNo(), removal.localDate(), removal.actorNo(),
                removal.version(), removal.idempotencyKey());
    }
}
