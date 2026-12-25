package ai.neargo.shop.food.server.api;

import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.InternalFailureStatus.Base;
import ai.neargo.shop.common.InternalFailureStatus.On;
import ai.neargo.shop.common.InternalFailureStatus;
import ai.neargo.shop.food.config.ConditionalOnFoodEnabled;
import ai.neargo.shop.food.config.FoodPersistenceConfiguration.PersistenceEnabled;
import ai.neargo.shop.food.service.FoodMaintenanceService;
import ai.neargo.shop.food.spi.FoodMaintenanceInternalApi;
import org.springframework.context.annotation.Conditional;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** Existing FOOD internal token filter protects a bounded, identity-free maintenance trigger from the platform job runtime. */
@RestController
@ConditionalOnFoodEnabled
@Conditional(PersistenceEnabled.class)
@InternalFailureStatus(base = Base.BASIC, fallback = 503, on = {
        @On(status = 503, codes = {ErrorCode.FORBIDDEN, ErrorCode.NOT_FOUND, ErrorCode.CONFLICT})})
public class InternalFoodMaintenanceController {
    private final FoodMaintenanceService maintenance;
    public InternalFoodMaintenanceController(FoodMaintenanceService maintenance) { this.maintenance = maintenance; }
    @PostMapping(FoodMaintenanceInternalApi.PATH)
    public FoodMaintenanceService.Report run(@RequestBody FoodMaintenanceInternalApi.Run request) {
        return maintenance.run(request.task(), request.limit());
    }
}
