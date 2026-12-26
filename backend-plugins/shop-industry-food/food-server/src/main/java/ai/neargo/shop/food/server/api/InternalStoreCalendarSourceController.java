package ai.neargo.shop.food.server.api;

import ai.neargo.shop.common.InternalFailureStatus.Base;
import ai.neargo.shop.common.InternalFailureStatus;
import ai.neargo.shop.food.config.ConditionalOnFoodEnabled;
import ai.neargo.shop.food.config.FoodPersistenceConfiguration.PersistenceEnabled;
import ai.neargo.shop.food.dto.StoreCalendarSourceContracts.Facts;
import ai.neargo.shop.food.dto.StoreCalendarSourceContracts.Query;
import ai.neargo.shop.food.policy.StoreCalendarSourcePolicy;
import ai.neargo.shop.food.service.StoreCalendarSourceService;
import ai.neargo.shop.food.spi.StoreCalendarSourceInternalApi;

import org.springframework.context.annotation.Conditional;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * Existing FOOD security authenticates first; only original scope may be requested, not financial
 * facts.
 */
@RestController
@ConditionalOnFoodEnabled
@Conditional(PersistenceEnabled.class)
@InternalFailureStatus(base = Base.BASIC)
public class InternalStoreCalendarSourceController {
    private final StoreCalendarSourceService service;

    public InternalStoreCalendarSourceController(StoreCalendarSourceService service) {
        this.service = service;
    }

    @PostMapping(StoreCalendarSourceInternalApi.CAPTURE_PATH)
    public Facts capture(@RequestBody Query query) {
        StoreCalendarSourcePolicy.validateQuery(query);
        return service.capture(query);
    }
}
